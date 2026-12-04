package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.seed.internal.NondeterministicApis
import gg.aquatic.testimpact.seed.internal.TestPattern

/**
 * Which of the groups a class reads outside its inputs keep it from being reused.
 *
 * - A class of the task's own test roots refuses for every group, a duration included: a test that asserts on a
 *   timing or reads the clock decides its outcome with it, and no trust reaches it.
 * - A fixture class (a `testFixtures` or testkit class, see `TestTaskInput.fixtureRoots`) refuses for every group as
 *   well: a shared helper that reads the clock decides the outcome of the tests using it. Only a class pattern lifts
 *   it; [TRUST_CLOCK] and [TRUST_RANDOM] do not.
 * - Any other class refuses for the clock, random, network and container groups. A duration read is ignored there:
 *   it measures, it does not decide.
 * - The user's trust ([TRUST_CLOCK], [TRUST_RANDOM] or a class pattern, see `resultCacheTrust`) lifts the clock and
 *   random groups outside the test roots and fixtures, or every group of a class matching a pattern. Trust never
 *   touches reflection and is not part of any key: it only turns a refusal into a miss, and a vouched class still
 *   needs its builds before it is reused.
 */
internal class NondeterminismPolicy(
    private val testClasses: Set<String>,
    trust: Collection<String> = emptyList(),
    private val fixtureClasses: Set<String> = emptySet(),
) {
    private val trustedGroups: Int = trust.fold(0) { bits, entry ->
        bits or when (entry) {
            TRUST_CLOCK -> NondeterministicApis.CLOCK
            TRUST_RANDOM -> NondeterministicApis.RANDOM
            else -> 0
        }
    }
    private val patterns: List<TestPattern> = trust.filter { it != TRUST_CLOCK && it != TRUST_RANDOM }.map(::TestPattern)

    /** The part of [groups] that keeps [name] from being reused; 0 when none does. */
    fun refused(name: String, groups: Int): Int {
        if (groups == 0) return 0
        if (name in testClasses) return groups
        if (patterns.isNotEmpty()) {
            val top = name.substringBefore('$')
            if (patterns.any { it.matches(name) || it.matches(top) }) return 0
        }
        if (name in fixtureClasses) return groups
        return groups and (NondeterministicApis.DURATION or trustedGroups).inv()
    }

    fun refuses(name: String, groups: Int): Boolean = refused(name, groups) != 0

    companion object {
        const val TRUST_CLOCK = "clock"
        const val TRUST_RANDOM = "random"
        val NONE = NondeterminismPolicy(emptySet())
    }
}
