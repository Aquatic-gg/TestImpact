package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.cache.ContentKey
import gg.aquatic.testimpact.gradle.internal.ResultCacheKeys
import gg.aquatic.testimpact.gradle.internal.ResultCacheLookup
import gg.aquatic.testimpact.gradle.internal.ResultCacheRequest
import gg.aquatic.testimpact.graph.ClassFacts
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.seed.SeedFacts
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.select.TestFrameworkKind
import gg.aquatic.testimpact.select.TestTaskInput
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class ResultCacheKeysTest {
    @TempDir
    lateinit var temp: Path

    private val request = ResultCacheRequest(listOf("-Xmx1g"), emptyMap(), ".")

    private fun content(text: String): ContentKey =
        ContentKey.of(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    private fun facts(name: String, vararg references: String) = ClassFacts(
        name = name,
        access = 0,
        sourceFile = null,
        supertypes = emptyList(),
        outer = null,
        references = references.toList().sorted(),
        inlineSources = emptyList(),
        constantScope = null,
        constantFields = emptyList(),
        isKotlin = false,
        typeAliasScope = null,
    )

    private val testsRoot: Path get() = temp.resolve("tests").also(Files::createDirectories)
    private val mainRoot: Path get() = temp.resolve("main").also(Files::createDirectories)

    private fun input() = TestTaskInput(":test", listOf(testsRoot), listOf(mainRoot), TestFrameworkKind.JUNIT_PLATFORM)

    private fun known(vararg classes: ClassFacts, unreadable: List<UnreadableClass> = emptyList(), version: String = "1") =
        ClassGraphResult.Known(
            DependencyGraph.of(classes.toList()),
            unreadable,
            classes.associate { it.name to content(it.name + ":" + version) },
        )

    private fun seeds(vararg names: String, unreadable: List<UnreadableClass> = emptyList()): SeedResult =
        SeedResult.Known(SeedInputs(names.map { SeedFacts(it, emptyList(), false, false, emptyList()) }, emptyList()), unreadable)

    private fun library(content: String = "jar"): File = temp.resolve("lib.jar").also { Files.writeString(it, content) }.toFile()

    private fun keys(
        tests: ClassGraphResult = known(facts("t.ATest", "m.Main")),
        others: ClassGraphResult = known(facts("m.Main")),
        scanned: SeedResult = seeds("t.ATest", "m.Main", "m.Listener"),
        onPath: Set<File> = setOf(library()),
        request: ResultCacheRequest = this.request,
        filter: String = "f",
        toolchain: String = "17",
        gradle: String = "9.2",
        globals: Set<String> = emptySet(),
    ): ResultCacheLookup.Keys {
        val input = input().copy(globalClasses = globals)
        return ResultCacheKeys.of(
            input,
            onPath,
            emptyList(),
            SeedRules.NONE,
            request,
            toolchain,
            filter,
            { roots -> if (roots == input.testRoots) tests else others },
            { _, _ -> scanned },
            LibraryDigest(),
            gradle,
        )
    }

    private fun withListener(body: String) = ClassGraphResult.Known(
        DependencyGraph.of(listOf(facts("m.Main"), facts("m.Listener"))),
        emptyList(),
        mapOf("m.Main" to content("m.Main:1"), "m.Listener" to content(body)),
    )

    private fun keyOf(keys: ResultCacheLookup.Keys): String? =
        assertIs<ResultCacheLookup.Keys.Available>(keys).keyOf("t.ATest")

    @Test
    fun `a complete project is keyed and the test classes are listed`() {
        val available = assertIs<ResultCacheLookup.Keys.Available>(keys())

        assertEquals(listOf("t.ATest"), available.cacheable)
        assertEquals(listOf("t.ATest"), available.topLevel)
        assertNotNull(available.keyOf("t.ATest"))
    }

    @Test
    fun `unreadable jvm arguments leave the task without keys`() {
        val unreadable = request.copy(jvmArgs = listOf(ResultCacheRequest.UNREADABLE_ARGUMENTS))

        val result = assertIs<ResultCacheLookup.Keys.Unavailable>(keys(request = unreadable))

        assertEquals("the JVM arguments cannot be read", result.reason)
    }

    @Test
    fun `an incomplete class graph makes the task unavailable`() {
        assertIs<ResultCacheLookup.Keys.Unavailable>(keys(tests = ClassGraphResult.Unknown(emptyList())))
        assertIs<ResultCacheLookup.Keys.Unavailable>(keys(others = ClassGraphResult.Unknown(emptyList())))
    }

    @Test
    fun `an unreadable class or seed makes the task unavailable`() {
        val broken = listOf(UnreadableClass("m.Bad", "m/Bad.class", "truncated"))

        assertIs<ResultCacheLookup.Keys.Unavailable>(keys(others = known(facts("m.Main"), unreadable = broken)))
        assertIs<ResultCacheLookup.Keys.Unavailable>(keys(scanned = seeds("t.ATest", unreadable = broken)))
    }

    @Test
    fun `a class path entry that cannot be digested makes the task unavailable`() {
        val missing = temp.resolve("missing.jar").toFile()

        assertIs<ResultCacheLookup.Keys.Unavailable>(keys(onPath = setOf(missing)))
    }

    @Test
    fun `the key follows the filter, the jvm arguments, the library and the class content`() {
        val base = keyOf(keys())

        assertEquals(base, keyOf(keys()))
        assertNotEquals(base, keyOf(keys(filter = "other")))
        assertNotEquals(base, keyOf(keys(request = request.copy(jvmArgs = listOf("-Xmx2g")))))
        assertNotEquals(base, keyOf(keys(onPath = setOf(library("changed jar")))))
        assertNotEquals(base, keyOf(keys(tests = known(facts("t.ATest", "m.Main"), version = "2"))))
    }

    @Test
    fun `an unknown toolchain makes the task unavailable`() {
        assertIs<ResultCacheLookup.Keys.Unavailable>(keys(toolchain = ""))
    }

    @Test
    fun `the gradle version and the toolchain move the key`() {
        val base = keyOf(keys())

        assertNotEquals(base, keyOf(keys(gradle = "9.3")))
        assertNotEquals(base, keyOf(keys(toolchain = "21")))
    }

    @Test
    fun `a global extension that no test references still moves every key`() {
        val globals = setOf("m.Listener")
        val base = keyOf(keys(others = withListener("one"), globals = globals))

        assertEquals(base, keyOf(keys(others = withListener("one"), globals = globals)))
        assertNotEquals(base, keyOf(keys(others = withListener("two"), globals = globals)))
        assertEquals(
            keyOf(keys(others = withListener("one"))),
            keyOf(keys(others = withListener("two"))),
            "without a registration the listener is not part of the key",
        )
    }

    @Test
    fun `kotest project configuration and auto scanned classes move every key without any registration`() {
        val config = facts("m.Listener").copy(supertypes = listOf("io.kotest.core.config.AbstractProjectConfig"))
        val scanned = facts("m.Listener", "io.kotest.core.annotation.AutoScan")

        for (listener in listOf(config, scanned)) {
            fun others(body: String) = ClassGraphResult.Known(
                DependencyGraph.of(listOf(facts("m.Main"), listener)),
                emptyList(),
                mapOf("m.Main" to content("m.Main:1"), "m.Listener" to content(body)),
            )

            assertNotEquals(keyOf(keys(others = others("one"))), keyOf(keys(others = others("two"))))
        }
    }

    @Test
    fun `a global class that is not scanned is left to the library digest`() {
        assertNotNull(keyOf(keys(globals = setOf("lib.Listener"))))
    }

    @Test
    fun `a class below a test moves its key`() {
        val base = keyOf(keys())

        assertNotEquals(base, keyOf(keys(others = known(facts("m.Main"), version = "2"))))
    }
}
