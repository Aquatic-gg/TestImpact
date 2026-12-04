package gg.aquatic.testimpact.smoke

/** The numbers the Smoke reach page quotes; [sentence] is the exact text the page must hold. */
internal data class SmokeRecallFigures(
    val mutants: Int,
    val escapes: Map<SmokeOracle, Int>,
    val overRuns: Map<SmokeOracle, Int>,
    val correctSkips: Map<SmokeOracle, Int>,
) {
    fun sentence(): String = "$mutants mutants; " + SmokeOracle.entries.joinToString("; ") { oracle ->
        "with ${oracle.label}: ${escapes.getValue(oracle)} escapes, ${overRuns.getValue(oracle)} unneeded runs, ${correctSkips.getValue(oracle)} correct skips"
    }

    companion object {
        private val PATTERN = Regex(
            "(\\d+) mutants; " + SmokeOracle.entries.joinToString("; ") {
                "with ${Regex.escape(it.label)}: (\\d+) escapes, (\\d+) unneeded runs, (\\d+) correct skips"
            }
        )

        /** The figures of the first sentence in [page], or null when it holds none. */
        fun parse(page: String): SmokeRecallFigures? {
            val g = PATTERN.find(page)?.groupValues?.drop(1)?.map { it.toInt() } ?: return null
            fun of(offset: Int) = SmokeOracle.entries.withIndex().associate { (i, oracle) -> oracle to g[1 + i * 3 + offset] }
            return SmokeRecallFigures(g[0], of(0), of(1), of(2))
        }
    }
}
