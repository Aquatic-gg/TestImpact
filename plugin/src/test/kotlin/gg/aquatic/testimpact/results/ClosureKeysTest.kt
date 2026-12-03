package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.cache.ContentKey
import gg.aquatic.testimpact.graph.ClassFacts
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.seed.NondeterministicCall
import gg.aquatic.testimpact.seed.SeedFacts
import gg.aquatic.testimpact.seed.SeedGraph
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.seed.internal.NondeterministicApis
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ClosureKeysTest {

    private fun content(text: String): ContentKey =
        ContentKey.of(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    private fun facts(name: String, vararg references: String, outer: String? = null) = ClassFacts(
        name = name,
        access = 0,
        sourceFile = null,
        supertypes = emptyList(),
        outer = outer,
        references = references.toList().sorted(),
        inlineSources = emptyList(),
        constantScope = null,
        constantFields = emptyList(),
        isKotlin = false,
        typeAliasScope = null,
    )

    private val clock = NondeterministicApis.CLOCK

    private fun seed(name: String, literals: List<String> = emptyList(), dynamic: Boolean = false, nondeterministic: Int = 0) =
        SeedFacts(
            name, literals, dynamic, false, emptyList(),
            nondeterministic = nondeterministic,
            nondeterministicCalls = NondeterministicApis.names(nondeterministic).map {
                NondeterministicCall(NondeterministicApis.bitOf(it), "x.$it")
            },
        )

    private class Project(val classes: List<ClassFacts>, val seeds: List<SeedFacts>, val contents: Map<String, ContentKey>) {
        fun keys(rules: SeedRules = SeedRules.NONE, policy: NondeterminismPolicy = NondeterminismPolicy.NONE): ClosureKeys =
            ClosureKeys.of(DependencyGraph.of(classes), SeedGraph.of(seeds, emptyList(), rules), contents, policy)
    }

    private fun project(
        classes: List<ClassFacts>,
        seeds: List<SeedFacts> = classes.map { seed(it.name) },
        versions: Map<String, String> = emptyMap(),
        missing: Set<String> = emptySet(),
    ) = Project(
        classes,
        seeds,
        classes.map { it.name }.filter { it !in missing }.associateWith { content(it + ":" + (versions[it] ?: "1")) },
    )

    private val chain = listOf(facts("p.A", "p.B"), facts("p.B", "p.C"), facts("p.C"), facts("p.D"))

    @Test
    fun `keys are stable across runs and independent of the order of the classes`() {
        val first = project(chain).keys()
        val second = project(chain.reversed()).keys()

        for (name in listOf("p.A", "p.B", "p.C", "p.D")) {
            assertNotNull(first.key(name))
            assertEquals(first.key(name), second.key(name))
        }
        assertNotEquals(first.key("p.A"), first.key("p.D"))
    }

    @Test
    fun `a change in a transitive class moves every key above it and none beside it`() {
        val before = project(chain).keys()
        val after = project(chain, versions = mapOf("p.C" to "2")).keys()

        for (name in listOf("p.A", "p.B", "p.C")) assertNotEquals(before.key(name), after.key(name), name)
        assertEquals(before.key("p.D"), after.key("p.D"))
    }

    @Test
    fun `a change in a class that is only depended on from above leaves the keys below it`() {
        val before = project(chain).keys()
        val after = project(chain, versions = mapOf("p.A" to "2")).keys()

        assertNotEquals(before.key("p.A"), after.key("p.A"))
        assertEquals(before.key("p.B"), after.key("p.B"))
        assertEquals(before.key("p.C"), after.key("p.C"))
    }

    @Test
    fun `members of a cycle share one key that changes with any member or anything below`() {
        val cycle = listOf(facts("p.A", "p.B"), facts("p.B", "p.A", "p.C"), facts("p.C"))
        val before = project(cycle).keys()

        assertEquals(before.key("p.A"), before.key("p.B"))
        assertNotEquals(before.key("p.A"), before.key("p.C"))
        assertNotEquals(before.key("p.A"), project(cycle, versions = mapOf("p.B" to "2")).keys().key("p.A"))
        assertNotEquals(before.key("p.A"), project(cycle, versions = mapOf("p.C" to "2")).keys().key("p.A"))
    }

    @Test
    fun `a class named in a string constant is part of the closure of the class that holds it`() {
        val classes = listOf(facts("p.A"), facts("p.B"))
        val seeds = listOf(seed("p.A", literals = listOf("p.B")), seed("p.B"))
        val before = project(classes, seeds).keys()
        val after = project(classes, seeds, versions = mapOf("p.B" to "2")).keys()

        assertNotEquals(before.key("p.A"), after.key("p.A"))
        assertNotEquals(before.key("p.B"), after.key("p.B"))
    }

    @Test
    fun `a nested class that is never referenced still moves the key of its top level class`() {
        val classes = listOf(facts("p.T"), facts("p.T\$Inner", outer = "p.T"))
        val before = project(classes).keys()
        val after = project(classes, versions = mapOf("p.T\$Inner" to "2")).keys()

        assertNotEquals(before.key("p.T"), after.key("p.T"))
    }

    @Test
    fun `a nondeterministic class refuses itself and every class above it`() {
        val seeds = listOf(seed("p.A"), seed("p.B", nondeterministic = clock), seed("p.C"), seed("p.D"))
        val keys = project(chain, seeds).keys()

        assertNull(keys.key("p.A"))
        assertNull(keys.key("p.B"))
        assertEquals(KeyRefusal.NONDETERMINISTIC, keys.refusal("p.A"))
        assertEquals(KeyRefusal.NONDETERMINISTIC, keys.refusal("p.B"))
        assertNotNull(keys.key("p.C"))
        assertNotNull(keys.key("p.D"))
        assertNull(keys.refusal("p.C"))
    }

    @Test
    fun `a dynamic class and a class under a dynamic package refuse the classes above them`() {
        val seeds = listOf(seed("p.A"), seed("p.B"), seed("p.C", dynamic = true), seed("p.D"))
        val keys = project(chain, seeds).keys()

        assertEquals(KeyRefusal.DYNAMIC, keys.refusal("p.A"))
        assertEquals(KeyRefusal.DYNAMIC, keys.refusal("p.C"))
        assertNotNull(keys.key("p.D"))

        val byRule = project(listOf(facts("q.X", "r.Y"), facts("r.Y"))).keys(SeedRules.of(listOf("r"), emptyList()))
        assertEquals(KeyRefusal.DYNAMIC, byRule.refusal("q.X"))
    }

    @Test
    fun `a class without a content key or without seed facts has no key`() {
        val withoutContent = project(chain, missing = setOf("p.C")).keys()
        assertEquals(KeyRefusal.NO_CONTENT_KEY, withoutContent.refusal("p.A"))
        assertNotNull(withoutContent.key("p.D"))

        val withoutSeeds = project(chain, seeds = listOf(seed("p.A"), seed("p.B"), seed("p.D"))).keys()
        assertEquals(KeyRefusal.NO_CONTENT_KEY, withoutSeeds.refusal("p.B"))
        assertEquals(KeyRefusal.NO_CONTENT_KEY, withoutSeeds.refusal("p.Unknown"))
        assertNull(withoutSeeds.key("p.Unknown"))
    }

    @Test
    fun `a nondeterministic class has a more specific reason than a missing key`() {
        val seeds = listOf(seed("p.A", nondeterministic = clock), seed("p.B"), seed("p.C"), seed("p.D"))
        val keys = project(chain, seeds, missing = setOf("p.C")).keys()

        assertEquals(KeyRefusal.NONDETERMINISTIC, keys.refusal("p.A"))
    }

    @Test
    fun `a duration read outside the test roots leaves the classes above it keyed`() {
        val seeds = listOf(seed("p.A"), seed("p.B", nondeterministic = NondeterministicApis.DURATION), seed("p.C"), seed("p.D"))
        val keys = project(chain, seeds).keys(policy = NondeterminismPolicy(setOf("p.A")))

        assertNotNull(keys.key("p.A"))
        assertNotNull(keys.key("p.B"))
        assertNull(keys.witness("p.A", KeyRefusal.NONDETERMINISTIC))
    }

    @Test
    fun `a duration read inside the test roots refuses`() {
        val seeds = listOf(seed("p.A"), seed("p.B", nondeterministic = NondeterministicApis.DURATION), seed("p.C"), seed("p.D"))
        val keys = project(chain, seeds).keys(policy = NondeterminismPolicy(setOf("p.A", "p.B")))

        assertNull(keys.key("p.A"))
        assertEquals("p.B", keys.witness("p.A", KeyRefusal.NONDETERMINISTIC))
    }

    @Test
    fun `a clock read outside the test roots refuses and names its class as the witness`() {
        val seeds = listOf(seed("p.A"), seed("p.B"), seed("p.C", nondeterministic = clock), seed("p.D"))
        val keys = project(chain, seeds).keys(policy = NondeterminismPolicy(setOf("p.A")))

        assertNull(keys.key("p.A"))
        assertEquals("p.C", keys.witness("p.A", KeyRefusal.NONDETERMINISTIC))
        assertEquals("p.C", keys.witness("p.C", KeyRefusal.NONDETERMINISTIC))
        assertNull(keys.witness("p.D", KeyRefusal.NONDETERMINISTIC))
        assertNull(keys.witness("p.Unknown", KeyRefusal.NONDETERMINISTIC))
    }

    @Test
    fun `with two tainting classes the witness is the smallest name`() {
        val classes = listOf(facts("p.A", "p.Z", "p.M"), facts("p.Z"), facts("p.M"))
        val seeds = listOf(seed("p.A"), seed("p.Z", nondeterministic = clock), seed("p.M", nondeterministic = clock))
        val keys = project(classes, seeds).keys()

        assertEquals("p.M", keys.witness("p.A", KeyRefusal.NONDETERMINISTIC))
    }

    @Test
    fun `a witness below the class beats none and a nearer one is not preferred over a smaller name`() {
        val classes = listOf(facts("p.A", "p.B", "p.Y"), facts("p.B", "p.C"), facts("p.C"), facts("p.Y"))
        val seeds = listOf(seed("p.A"), seed("p.B"), seed("p.C", nondeterministic = clock), seed("p.Y", nondeterministic = clock))
        val keys = project(classes, seeds).keys()

        assertEquals("p.C", keys.witness("p.A", KeyRefusal.NONDETERMINISTIC))
        assertEquals("p.C", keys.witness("p.B", KeyRefusal.NONDETERMINISTIC))
    }

    @Test
    fun `a trusted pattern keeps a clock class and everything above it keyed`() {
        val seeds = listOf(seed("p.A"), seed("p.B"), seed("p.C", nondeterministic = clock), seed("p.D"))
        val policy = NondeterminismPolicy(setOf("p.A"), listOf("C"))
        val keys = project(chain, seeds).keys(policy = policy)

        assertNotNull(keys.key("p.A"))
        assertNull(keys.refusal("p.A"))
    }

    @Test
    fun `a trusted pattern never reaches a test class`() {
        val seeds = listOf(seed("p.A", nondeterministic = clock), seed("p.B"), seed("p.C"), seed("p.D"))
        val keys = project(chain, seeds).keys(policy = NondeterminismPolicy(setOf("p.A"), listOf("A", "clock", "random")))

        assertNull(keys.key("p.A"))
        assertEquals("p.A", keys.witness("p.A", KeyRefusal.NONDETERMINISTIC))
    }

    @Test
    fun `a dynamic taint keeps its own witness next to a nondeterministic one`() {
        val seeds = listOf(seed("p.A"), seed("p.B", dynamic = true), seed("p.C", nondeterministic = clock), seed("p.D"))
        val keys = project(chain, seeds).keys()

        assertEquals(KeyRefusal.NONDETERMINISTIC, keys.refusal("p.A"))
        assertEquals("p.B", keys.witness("p.A", KeyRefusal.DYNAMIC))
        assertEquals("p.C", keys.witness("p.A", KeyRefusal.NONDETERMINISTIC))
        assertNull(keys.witness("p.A", KeyRefusal.NO_CONTENT_KEY))
    }

    @Test
    fun `a chain of fifty thousand classes is keyed without a stack overflow`() {
        val size = 50_000
        val classes = (0 until size).map { i -> if (i + 1 < size) facts("p.C$i", "p.C${i + 1}") else facts("p.C$i") }
        val before = project(classes).keys()
        val after = project(classes, versions = mapOf("p.C${size - 1}" to "2")).keys()

        assertNotNull(before.key("p.C0"))
        assertNotEquals(before.key("p.C0"), after.key("p.C0"))
        assertEquals(before.key("p.C0"), project(classes).keys().key("p.C0"))
    }
}
