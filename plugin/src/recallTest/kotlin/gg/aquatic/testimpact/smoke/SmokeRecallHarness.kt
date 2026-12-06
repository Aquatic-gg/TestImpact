package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.recall.RecallGit
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.TaskOutcome

/**
 * Mutates the smoke corpus one file at a time and asks the plugin what each change needs, twice: with every universe class a
 * root and with the configured roots. The expectations come from the built jars and the classes the smoke run loaded, never
 * from the plugin, and any doubt expects a run. An escape is an expected run answered with a skip.
 */
internal class SmokeRecallHarness(private val corpus: SmokeCorpusFixture, private val mutants: List<SmokeMutant>) {
    private class Baseline(val entries: Map<String, String>, val loaded: Set<String>)

    private val baselines = HashMap<String, Baseline>()

    fun run(): SmokeRecallRun {
        val started = System.nanoTime()
        val measurements = ArrayList<SmokeMeasurement>()
        val discarded = ArrayList<SmokeMutant>()
        for ((index, mutant) in mutants.withIndex()) {
            val measurement = measure(mutant)
            if (measurement == null) discarded += mutant else measurements += measurement
            println("smoke recall ${index + 1}/${mutants.size}: ${mutant.id} -> ${measurement?.let { summary(it) } ?: "discarded, does not compile"}")
        }
        return SmokeRecallRun(mutants, measurements, discarded, (System.nanoTime() - started) / NANOS_PER_MINUTE)
    }

    private fun summary(m: SmokeMeasurement): String = SmokeOracle.entries.joinToString(", ") { "${it.id} ${m.verdict(it).outcome}" }

    private fun baseline(variant: String): Baseline = baselines.getOrPut(variant) {
        val built = corpus.execute(variant, listOf(REACH, SMOKE))
        expectOutcome(built, SMOKE, TaskOutcome.SUCCESS, "the unmutated $variant corpus")
        for (oracle in SmokeOracle.entries) {
            val asked = corpus.execute(variant, listOf(REACH), *oracle.arguments.toTypedArray())
            expectOutcome(asked, REACH, TaskOutcome.SUCCESS, "the unmutated $variant corpus (${oracle.label})")
            check(answer().first == "skip") { "the unmutated $variant corpus is not a skip with ${oracle.label}" }
        }
        Baseline(SmokeJars.entries(corpus.root, variant), corpus.loaded())
    }

    private fun answer(): Pair<String, String> {
        val report = corpus.report()
        check(report["configured"] == true) { "the smoke reach is not configured: $report" }
        val reason = report["reason"] as? String ?: ""
        val detail = report["detail"]?.toString().orEmpty()
        return checkNotNull(report["decision"] as? String) { "no decision in $report" } to if (detail.isEmpty()) reason else "$reason: ${detail.take(DETAIL_LENGTH)}"
    }

    private fun expectOutcome(result: BuildResult, task: String, expected: TaskOutcome, what: String) {
        check(result.task(task)?.outcome == expected) { "$task of $what ended ${result.task(task)?.outcome}:\n${result.output.takeLast(OUTPUT_TAIL)}" }
    }

    private fun measure(mutant: SmokeMutant): SmokeMeasurement? {
        val file = corpus.root.resolve(mutant.path)
        val original = Files.readAllBytes(file)
        val edited = checkNotNull(mutant.edit(String(original, StandardCharsets.UTF_8))) { "the corpus no longer offers the mutant ${mutant.id}" }
        val baseline = baseline(mutant.variant)
        Files.write(file, edited.toByteArray(StandardCharsets.UTF_8))
        val measurement = try {
            observe(mutant, baseline)
        } finally {
            Files.write(file, original)
        }
        val dirty = RecallGit.run(corpus.root, "status", "--porcelain")
        check(dirty.isBlank()) { "restoring ${mutant.id} left the corpus dirty:\n$dirty" }
        return measurement
    }

    private fun observe(mutant: SmokeMutant, baseline: Baseline): SmokeMeasurement? {
        val variant = mutant.variant
        val answers = LinkedHashMap<SmokeOracle, Pair<String, String>>()
        var afterReach: Map<String, String>? = null
        for (oracle in SmokeOracle.entries) {
            val asked = corpus.execute(variant, listOf(REACH), *oracle.arguments.toTypedArray())
            if (asked.task(REACH)?.outcome != TaskOutcome.SUCCESS) {
                if (afterReach == null && BROKEN.containsMatchIn(asked.output)) return null
                error("the smoke reach failed for ${mutant.id} (${oracle.label}) without a compile or script error:\n${asked.output.takeLast(OUTPUT_TAIL)}")
            }
            answers[oracle] = answer()
            if (afterReach == null) afterReach = SmokeJars.entries(corpus.root, variant)
        }

        val loadedFile = corpus.root.resolve(LOADED)
        Files.deleteIfExists(loadedFile)
        val smoke = corpus.execute(variant, listOf(SMOKE))
        val killed = smoke.task(SMOKE)?.outcome == TaskOutcome.FAILED
        if (!killed) expectOutcome(smoke, SMOKE, TaskOutcome.SUCCESS, mutant.id)
        val loaded = baseline.loaded + if (Files.exists(loadedFile)) corpus.loaded() else emptySet()

        val afterSmoke = SmokeJars.entries(corpus.root, variant)
        val changed = SmokeJars.changed(baseline.entries, afterSmoke)
        val nonClassInput = SmokePlan.isNonClassInput(mutant.path)
        val nonClassEntry = changed.any { SmokeJars.className(it) == null }
        val changedLoaded = changed.mapNotNull { SmokeJars.className(it) }.any { it in loaded }

        val expectEveryClass = changed.isNotEmpty() || nonClassInput || killed
        val expectConfigured = killed || nonClassInput || nonClassEntry || changedLoaded
        check(!(changed.any { SmokeJars.className(it) != null } && !expectEveryClass)) { "an oracle expects a skip for a changed class entry of ${mutant.id}" }
        return SmokeMeasurement(
            mutant = mutant,
            killed = killed,
            changedEntries = changed,
            nonClassInput = nonClassInput,
            verdicts = answers.mapValues { (oracle, answer) ->
                SmokeVerdict(if (oracle.everyClass) expectEveryClass else expectConfigured, answer.first, answer.second)
            },
            staleUniverse = afterReach != afterSmoke,
        )
    }

    private companion object {
        const val REACH = ":harness:testImpactSmokeReach"
        const val SMOKE = ":harness:smokeTest"
        const val LOADED = "harness/build/smoke-loaded.txt"
        const val OUTPUT_TAIL = 4000
        const val DETAIL_LENGTH = 160
        const val NANOS_PER_MINUTE = 60_000_000_000.0

        /** A mutant the build refuses: a compiler error or a script that no longer evaluates. */
        val BROKEN = Regex("""Execution failed for task '[^']*[cC]ompile[^']*'|Script compilation error|Could not compile (?:build|settings) file""")
    }
}
