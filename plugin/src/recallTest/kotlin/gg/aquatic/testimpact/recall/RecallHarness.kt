package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.fallback.FullRunRule
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.time.Duration

/**
 * Applies sampled mutants one at a time to the work tree at [project], measures each with the two builds of [runs] and scores
 * them. The oracle is the full run; the selection under test must have run every class the oracle failed. Files are rewritten
 * as raw bytes and always put back, so a mutant never leaks into the next one. [project] must be a throw-away work tree.
 *
 * Every mutant gets one oracle run and the git-diff selecting run. Each further mode of [modes] then measures a sample of the
 * mutants against that same oracle: it enters its prepared state (a prior edit and the snapshots it promises), applies the
 * mutant on top, runs the selecting build and leaves again. That is sound only while a mode's prior edit moves no line and changes nothing that runs.
 */
internal class RecallHarness(
    private val project: Path,
    private val runs: BuildRuns,
    private val seed: Long,
    private val perKind: Int? = null,
    private val maxMutants: Int? = null,
    private val budget: Duration? = null,
    private val nanoTime: () -> Long = System::nanoTime,
    private val modes: List<HarnessMode> = listOf(GitDiffMode),
) {

    /** The mutants this run measures, in order: kinds take turns, so a cap or a budget still covers every kind. */
    fun plan(): List<Mutant> {
        val sampled = MutantSampler.sample(enumerate(), seed, perKind)
        val byKind = sampled.groupBy { it.kind }.values.map { it.iterator() }
        val ordered = buildList {
            while (byKind.any { it.hasNext() }) byKind.forEach { if (it.hasNext()) add(it.next()) }
        }
        return if (maxMutants == null) ordered else ordered.take(maxMutants)
    }

    fun run(): RecallRun {
        val started = nanoTime()
        val planned = plan()
        val baseline = runs.prime()
        requireGreen(baseline)
        val baselineFailures = baseline.failing
        val environment = ModeEnvironment(project, runs, HarnessModes.priorFile(planned), HarnessModes.keyInputCandidates(project, planned))
        val tracks = mutableListOf<ModeTrack>()
        try {
            for (mode in modes.filter { it !== GitDiffMode }) {
                val ready = mode.prepare(environment)
                val track = ModeTrack(mode, ready, mode.sample(planned, environment, ready).mapTo(linkedSetOf()) { it.id })
                ready.fault?.let { track.faults += "harness fault, $it" }
                tracks += track
            }
            return measureAll(planned, baselineFailures, tracks, started)
        } finally {
            tracks.forEach { it.ready.close() }
            environment.close()
        }
    }

    private fun measureAll(planned: List<Mutant>, baselineFailures: Set<String>, tracks: List<ModeTrack>, started: Long): RecallRun {
        val observations = mutableListOf<MutantObservation>()
        val mismatches = mutableListOf<String>()
        var partial = false
        for (mutant in planned) {
            if (budget != null && nanoTime() - started >= budget.toNanos()) {
                partial = true
                break
            }
            val oracle = withMutant(mutant) {
                val full = runs.full()
                if (!full.compiled) {
                    full to MutantObservation(mutant, compiled = false)
                } else {
                    full to observe(mutant, full, runs.selecting().withoutIdleTasks(full), baselineFailures, mismatches)
                }
            } ?: continue
            observations += oracle.second
            for (track in tracks) if (mutant.id in track.sample) measureMode(track, mutant, oracle.first, baselineFailures)
        }
        for (track in tracks) {
            val measured = track.observations.any { it.compiled }
            if (track.mode.incremental && track.ready.fault == null && measured && track.checked == 0) {
                track.faults += "harness fault, no sampled mutant had a task that promises a snapshot state, so the state was never checked"
            }
            if (track.mode.resultCache && track.ready.fault == null && measured && track.checked == 0) {
                val explained = track.ready.emptyCacheCheckSkip()
                if (explained != null) track.skips += explained
                else track.faults += "harness fault, no sampled mutant reused a class from the result cache, so the cache was never checked"
            }
            if (track.ready.fault == null && !partial) track.faults += track.ready.unchecked()
        }
        val score = RecallScore.of(observations, baselineFailures)
        val perMode = linkedMapOf(GitDiffMode.id to ModeRun(GitDiffMode.id, score, mismatches.toList(), planned.size, observations.size))
        for (track in tracks) {
            perMode[track.mode.id] = ModeRun(
                track.mode.id, RecallScore.of(track.observations, baselineFailures), track.faults.toList(),
                track.sample.size, track.observations.size, track.ready.skips() + track.skips,
            )
        }
        val all = mismatches + tracks.flatMap { track -> track.faults.map { "[${track.mode.id}] $it" } }
        return RecallRun(score, all, partial, observations.size, planned.size, perMode)
    }

    private class ModeTrack(val mode: HarnessMode, val ready: PreparedMode, val sample: Set<String>) {
        val observations = mutableListOf<MutantObservation>()
        val faults = mutableListOf<String>()
        val skips = mutableListOf<String>()

        /** The mutants whose build had a task that promises a snapshot state, or reused a class from the result cache, so the state was really checked. */
        var checked = 0
    }

    /** One selecting build of [mode] on the mutant, started from the state the mode prepared and left in it again. */
    private fun measureMode(track: ModeTrack, mutant: Mutant, full: FullRun, baselineFailures: Set<String>) {
        if (track.ready.fault != null) return
        if (!full.compiled) {
            track.observations += MutantObservation(mutant, compiled = false)
            return
        }
        try {
            track.ready.enter()
            val builds = track.ready.builds ?: runs
            val observation = withMutant(mutant, track.ready.root ?: project) {
                val selected = (if (track.mode.resultCache) builds.cached(track.ready.trust) else builds.selecting(track.mode.incremental))
                    .withoutIdleTasks(full)
                track.faults += stateFaults(track, mutant, selected)
                track.faults += track.ready.faults(mutant, full.failing - baselineFailures)
                observe(mutant, full, selected, baselineFailures, track.faults, builds, fromScratch = track.mode.resultCache)
            }
            if (observation != null) track.observations += observation
        } finally {
            track.ready.exit()
        }
    }

    /**
     * The tasks whose snapshot state is not the one the mode promises; a build in which no narrowable task printed one proves
     * nothing. A task a change rule ran in full never reached the snapshot, so it promises nothing (`wide-change` still does).
     */
    private fun stateFaults(track: ModeTrack, mutant: Mutant, selected: SelectedRun): List<String> {
        if (track.mode.resultCache && selected.records.values.any { it.reused.isNotEmpty() }) track.checked++
        if (!track.mode.incremental) return emptyList()
        val narrowable = selected.records.filterValues { it.fullRule == null || it.fullRule == WIDE_CHANGE }
        val lines = narrowable.mapNotNull { (task, record) -> record.incremental?.let { task to it } }
        if (narrowable.isNotEmpty()) track.checked++
        if (lines.isEmpty()) {
            return if (narrowable.isEmpty() && selected.records.isNotEmpty()) emptyList()
            else listOf("${mutant.id}: harness fault, no task printed an incremental line")
        }
        val inPrior = track.ready.touches(mutant)
        return lines.mapNotNull { (task, line) ->
            (track.mode.expect(line, inPrior) ?: track.ready.expect(line))?.let { "${mutant.id}: harness fault, $task $it" }
        }
    }

    /** A build of the unmutated tree that cannot run its tests would make every mutant look like it survived. */
    private fun requireGreen(baseline: FullRun) {
        require(baseline.compiled) { "The unmodified project does not compile, so no mutant can be measured" }
        require(!baseline.inconclusive) {
            "The build of the unmodified project failed or timed out without a test verdict, so no mutant can be measured" +
                baseline.notes.joinToString("") { "; $it" }
        }
        require(baseline.results.isNotEmpty()) { "The build of the unmodified project ran no tests, so no mutant can be measured" }
    }

    private fun enumerate(): List<Mutant> {
        val found = mutableListOf<Mutant>()
        Files.walkFileTree(project, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                if (dir != project && dir.fileName.toString() in SKIPPED) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val relative = project.relativize(file).toString().replace('\\', '/')
                if ("/$relative".contains("/src/") || SourceText.isResourceName(relative) || relative.endsWith(".gradle.kts") || relative.endsWith(".gradle") || relative.endsWith(".api")) {
                    found.addAll(SourceMutator.enumerate(relative, String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)))
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
        return found
    }

    /** Runs [block] with [mutant] applied in [root] on top of the file as it is now, null when it does not apply; the file is put back. */
    private fun <T> withMutant(mutant: Mutant, root: Path = project, block: () -> T): T? {
        val file = root.resolve(mutant.path)
        val original = Files.readAllBytes(file)
        val mutated = SourceMutator.apply(String(original, StandardCharsets.ISO_8859_1), mutant) ?: return null
        Files.write(file, mutated.toByteArray(StandardCharsets.ISO_8859_1))
        try {
            return block()
        } finally {
            Files.write(file, original)
        }
    }

    private fun observe(
        mutant: Mutant,
        full: FullRun,
        selected: SelectedRun,
        baselineFailures: Set<String>,
        mismatches: MutableList<String>,
        rechecks: BuildRuns = runs,
        fromScratch: Boolean = false,
    ): MutantObservation {
        selected.problems.forEach { mismatches += "${mutant.id}: $it" }
        full.notes.forEach { mismatches += "${mutant.id}: harness fault, $it" }
        if (!fromScratch) {
            selected.records.filterValues { it.fullRule == FIRST_RUN }.keys.forEach {
                mismatches += "${mutant.id}: harness fault, $it ran on the first-run fallback because the baseline recorded no run history"
            }
        }
        val broken = full.failing - baselineFailures
        val missed = broken - selected.executed
        val holders = full.results.filterValues { result -> result.failing.any { it in broken } }.keys
        val fallbacks = holders.mapNotNull { selected.records[it] }.filter { it.isFull }
        val reproduced = missed.isEmpty() || (rechecks.full().failing - baselineFailures).any { it in missed }
        val keys = full.results.keys + selected.results.keys + selected.records.keys
        val candidates = keys.sumOf { key ->
            selected.records[key]?.candidates ?: full.results[key]?.executed?.size ?: selected.results[key]?.executed?.size ?: 0
        }
        val wideChange = holders.mapNotNull { task ->
            val record = selected.records[task] ?: return@mapNotNull null
            val affected = record.affected
            val total = record.candidates
            if (record.fullRule != WIDE_CHANGE || affected == null || record.selected == null || total == null || total == 0) {
                return@mapNotNull null
            }
            val failing = full.results[task]?.failing.orEmpty().filter { it in broken }
            WideChangeCase(record.selected.toDouble() / total, failing.all { it in affected })
        }
        return MutantObservation(
            mutant = mutant,
            compiled = true,
            failing = full.failing,
            unattributed = full.inconclusive,
            executed = selected.executed,
            candidates = candidates,
            fullFallback = holders.isNotEmpty() && holders.all { selected.records[it]?.isFull == true },
            reproduced = reproduced,
            fallbackRules = fallbacks.map { it.fullRule ?: "none" }.sorted(),
            fallbackNotes = fallbacks.map { "${it.fullRule ?: "none"}: ${it.fullDetail.orEmpty()}" },
            wideChange = wideChange,
            fullTasks = selected.records.filterValues { it.isFull }.mapValues { it.value.fullRule ?: "none" },
            executedByTask = selected.results.mapValues { it.value.executed },
            detail = if (missed.isEmpty()) "" else holders.joinToString("; ") { task ->
                "task $task: ${selected.records[task]?.describe() ?: "no selection record"}"
            } + reusedNote(missed, selected),
        )
    }

    /** The missed classes the result cache left out, each with the run that recorded it, so an escape names what to look at. */
    private fun reusedNote(missed: Set<String>, selected: SelectedRun): String {
        val notes = missed.sorted().mapNotNull { name ->
            selected.records.values.firstNotNullOfOrNull { it.reused[name.substringBefore('$')] }?.let { "$name reused from $it" }
        }
        return if (notes.isEmpty()) "" else "; " + notes.joinToString("; ")
    }

    private companion object {
        const val FIRST_RUN = "first-run"
        val WIDE_CHANGE = FullRunRule.WIDE_CHANGE.id
        val SKIPPED = setOf(".git", ".gradle", "build", "node_modules", "out", ".idea")
    }
}
