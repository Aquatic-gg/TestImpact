package gg.aquatic.testimpact.recall

/**
 * The wide-change counterfactual over the killed mutants: how many tasks it turned full, the median share of their candidates a
 * selection would have run, and the share of those tasks whose failing classes were all inside the selection. Both ratios are
 * null without a case.
 */
internal data class WideChangeSummary(val tasks: Int, val medianSelectedShare: Double?, val counterfactualRecall: Double?) {
    companion object {
        fun of(cases: List<WideChangeCase>): WideChangeSummary {
            if (cases.isEmpty()) return WideChangeSummary(0, null, null)
            val shares = cases.map { it.selectedShare }.sorted()
            val middle = shares.size / 2
            val median = if (shares.size % 2 == 1) shares[middle] else (shares[middle - 1] + shares[middle]) / 2
            return WideChangeSummary(cases.size, median, cases.count { it.covered }.toDouble() / cases.size)
        }
    }
}
