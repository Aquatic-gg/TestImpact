package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.change.UnknownReason
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.smoke.SmokeFixtures.main
import gg.aquatic.testimpact.smoke.SmokeFixtures.name
import gg.aquatic.testimpact.smoke.SmokeFixtures.request
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.io.path.createDirectories
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmokeReachTest {

    @TempDir
    lateinit var directory: Path

    private val appMain = name("app.Main")

    private fun universe(main: String? = appMain, files: Map<String, String> = emptyMap()) =
        SmokeFixtures.universe(directory, main, files)

    private fun decide(
        universe: List<Path>,
        vararg files: ChangedFile,
        patterns: Collection<String> = emptyList(),
        red: RedState = RedState.NONE,
    ) = SmokeReach.decide(request(universe, SmokeFixtures.known(*files), patterns, red))

    @Test
    fun `a change decides by whether the root reaches the changed class`() {
        val universe = universe()
        val reachable = SmokeFixtures.forward(SmokeFixtures.graph(universe), appMain)
        val classes = SmokeFixtures.classNames.filter { it.startsWith(name("app.")) || it.startsWith(name("lib.")) }
        assertTrue(classes.any { it in reachable } && classes.any { it !in reachable }, "the fixture needs both kinds")
        for (changed in classes) {
            val decision = decide(universe, main(changed))
            if (changed in reachable) {
                assertEquals(SmokeReason.REACHED, decision.reason, "$changed is reachable from the root")
                assertTrue(decision.reached.isNotEmpty())
            } else {
                assertEquals(SmokeReason.UNREACHED, decision.reason, "$changed is not reachable: ${decision.detail}")
                assertTrue(decision.skip)
            }
        }
    }

    @Test
    fun `the reached path starts at the change and ends at a root`() {
        val decision = decide(universe(), main(name("lib.Helper")))
        val path = decision.reached.single()
        assertEquals(name("lib.Helper"), path.start)
        assertEquals(appMain, path.edges.last().from)
    }

    @Test
    fun `a test source that declares no class of the classpath is a skip`() {
        val test = SmokeFixtures.source("plugin/src/test/java", name("other.Unrelated"))
        assertEquals(SmokeReason.UNREACHED, decide(universe(), test).reason)
    }

    @Test
    fun `a test source whose class is on the smoke classpath is harness code and runs`() {
        val test = SmokeFixtures.source("plugin/src/test/java", name("app.Orphan"))
        val decision = decide(universe(), test)
        assertEquals(SmokeReason.HARNESS_CHANGED, decision.reason)
        assertTrue(!decision.skip)
    }

    @Test
    fun `a smoke source set runs whether or not its classes are on the classpath`() {
        val universe = universe()
        for (set in listOf("smokeTest", "integrationSmokeTest")) {
            val harness = SmokeFixtures.source("harness/src/$set/kotlin", name("harness.Scenario"))
            assertEquals(SmokeReason.HARNESS_CHANGED, decide(universe, harness).reason, set)
        }
        val plain = SmokeFixtures.source("harness/src/smoke/kotlin", name("harness.Scenario"))
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decide(universe, plain).reason)
        val unrelated = SmokeFixtures.source("harness/src/integrationTest/kotlin", name("harness.Scenario"))
        assertEquals(SmokeReason.UNREACHED, decide(universe, unrelated).reason)
    }

    @Test
    fun `harness code of a main-like set on the classpath runs whatever the descriptor roots are`() {
        val universe = pluginJarAndHarness(name("app.Orphan"))
        for (set in listOf("smoke/src/main/java", "harness/src/smoke/java")) {
            val decision = decide(universe, SmokeFixtures.source(set, name("app.Orphan")))
            assertEquals(SmokeReason.HARNESS_CHANGED, decision.reason, "$set: ${decision.detail}")
            assertContains(decision.detail, "without a plugin descriptor")
        }
    }

    @Test
    fun `a class of the descriptor jar no root reaches stays a skip beside a harness directory`() {
        val universe = pluginJarAndHarness(name("app.Orphan"))
        val island = decide(universe, main(name("dyn.Island")))
        assertEquals(SmokeReason.UNREACHED, island.reason, island.detail)
        assertEquals(SmokeReason.REACHED, decide(universe, main(name("lib.Helper"))).reason)
    }

    @Test
    fun `a library jar without a descriptor is not harness code`() {
        val (plugin, harness) = pluginJarAndHarness(name("app.Orphan"))
        val library = jar(harness, directory.resolve("library.jar"))
        val decision = decide(listOf(plugin, library), main(name("app.Orphan")))
        assertEquals(SmokeReason.UNREACHED, decision.reason, decision.detail)
    }

    /** A plugin jar with a descriptor naming the app main and every fixture class but [moved], and a class directory holding [moved]. */
    private fun pluginJarAndHarness(moved: String): List<Path> {
        val plugin = SmokeFixtures.universe(directory.resolve("plugin"), appMain).single()
        val entry = moved.replace('.', '/') + ".class"
        val harness = directory.resolve("harness")
        harness.resolve(entry).parent.createDirectories()
        Files.move(plugin.resolve(entry), harness.resolve(entry))
        return listOf(jar(plugin, directory.resolve("plugin.jar")), harness)
    }

    private fun jar(source: Path, target: Path): Path {
        val files = Files.walk(source).use { stream -> stream.filter { Files.isRegularFile(it) }.sorted().toList() }
        JarOutputStream(Files.newOutputStream(target)).use { out ->
            for (file in files) {
                out.putNextEntry(JarEntry(source.relativize(file).joinToString("/")))
                Files.copy(file, out)
                out.closeEntry()
            }
        }
        return target
    }

    @Test
    fun `an unreadable class file a root reaches is a run`() {
        val universe = universe()
        val broken = directory.resolve(name("lib.Helper").replace('.', '/') + ".class")
        Files.write(broken, byteArrayOf(0, 1, 2, 3))
        val decision = decide(universe, main(appMain))
        assertTrue(!decision.skip, decision.detail)
        assertEquals(SmokeReason.DYNAMIC_LOADING, decision.reason, decision.detail)
        assertContains(decision.detail, name("lib.Helper"))
    }

    @Test
    fun `without descriptor entries or patterns every class is a root`() {
        val universe = universe(main = null)
        for (changed in SmokeFixtures.classNames.filter { it.startsWith(name("app.")) }) {
            assertEquals(SmokeReason.REACHED, decide(universe, main(changed)).reason, changed)
        }
    }

    @Test
    fun `a pattern makes the matching classes the roots`() {
        val universe = universe(main = null)
        val orphan = decide(universe, main(name("app.Orphan")), patterns = listOf("Main"))
        val deep = decide(universe, main(name("lib.Deep")), patterns = listOf("Orphan"))
        assertEquals(SmokeReason.UNREACHED, orphan.reason)
        assertEquals(SmokeReason.REACHED, deep.reason)
    }

    @Test
    fun `nothing configured is a run that reads nothing`() {
        val request = SmokeRequest(
            emptyList(), emptyList(), SmokeFixtures.known(main(appMain)), RedState.NONE,
            scan = { error("must not scan") },
            seedScan = { error("must not scan") },
            entryScan = { error("must not scan") },
            descriptors = { error("must not read") },
        )
        assertEquals(SmokeReason.NOT_CONFIGURED, SmokeReach.decide(request).reason)
    }

    @Test
    fun `a missing base and a failed analysis are different runs`() {
        val universe = universe()
        val noBase = SmokeReach.decide(request(universe, ChangeDetection.Unknown(UnknownReason.BASE_REF_NOT_FOUND, "x")))
        val failed = SmokeReach.decide(request(universe, ChangeDetection.Unknown(UnknownReason.GIT_FAILED, "x")))
        assertEquals(SmokeReason.NO_BASE, noBase.reason)
        assertEquals(SmokeReason.ANALYSIS_ERROR, failed.reason)
    }

    @Test
    fun `red or owed memory forces a run even for an unreachable change`() {
        val universe = universe()
        val unreached = main(name("app.Orphan"))
        assertTrue(decide(universe, unreached).skip)
        val red = RedState.NONE.finished(RunPhase.FULL, setOf("a.B"), unknown = false)
        val owed = RedState.NONE.finished(RunPhase.FULL, emptySet(), unknown = true)
        for (state in listOf(red, owed, RedState.CORRUPT)) {
            assertEquals(SmokeReason.RED_MEMORY, decide(universe, unreached, red = state).reason)
        }
    }

    @Test
    fun `build scripts, catalogs and the wrapper force a run`() {
        val universe = universe()
        val paths = mapOf(
            "build.gradle.kts" to FileKind.BUILD_LOGIC,
            "plugin/build.gradle.kts" to FileKind.BUILD_LOGIC,
            "gradle/libs.versions.toml" to FileKind.OTHER,
            "gradle/wrapper/gradle-wrapper.properties" to FileKind.OTHER,
        )
        for ((path, kind) in paths) {
            val decision = decide(universe, SmokeFixtures.other(path, kind))
            assertEquals(SmokeReason.BUILD_INPUT, decision.reason, path)
        }
    }

    @Test
    fun `any resource of any source set forces a run`() {
        val universe = universe()
        for (path in listOf("plugin/src/main/resources/plugin.yml", "plugin/src/test/resources/data.json")) {
            val decision = decide(universe, SmokeFixtures.other(path, FileKind.RESOURCE, path.substringAfter("resources/")))
            assertEquals(SmokeReason.RESOURCE, decision.reason, path)
        }
    }

    @Test
    fun `an unknown data file is a run and documentation is not`() {
        val universe = universe()
        assertEquals(SmokeReason.UNKNOWN_FILE, decide(universe, SmokeFixtures.other("data/table.bin", FileKind.OTHER)).reason)
        for (path in listOf("README.md", "docs/wiki/Home.md", ".github/workflows/ci.yml", "LICENSE")) {
            assertEquals(SmokeReason.UNREACHED, decide(universe, SmokeFixtures.other(path, FileKind.OTHER)).reason, path)
        }
    }

    @Test
    fun `a graph that cannot be read is a run`() {
        val request = SmokeRequest(
            universe(), emptyList(), SmokeFixtures.known(main(appMain)), RedState.NONE,
            scan = { ClassGraphResult.Unknown(listOf(ClassProblem("a.jar", "corrupt"))) },
        )
        val decision = SmokeReach.decide(request)
        assertEquals(SmokeReason.GRAPH_UNKNOWN, decision.reason)
        assertTrue("a.jar" in decision.detail)
    }

    @Test
    fun `a source whose classes cannot be resolved is not mapped`() {
        val snapshot = FileSnapshot("plugin/src/main/kotlin/Alias.kt", FileKind.SOURCE, classesResolved = false)
        val file = ChangedFile(ChangeStatus.MODIFIED, snapshot, snapshot)
        assertEquals(SmokeReason.CHANGE_NOT_MAPPED, decide(universe(), file).reason)
    }

    @Test
    fun `a production source with no class in the universe is outside the graph`() {
        val universe = universe()
        val foreign = main("other.Foreign")
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decide(universe, foreign).reason)
        val deleted = ChangedFile(ChangeStatus.DELETED, foreign.before, null)
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decide(universe, deleted).reason)
        for (set in listOf("test", "testFixtures", "jmh", "functionalTest")) {
            val outside = SmokeFixtures.source("plugin/src/$set/java", "other.Foreign")
            assertEquals(SmokeReason.UNREACHED, decide(universe, outside).reason, set)
        }
    }

    @Test
    fun `a descriptor entry naming no class is a run`() {
        val universe = universe(main = name("app.Missing"))
        val decision = decide(universe, main(name("app.Orphan")))
        assertEquals(SmokeReason.ROOT_MISSING, decision.reason)
        assertTrue(name("app.Missing") in decision.detail)
    }

    @Test
    fun `a bad or empty pattern is a run`() {
        val universe = universe(main = null)
        for (pattern in listOf("not a pattern!", "NoSuchClass")) {
            val decision = decide(universe, main(name("app.Orphan")), patterns = listOf(pattern))
            assertEquals(SmokeReason.ROOT_MISSING, decision.reason, pattern)
        }
    }

    @Test
    fun `dynamic loading below a root makes a change inside the universe a run`() {
        val universe = universe(main = name("dyn.DynMain"))
        val island = decide(universe, main(name("dyn.Island")))
        assertEquals(SmokeReason.DYNAMIC_LOADING, island.reason)
        assertTrue(name("dyn.Loader") in island.detail)
        val outside = decide(universe, main("other.Foreign"))
        assertEquals(SmokeReason.OUTSIDE_GRAPH, outside.reason)
    }

    @Test
    fun `a dynamic class no root reaches does not veto`() {
        val universe = universe(main = appMain)
        assertTrue(name("dyn.Quiet") in SmokeFixtures.classNames)
        assertEquals(SmokeReason.UNREACHED, decide(universe, main(name("dyn.Island"))).reason)
    }

    @Test
    fun `a change outside the universe is a skip even below dynamic loading`() {
        val universe = universe(main = name("dyn.DynMain"))
        val test = SmokeFixtures.source("plugin/src/test/java", "other.OnlyTest")
        assertEquals(SmokeReason.UNREACHED, decide(universe, test).reason)
    }

    @Test
    fun `a decision is the same on every call`() {
        val universe = universe()
        val first = decide(universe, main(name("lib.Helper")))
        assertEquals(first, decide(universe, main(name("lib.Helper"))))
    }
}
