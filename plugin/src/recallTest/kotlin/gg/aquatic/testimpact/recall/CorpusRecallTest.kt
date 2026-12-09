package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.cache.CacheStamp
import gg.aquatic.testimpact.fallback.FullRunRule
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Timeout

@Tag("corpus")
class CorpusRecallTest {

    @Test
    @Timeout(value = 90, unit = TimeUnit.MINUTES)
    fun everyKilledCorpusMutantIsCaught() {
        CorpusFixture.open().use { corpus ->
            val run = RecallHarness(corpus.root, corpus.runs, CorpusFixture.SEED, modes = HarnessModes.runnable).run()
            val header = ReportHeader(
                seed = CorpusFixture.SEED,
                perKind = null,
                treeSha = corpus.treeSha,
                pluginVersion = CacheStamp.current.pluginVersion,
                rerunCommand = "./gradlew :plugin:recall -Precall.seed=${CorpusFixture.SEED}",
                partial = run.partial,
            )
            val report = RecallReport(header, run.score, run.perMode)
            val text = report.text() + run.mismatches.joinToString("") { "mismatch: $it\n" } + fullTasksByRule(run.score.results)
            CorpusFixture.writeReport(if (broadBuildLogic) "recall-corpus-broad-build-logic" else "recall-corpus", text, report.json())

            val total = run.score.total
            assertEquals(HarnessModes.runnable.map { it.id }, run.perMode.keys.toList(), "every runnable mode must have run:\n$text")
            val gate = RecallGate.failures(run)
            assertTrue(gate.isEmpty(), "the recall gate failed:\n${gate.joinToString("\n")}\n$text")
            assertEquals(
                emptyList(), run.perMode.getValue(ResultCacheMode.id).skips,
                "the corpus has files for every key-input edit, so the result-cache mode skips none:\n$text",
            )
            assertTrue(run.mismatches.isEmpty(), "selection file and executed classes disagree, or a harness fault was recorded:\n$text")
            assertTrue(!run.partial && run.measured == run.planned, "the corpus run stopped early:\n$text")
            assertTrue(total.mutants in 35..80, "the corpus should offer 35 to 80 mutants, got ${total.mutants}:\n$text")
            assertEquals(0, total.escaped, "escaped mutants:\n$text")
            assertEquals(0, total.flaky, "flaky mutants:\n$text")
            assertEquals(1.0, total.recall, "recall below 100 %:\n$text")
            assertTrue(total.killed >= 25, "too few killed mutants to say anything about recall (${total.killed}):\n$text")
            assertTrue(total.fullFallback * 2 <= total.killed, "more than half of the killed mutants fell back to a full run:\n$text")
            val unreadableFallbacks = run.score.results.filter { "no-index" in it.observation.fallbackRules }
            assertTrue(
                unreadableFallbacks.isEmpty(),
                "a class file the reader refuses made ${unreadableFallbacks.size} mutants run in full (no-index):\n$text",
            )
            val saving = total.saving ?: 0.0
            assertTrue(saving >= MIN_SAVING, "the selection saves only ${"%.1f".format(saving * 100)} % of the test classes:\n$text")
            assertNarrowedRules(run.score.results, text)
            assertOffClasspathRemoval(run.score.results, text)
            if (broadBuildLogic) {
                assertConventionBroad(run.score.results, text)
            } else {
                assertConventionNarrowing(run.score.results, text)
                assertModuleScripts(run.score.results, text)
                assertReadmeFigures(total)
            }
            for ((kind, metrics) in run.score.perKind) {
                if (kind in FULL_BY_RULE) continue
                assertTrue(metrics.killed > metrics.fullFallback, "no killed mutant of $kind was decided by the selection itself:\n$text")
                val narrowed = run.score.results.any {
                    it.observation.mutant.kind == kind && it.isKilled && it.observation.executed.size < it.observation.candidates
                }
                assertTrue(narrowed, "every killed mutant of $kind ran all of its candidates, so recall says nothing:\n$text")
            }
        }
    }

    /**
     * The two narrowed rules, proved on the corpus: an unread documentation file runs nothing (no test reads it, so its
     * mutant survives by design), a data file a test reads by name keeps the full run and is caught, and a constant of one
     * module that reaches every class of it is selected instead of falling back to a full run.
     */
    private fun assertNarrowedRules(results: List<ClassifiedMutant>, text: String) {
        fun of(kind: MutantKind) = results.filter { it.observation.mutant.kind == kind }

        val data = of(MutantKind.CHANGE_DATA_FILE)
        assertTrue(data.isNotEmpty(), "no data file mutant was planned:\n$text")
        val unread = data.filter { it.observation.mutant.path == UNREAD_DATA }
        assertTrue(unread.isNotEmpty(), "the unread documentation file was not mutated:\n$text")
        for (notes in unread) {
            assertTrue(!notes.isKilled, "a test failed on the documentation file no test reads:\n$text")
            assertEquals(emptySet(), notes.observation.executed, "an unread documentation file ran tests:\n$text")
        }
        val read = data.filter { it.observation.mutant.path == READ_DATA }
        assertTrue(read.isNotEmpty(), "the data file a test reads was not mutated:\n$text")
        for (expected in read) {
            assertTrue(expected.isKilled, "no test failed on the data file a test reads:\n$text")
            assertTrue(expected.outcome == Outcome.CAUGHT, "the data file a test reads escaped:\n$text")
            assertTrue(
                expected.observation.fullFallback && UNKNOWN_FILE_TYPE in expected.observation.fallbackRules,
                "the data file a test names did not keep the full run with $UNKNOWN_FILE_TYPE:\n$text",
            )
        }
        val handed = data.filter { it.observation.mutant.path == INPUT_DATA }
        assertTrue(handed.isNotEmpty(), "the data file only a test input and a system property hand to the test was not mutated:\n$text")
        for (quota in handed) {
            assertTrue(quota.isKilled && quota.outcome == Outcome.CAUGHT, "the data file handed to the test escaped:\n$text")
            assertTrue(
                quota.observation.fullFallback && UNKNOWN_FILE_TYPE in quota.observation.fallbackRules,
                "the data file a test input names did not keep the full run with $UNKNOWN_FILE_TYPE:\n$text",
            )
        }

        for (path in listOf(ABI_DUMP, JMH_BUDGET)) {
            val named = data.filter { it.observation.mutant.path == path }
            assertTrue(named.isNotEmpty(), "the data file $path was not mutated:\n$text")
            for (mutant in named) {
                assertTrue(!mutant.isKilled, "a test failed on $path, which no script, class or test names:\n$text")
                assertEquals(emptySet(), mutant.observation.executed, "$path ran tests:\n$text")
                assertTrue(!mutant.observation.fullFallback, "$path fell back to a full run:\n$text")
            }
        }

        val wide = of(MutantKind.CHANGE_CONSTANT).filter { it.observation.mutant.path.startsWith(WIDE_MODULE) }
        assertEquals(1, wide.size, "the one-module wide constant was not planned exactly once:\n$text")
        val constant = wide.single()
        assertTrue(constant.isKilled, "the one-module wide constant was not killed:\n$text")
        assertEquals(WIDE_CLASSES, constant.observation.executed.count { it.startsWith("wide.") }, "not every class of the module was selected:\n$text")
        assertTrue(!constant.observation.fullFallback, "the one-module wide constant fell back to a full run:\n$text")
        assertTrue(constant.outcome == Outcome.CAUGHT, "the one-module wide constant escaped:\n$text")
    }

    /**
     * A class removed from a changed file of a module that no test task's classpath holds (`constlib`, with a kept class in
     * the same file) is walked by name like a deleted file: the test that still names it is selected and no full run is needed.
     */
    private fun assertOffClasspathRemoval(results: List<ClassifiedMutant>, text: String) {
        val removed = results.filter { it.observation.mutant.kind == MutantKind.DELETE_CLASS && it.observation.mutant.path == RETIRED_SOURCE }
        assertTrue(removed.isNotEmpty(), "the class removed from the module off the test classpath was not mutated:\n$text")
        for (mutant in removed) {
            assertTrue(mutant.outcome != Outcome.ESCAPED, "the removed class of a module off the classpath escaped:\n$text")
            assertTrue(!mutant.observation.fullFallback, "the removed class of a module off the classpath fell back to a full run:\n$text")
            assertTrue(RETIRED_TEST in mutant.observation.executed, "the test naming the removed class was not selected:\n$text")
        }
    }

    /**
     * A change of a precompiled convention plugin runs in full only in the project that applies it, here `appk` through
     * `corpus.base`, which applies `corpus.flagged`; every other test task is selected and runs nothing. A script applied by
     * file has no model, so every task runs in full. The plugin of the nested logic project `build-logic/conventions` is
     * narrowed the same way.
     */
    private fun assertConventionNarrowing(results: List<ClassifiedMutant>, text: String) {
        val plugin = results.filter { it.observation.mutant.path.startsWith(LOGIC_BUILD) }
        assertTrue(plugin.isNotEmpty(), "the convention plugin was not mutated:\n$text")
        assertTrue(plugin.any { it.observation.mutant.path.startsWith(NESTED_LOGIC) }, "the nested logic project was not mutated:\n$text")
        for (mutant in plugin) {
            val observation = mutant.observation
            assertTrue(mutant.isKilled && mutant.outcome == Outcome.CAUGHT, "the convention plugin mutant escaped:\n$text")
            assertEquals(mapOf(APPLIER_TASK to BUILD_LOGIC), observation.fullTasks, "only the applier may run in full:\n$text")
            val others = observation.executedByTask.filterKeys { it != APPLIER_TASK }.filterValues { it.isNotEmpty() }
            assertEquals(emptyMap(), others, "a project that does not apply the plugin ran tests:\n$text")
        }
        val script = results.filter { it.observation.mutant.path == EXTRA_SCRIPT }
        assertTrue(script.isNotEmpty(), "the applied script was not mutated:\n$text")
        for (mutant in script) {
            assertTrue(mutant.isKilled && mutant.outcome == Outcome.CAUGHT, "the applied script mutant escaped:\n$text")
            val tasks = mutant.observation.fullTasks
            assertTrue(tasks.size > 1 && tasks.values.all { it == BUILD_LOGIC }, "an applied script must keep every task full with $BUILD_LOGIC, got $tasks:\n$text")
        }
    }

    /** With `build-logic` kept broad the old behaviour returns: a convention plugin change, nested or not, runs every task in full. */
    private fun assertConventionBroad(results: List<ClassifiedMutant>, text: String) {
        val convention = results.filter { it.observation.mutant.kind == MutantKind.CHANGE_CONVENTION_PLUGIN }
        assertTrue(convention.isNotEmpty(), "no convention plugin mutant was planned:\n$text")
        assertTrue(convention.any { it.observation.mutant.path.startsWith(NESTED_LOGIC) }, "the nested logic project was not mutated:\n$text")
        for (mutant in convention) {
            val tasks = mutant.observation.fullTasks
            assertTrue(tasks.size > 1 && tasks.values.all { it == BUILD_LOGIC }, "broad build-logic must run every task in full, got $tasks:\n$text")
        }
    }

    private fun fullTasksByRule(results: List<ClassifiedMutant>): String {
        val counts = results.flatMap { it.observation.fullTasks.values }.groupingBy { it }.eachCount().toSortedMap()
        return "full tasks by rule: " + counts.entries.joinToString(", ") { "${it.key}=${it.value}" } + "\n"
    }

    /**
     * A script change that is more than coordinates keeps the `build-logic` full run; the removed dependency of one module is
     * narrowed to the task whose classpath declares it, so the tasks of the modules that do not reach it do not run.
     */
    private fun assertModuleScripts(results: List<ClassifiedMutant>, text: String) {
        fun of(kind: MutantKind) = results.filter { it.observation.mutant.kind == kind }

        val scripts = of(MutantKind.CHANGE_BUILD_SCRIPT)
        assertTrue(scripts.isNotEmpty(), "no build script mutant was planned:\n$text")
        for (script in scripts) {
            assertTrue(script.isKilled && script.outcome == Outcome.CAUGHT, "the build script mutant escaped:\n$text")
            assertTrue(
                script.observation.fullFallback && BUILD_LOGIC in script.observation.fallbackRules,
                "the build script mutant did not keep the $BUILD_LOGIC full run:\n$text",
            )
        }

        val dependencies = of(MutantKind.CHANGE_BUILD_DEPENDENCY)
        assertEquals(1, dependencies.size, "the marked dependency was not planned exactly once:\n$text")
        val removed = dependencies.single()
        assertTrue(removed.isKilled, "the removed dependency was not killed:\n$text")
        assertTrue(removed.outcome == Outcome.CAUGHT, "the removed dependency escaped:\n$text")
        assertTrue(removed.observation.executed.contains(DEPENDENCY_OWNER_TEST), "the task declaring the dependency did not run:\n$text")
        assertTrue(
            removed.observation.executed.size < removed.observation.candidates,
            "the removed dependency ran every candidate, no task was left out:\n$text",
        )
        assertTrue(
            removed.observation.executed.none { it.startsWith("wide.") || it.startsWith("api.") },
            "a task that does not reach the dependency ran with it:\n$text",
        )
    }

    private fun assertReadmeFigures(total: KindMetrics) {
        val docsRoot = Path.of(requireNotNull(System.getProperty("testimpact.docsRoot")) { "testimpact.docsRoot is not set" })
        val readme = Files.readString(docsRoot.resolve("docs/wiki/Recall-and-validation.md"))
        for (mode in HarnessModes.runnable) {
            assertTrue("`${mode.id}`" in readme, "update the Recall and validation page: it does not list the mode `${mode.id}`")
        }
        val seed = assertNotNull(Regex("fixed seed (\\d+)").find(readme), "Recall and validation states no fixed seed").groupValues[1]
        val figures = assertNotNull(
            Regex("(\\d+) mutants, recall ([\\d.]+) %, precision ([\\d.]+) % and saving ([\\d.]+) %").find(readme),
            "Recall and validation has no 'N mutants, recall X %, precision Y % and saving Z %' sentence",
        )
        val measured = listOf(total.mutants.toDouble(), percent(total.recall), percent(total.precision), percent(total.saving))
        val documented = figures.groupValues.drop(1).map { it.toDouble() }
        assertEquals(CorpusFixture.SEED.toString(), seed, "update the Recall and validation page: the seed of the corpus run is ${CorpusFixture.SEED}")
        assertEquals(
            measured,
            documented,
            "update the Recall and validation page: measured ${total.mutants} mutants, recall ${measured[1]} %, precision ${measured[2]} % and saving ${measured[3]} %",
        )
    }

    private fun percent(ratio: Double?): Double = "%.1f".format(Locale.ROOT, (ratio ?: 0.0) * 100).toDouble()

    private companion object {
        const val MIN_SAVING = 0.5

        /** The directory of the corpus module `wide`, relative to the corpus root like every mutant path. */
        const val WIDE_MODULE = "modules/wide/"

        /** The test classes of the corpus module `wide`, all of which read its one constant. */
        const val WIDE_CLASSES = 13

        /** The file of a module off every test classpath that keeps a class and declares the removed one. */
        const val RETIRED_SOURCE = "modules/constlib/src/main/kotlin/constlib/Retired.kt"

        /** The test that holds the name of the removed class as a literal. */
        const val RETIRED_TEST = "core.RetiredByNameTest"

        /** A documentation file in a main set that no test reads: narrowed, nothing runs. */
        const val UNREAD_DATA = "api/src/main/docs/notes.md"

        /** An API dump (an `.api` file in the `api` folder of a module) that nothing names: narrowed, nothing runs. */
        const val ABI_DUMP = "api/api/api.api"

        /** A jmh budget file in a source folder no plugin owns, named by nothing: narrowed, nothing runs. */
        const val JMH_BUDGET = "core/src/jmh/budgets.json"

        /** A data file `core.ExpectedDataTest` reads by its file name and the core build script declares as a test input. */
        const val READ_DATA = "core/src/test/data/expected.json"

        /**
         * A table that no string of the build or the tests names: the folder reaches the test as an input and a property.
         * Naming keeps the full run (`unknown-file-type`), which is why this mutant is not narrowed; the functional
         * tests of the fallback rules show the file that nothing names being narrowed.
         */
        const val INPUT_DATA = "api/src/test/tables/quota.csv"

        val UNKNOWN_FILE_TYPE = FullRunRule.UNKNOWN_FILE_TYPE.id
        val BUILD_LOGIC = FullRunRule.BUILD_LOGIC.id

        /** The precompiled convention plugins of the corpus, a Groovy included build. */
        const val LOGIC_BUILD = "build-logic/"

        /** The nested logic project of the included build, which the segment split of the plugin id must resolve. */
        const val NESTED_LOGIC = "build-logic/conventions/"

        /** The one corpus project applying `corpus.base`, so also `corpus.flagged`. */
        const val APPLIER_TASK = "modules/appk:test"

        /** A script `core` applies by file. */
        const val EXTRA_SCRIPT = "gradle/corpus-extra.gradle"

        /** When set (an id list, e.g. `build-logic`) the corpus runs with those rules kept broad; the figures of the page are not checked. */
        val broadBuildLogic: Boolean = System.getenv("TESTIMPACT_RECALL_BROAD_RULES")?.split(',')?.contains("build-logic") == true


        /** The test class that needs the module's service provider at run time. */
        const val DEPENDENCY_OWNER_TEST = "app.GreeterLookupTest"

        /**
         * Kinds whose mutants no selection can narrow: a full-run rule decides them, so only recall is asserted. The removed
         * dependency runs its own task in full and is judged by [assertModuleScripts], a convention plugin by
         * [assertConventionNarrowing].
         */
        val FULL_BY_RULE = setOf(
            MutantKind.CHANGE_RESOURCE,
            MutantKind.CHANGE_BUILD_SCRIPT,
            MutantKind.CHANGE_BUILD_DEPENDENCY,
            MutantKind.CHANGE_DATA_FILE,
            MutantKind.CHANGE_CONVENTION_PLUGIN,
        )
    }
}
