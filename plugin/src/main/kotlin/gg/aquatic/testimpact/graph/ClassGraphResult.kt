package gg.aquatic.testimpact.graph

/**
 * Outcome of scanning class roots. [Known] is a graph of every readable class plus the named [UnreadableClass]es
 * that could not be read. [Unknown] means something that cannot be named as a class was lost (an archive, a walk,
 * a link, a budget), so the graph would have gaps: callers must fall back to a full run and never use it.
 */
internal sealed interface ClassGraphResult {
    /** [unreadable] is sorted by name, then location. */
    data class Known(val graph: DependencyGraph, val unreadable: List<UnreadableClass> = emptyList()) : ClassGraphResult

    /** [problems] are sorted by location, then message. */
    data class Unknown(val problems: List<ClassProblem>) : ClassGraphResult
}
