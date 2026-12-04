package gg.aquatic.testimpact.smoke

/** What an oracle expected of one mutant against what the plugin answered. */
internal class SmokeVerdict(val expectedRun: Boolean, val answer: String, val reason: String) {
    init {
        require(answer == "run" || answer == "skip") { "the smoke reach answered '$answer', not run or skip" }
    }

    val outcome: Outcome = when {
        answer == "skip" -> if (expectedRun) Outcome.ESCAPE else Outcome.CORRECT_SKIP
        expectedRun -> Outcome.CORRECT_RUN
        else -> Outcome.OVER_RUN
    }

    enum class Outcome { CORRECT_RUN, CORRECT_SKIP, ESCAPE, OVER_RUN }
}
