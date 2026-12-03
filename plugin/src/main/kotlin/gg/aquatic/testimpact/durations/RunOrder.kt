package gg.aquatic.testimpact.durations

/**
 * The order a run starts its classes in: red classes of the last run first, then the known ones from the fastest to the
 * slowest, then the classes without history in the order they came. With [longestFirst] the known ones run from the
 * slowest to the fastest, so several forks start the long classes before the short ones. Ties go by name. The result is
 * always a reordering of the input; without usable history the input comes back unchanged.
 */
internal object RunOrder {
    fun order(classes: List<String>, history: DurationRead, longestFirst: Boolean = false): List<String> {
        val known = (history as? DurationRead.Known)?.entries?.takeIf { it.isNotEmpty() } ?: return classes
        val withHistory = classes.filter { it in known }
        val unknown = classes.filter { it !in known }
        val sign = if (longestFirst) -1L else 1L
        val ranked = withHistory.sortedWith(
            compareBy<String>({ if (known.getValue(it).result == DurationResult.RED) 0 else 1 }, { sign * known.getValue(it).millis }, { it }),
        )
        return ranked + unknown
    }
}
