package gg.aquatic.testimpact.durations

/**
 * The order a run starts its classes in: red classes of the last run first, then the known ones from the fastest to the
 * slowest, then the classes without history in the order they came. Ties go by name. The result is always a reordering
 * of the input; without usable history the input comes back unchanged.
 */
internal object RunOrder {
    fun order(classes: List<String>, history: DurationRead): List<String> {
        val known = (history as? DurationRead.Known)?.entries?.takeIf { it.isNotEmpty() } ?: return classes
        val withHistory = classes.filter { it in known }
        val unknown = classes.filter { it !in known }
        val ranked = withHistory.sortedWith(
            compareBy<String>({ if (known.getValue(it).result == DurationResult.RED) 0 else 1 }, { known.getValue(it).millis }, { it }),
        )
        return ranked + unknown
    }
}
