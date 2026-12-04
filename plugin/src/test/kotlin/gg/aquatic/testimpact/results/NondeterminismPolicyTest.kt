package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.seed.internal.NondeterministicApis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NondeterminismPolicyTest {

    private val duration = NondeterministicApis.DURATION
    private val clock = NondeterministicApis.CLOCK
    private val random = NondeterministicApis.RANDOM
    private val network = NondeterministicApis.NETWORK

    @Test
    fun `nothing read refuses nothing`() {
        assertFalse(NondeterminismPolicy.NONE.refuses("p.A", 0))
    }

    @Test
    fun `a test class refuses for every group, a duration included`() {
        val policy = NondeterminismPolicy(setOf("p.ATest"))

        assertEquals(duration, policy.refused("p.ATest", duration))
        assertEquals(duration or clock, policy.refused("p.ATest", duration or clock))
    }

    @Test
    fun `outside the test roots a duration is ignored`() {
        val policy = NondeterminismPolicy(setOf("p.ATest"))

        assertFalse(policy.refuses("p.Util", duration))
        assertEquals(clock, policy.refused("p.Util", duration or clock))
    }

    @Test
    fun `clock random network and container refuse outside the test roots`() {
        for (group in listOf(clock, random, network, NondeterministicApis.CONTAINER)) {
            assertTrue(NondeterminismPolicy.NONE.refuses("p.Util", group))
        }
    }

    @Test
    fun `trusting a group lifts it outside the test roots only`() {
        val policy = NondeterminismPolicy(setOf("p.ATest"), listOf("clock"))

        assertFalse(policy.refuses("p.Util", clock))
        assertTrue(policy.refuses("p.Util", random))
        assertTrue(policy.refuses("p.ATest", clock))
    }

    @Test
    fun `trusting random does not lift the clock`() {
        val policy = NondeterminismPolicy(emptySet(), listOf("random"))

        assertFalse(policy.refuses("p.Util", random))
        assertEquals(clock, policy.refused("p.Util", clock or random))
    }

    @Test
    fun `a trusted pattern lifts every group of the class and its nested classes`() {
        val policy = NondeterminismPolicy(setOf("p.ATest"), listOf("p.Client", "p.ATest"))

        assertFalse(policy.refuses("p.Client", network or clock))
        assertFalse(policy.refuses("p.Client\$Inner", network))
        assertTrue(policy.refuses("p.Other", network))
        assertTrue(policy.refuses("p.ATest", clock))
    }

    @Test
    fun `a fixture class refuses for a duration and group trust does not lift it`() {
        val policy = NondeterminismPolicy(setOf("p.ATest"), listOf("clock", "random"), setOf("p.Helper"))

        assertEquals(duration, policy.refused("p.Helper", duration))
        assertEquals(clock or random, policy.refused("p.Helper", clock or random))
        assertFalse(policy.refuses("p.Util", clock or random))
    }

    @Test
    fun `a trusted pattern lifts a fixture class`() {
        val policy = NondeterminismPolicy(emptySet(), listOf("p.Helper"), setOf("p.Helper", "p.Other"))

        assertFalse(policy.refuses("p.Helper", duration or clock))
        assertTrue(policy.refuses("p.Other", duration))
    }

    @Test
    fun `a wildcard pattern matches a package`() {
        val policy = NondeterminismPolicy(emptySet(), listOf("p.http.*"))

        assertFalse(policy.refuses("p.http.Client", network))
        assertTrue(policy.refuses("p.Client", network))
    }
}
