package gg.aquatic.testimpact.graph

/**
 * A class file that could not be read but whose binary [name] follows from its entry path; [location] is a path or
 * `jar!/entry`. Its edges are unknown, so selection must treat it as reaching anything it might reference.
 */
internal data class UnreadableClass(val name: String, val location: String, val message: String) {
    companion object {
        val ORDER: Comparator<UnreadableClass> = compareBy({ it.name }, { it.location }, { it.message })
    }
}
