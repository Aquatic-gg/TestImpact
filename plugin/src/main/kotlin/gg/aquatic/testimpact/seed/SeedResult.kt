package gg.aquatic.testimpact.seed

import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.UnreadableClass

/**
 * Outcome of scanning roots for seed facts. [Known] holds the facts of every readable class and names the
 * [UnreadableClass]es it could not read. [Unknown] means something that cannot be named as a class was lost, so
 * the facts would have gaps: callers must fall back to a full run and never use partial facts.
 */
internal sealed interface SeedResult {
    /** [unreadable] is sorted by name, then location. */
    data class Known(val inputs: SeedInputs, val unreadable: List<UnreadableClass> = emptyList()) : SeedResult

    /** [problems] are sorted by location, then message. */
    data class Unknown(val problems: List<ClassProblem>) : SeedResult
}
