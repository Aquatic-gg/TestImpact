package gg.aquatic.testimpact.recall

/** The zero-escape rule: what makes a [RecallRun] fail the build, as one line per reason. Empty when the run passes. */
internal object RecallGate {
    fun failures(run: RecallRun): List<String> {
        if (run.perMode.isEmpty()) return listOf("no harness mode ran")
        val failures = mutableListOf<String>()
        if (run.partial) failures += "the run stopped early"
        for ((id, mode) in run.perMode) {
            mode.faults.forEach { failures += "$id: $it" }
            for (escaped in mode.score.escaped) {
                failures += "$id: escaped ${escaped.observation.mutant.id}, missed ${escaped.missed.sorted()}"
            }
            for (flaky in mode.score.results.filter { it.outcome == Outcome.FLAKY }) {
                failures += "$id: flaky ${flaky.observation.mutant.id}"
            }
            if (mode.measured != mode.planned) failures += "$id: measured ${mode.measured} of ${mode.planned} mutants"
            if (mode.score.total.killed == 0) failures += "$id: no mutant was killed, so the mode says nothing about recall"
        }
        val unexplained = run.mismatches.size - run.perMode.values.sumOf { it.faults.size }
        if (unexplained > 0) failures += "$unexplained selection file or executed class mismatch(es) outside the mode faults"
        return failures
    }
}
