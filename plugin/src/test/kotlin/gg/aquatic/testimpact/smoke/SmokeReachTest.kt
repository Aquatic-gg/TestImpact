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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SmokeReachTest {

    @TempDir
    lateinit var directory: Path

    private val appMain = name("app.Main")

    /** The fixture classes as a jar, since only a jar is a plugin; [prepare] changes its content before it is packed. */
    private fun universe(main: String? = appMain, files: Map<String, String> = emptyMap(), prepare: (Path) -> Unit = {}): List<Path> {
        val content = SmokeFixtures.universe(directory.resolve("content"), main, files).single()
        prepare(content)
        return listOf(jar(content, directory.resolve("fixture.jar")))
    }

    private fun classFile(root: Path, className: String): Path = root.resolve(className.replace('.', '/') + ".class")

    private fun decide(
        universe: List<Path>,
        vararg files: ChangedFile,
        patterns: Collection<String> = emptyList(),
        red: RedState = RedState.NONE,
        dataNamed: (String) -> Boolean = { true },
    ) = SmokeReach.decide(request(universe, SmokeFixtures.known(*files), patterns, red, dataNamed))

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
    fun `a main-like set named for smoke runs even when its class sits in a plugin jar`() {
        val decision = decide(universe(), SmokeFixtures.source("harness/src/smokeHarness/kotlin", name("app.Orphan")))
        assertEquals(SmokeReason.HARNESS_CHANGED, decision.reason, decision.detail)
        assertTrue(!decision.skip)
    }

    @Test
    fun `harness code of a main-like set on the classpath runs whatever the descriptor roots are`() {
        val universe = pluginJarAndHarness(name("app.Orphan"))
        for (set in listOf("smoke/src/main/java", "harness/src/smoke/java")) {
            val decision = decide(universe, SmokeFixtures.source(set, name("app.Orphan")))
            assertEquals(SmokeReason.HARNESS_CHANGED, decision.reason, "$set: ${decision.detail}")
            assertContains(decision.detail, "no plugin jar")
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
    fun `a jar without a descriptor is harness code like a directory`() {
        val (plugin, harness) = pluginJarAndHarness(name("app.Orphan"))
        val library = jar(harness, directory.resolve("library.jar"))
        val decision = decide(listOf(plugin, library), main(name("app.Orphan")))
        assertEquals(SmokeReason.HARNESS_CHANGED, decision.reason, decision.detail)
        assertContains(decision.detail, "no plugin jar")
    }

    @Test
    fun `a class of the descriptor jar that only the harness calls is reached`() {
        val alone = universe()
        assertTrue(name("lib.Deep") !in SmokeFixtures.forward(SmokeFixtures.graph(alone), appMain), "the fixture needs a class the root does not reach")
        assertEquals(SmokeReason.UNREACHED, decide(alone, main(name("lib.Deep"))).reason)
        val (plugin, harness) = pluginJarAndHarness(name("app.Orphan"))
        for (element in listOf(harness, jar(harness, directory.resolve("library.jar")))) {
            val decision = decide(listOf(plugin, element), main(name("lib.Deep")))
            assertEquals(SmokeReason.REACHED, decision.reason, "$element: ${decision.detail}")
            assertEquals(name("app.Orphan"), decision.reached.single().edges.last().from)
        }
    }

    @Test
    fun `an element whose descriptor names no entry point is harness code`() {
        val (plugin, harness) = pluginJarAndHarness(name("app.Orphan"))
        Files.writeString(harness.resolve("plugin.yml"), "name: NoMain\n")
        val decision = decide(listOf(plugin, harness), main(name("app.Orphan")))
        assertEquals(SmokeReason.HARNESS_CHANGED, decision.reason, decision.detail)
    }

    @Test
    fun `a class directory is harness code even with a descriptor entry, since a server starts a plugin from a jar`() {
        val (plugin, harness) = pluginJarAndHarness(name("app.Orphan"))
        Files.writeString(harness.resolve("plugin.yml"), "main: ${name("app.Orphan")}\n")
        val decision = decide(listOf(plugin, harness), main(name("app.Orphan")))
        assertEquals(SmokeReason.HARNESS_CHANGED, decision.reason, decision.detail)
        val merged = SmokeFixtures.universe(directory.resolve("merged"), appMain)
        for (changed in listOf(name("dyn.Island"), name("lib.Deep"))) {
            assertEquals(SmokeReason.HARNESS_CHANGED, decide(merged, main(changed)).reason, changed)
        }
    }

    @Test
    fun `a changed class the classpath uses but does not hold is a run`() {
        val universe = universe { Files.delete(classFile(it, name("lib.Deep"))) }
        for (set in listOf("test", "integrationTest", "jmh")) {
            val decision = decide(universe, SmokeFixtures.source("storage/src/$set/java", name("lib.Deep")))
            assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, "$set: ${decision.detail}")
            assertContains(decision.detail, name("app.Orphan"))
        }
        val nested = decide(universe, SmokeFixtures.source("storage/src/test/java", name("lib")))
        assertEquals(SmokeReason.UNREACHED, nested.reason, "a package is no class: ${nested.detail}")
    }

    @Test
    fun `a changed class a literal names but the classpath does not hold is a run`() {
        val universe = universe { Files.delete(classFile(it, name("dyn.ConstTarget"))) }
        val decision = decide(universe, SmokeFixtures.source("storage/src/test/java", name("dyn.ConstTarget")))
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, decision.detail)
        assertContains(decision.detail, name("dyn.ConstMain"))
    }

    @Test
    fun `a deleted class a service file still names is a run`() {
        val universe = universe(files = mapOf("META-INF/services/java.lang.Runnable" to "smoke.harness.Gone\n"))
        val gone = SmokeFixtures.source("testing/smoke/src/test/java", "smoke.harness.Gone")
        val deleted = ChangedFile(ChangeStatus.DELETED, gone.before, null)
        val decision = decide(universe, deleted)
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, decision.detail)
        assertContains(decision.detail, "META-INF/services/java.lang.Runnable")
    }

    @Test
    fun `a class nested in a changed class that a service file names but the classpath does not hold is a run`() {
        val gone = name("app.Orphan") + "\$Gone"
        val universe = universe(files = mapOf("META-INF/services/java.lang.Runnable" to "$gone\n"))
        val decision = decide(universe, main(name("app.Orphan")))
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, decision.detail)
        assertContains(decision.detail, gone)
    }

    @Test
    fun `a class that is gone is a run, since the classpath cannot show what used it`() {
        val universe = universe()
        for (directory in listOf("testing/smoke/src/test/java", "storage/src/test/java", "plugin/src/main/java")) {
            val unnamed = SmokeFixtures.source(directory, "smoke.harness.Unnamed")
            val deleted = decide(universe, ChangedFile(ChangeStatus.DELETED, unnamed.before, null))
            assertEquals(SmokeReason.OUTSIDE_GRAPH, deleted.reason, "$directory: ${deleted.detail}")
        }
        val kept = SmokeFixtures.source("plugin/src/main/java", name("app.Orphan"))
        val before = assertNotNull(kept.before)
        val renamed = ChangedFile(ChangeStatus.MODIFIED, before.copy(classes = listOf(name("app.Orphan"), "app.Former")), kept.after)
        val decision = decide(universe, renamed)
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, decision.detail)
        assertContains(decision.detail, "app.Former")
        val moved = SmokeFixtures.source("storage/src/test/java", "other.Unrelated")
        val elsewhere = ChangedFile(ChangeStatus.RENAMED, moved.before?.copy(path = "storage/src/test/java/old/Unrelated.java"), moved.after)
        assertEquals(SmokeReason.UNREACHED, decide(universe, elsewhere).reason, "a moved file keeps its classes")
    }

    @Test
    fun `a production source with one class on the classpath and one off it is a run`() {
        val source = SmokeFixtures.source("plugin/src/main/java", name("app.Orphan"))
        val both = listOf(name("app.Orphan"), "app.Elsewhere")
        val split = ChangedFile(ChangeStatus.MODIFIED, source.before?.copy(classes = both), source.after?.copy(classes = both))
        val universe = universe()
        val decision = decide(universe, split)
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, decision.detail)
        assertContains(decision.detail, "app.Elsewhere")
        assertEquals(SmokeReason.UNREACHED, decide(universe, main(name("app.Orphan"))).reason)
    }

    @Test
    fun `a source whose earlier classes cannot be told is a run`() {
        val test = SmokeFixtures.source("storage/src/test/java", "other.Unrelated")
        val unknown = ChangedFile(ChangeStatus.MODIFIED, test.before?.copy(classes = emptyList(), classesResolved = false), test.after)
        val decision = decide(universe(), unknown)
        assertTrue(!decision.skip, decision.detail)
        assertEquals(SmokeReason.CHANGE_NOT_MAPPED, decision.reason, decision.detail)
    }

    @Test
    fun `a changed source whose class file cannot be read is a run`() {
        val universe = universe { Files.write(classFile(it, name("app.Orphan")), byteArrayOf(0, 1, 2, 3)) }
        for (set in listOf("main", "test")) {
            val decision = decide(universe, SmokeFixtures.source("plugin/src/$set/java", name("app.Orphan")))
            assertTrue(!decision.skip, "$set: ${decision.detail}")
        }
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
        val universe = universe { Files.write(classFile(it, name("lib.Helper")), byteArrayOf(0, 1, 2, 3)) }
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
    fun `a pattern adds the matching classes to the descriptor roots`() {
        val universe = universe()
        assertEquals(SmokeReason.UNREACHED, decide(universe, main(name("lib.Deep"))).reason)
        assertEquals(SmokeReason.REACHED, decide(universe, main(name("lib.Deep")), patterns = listOf("Orphan")).reason)
        assertEquals(SmokeReason.UNREACHED, decide(universe, main(name("dyn.Island")), patterns = listOf("Orphan")).reason)
    }

    @Test
    fun `without a descriptor entry a pattern narrows nothing`() {
        val bare = universe(main = null)
        assertEquals(SmokeReason.REACHED, decide(bare, main(name("app.Orphan")), patterns = listOf("Main")).reason)
        val harness = directory.resolve("other").createDirectories()
        val beside = decide(bare + harness, main(name("dyn.Island")), patterns = listOf("Main"))
        assertEquals(SmokeReason.REACHED, beside.reason, beside.detail)
    }

    @Test
    fun `nothing configured is a run that reads nothing`() {
        val request = SmokeRequest(
            emptyList(), emptyList(), SmokeFixtures.known(main(appMain)), RedState.NONE,
            scan = { error("must not scan") },
            seedScan = { error("must not scan") },
            entryScan = { error("must not scan") },
            descriptors = { _, _ -> error("must not read") },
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
    fun `a dump or a budget file nothing names is no unknown file`() {
        val universe = universe()
        for (path in listOf("core/api/core.api", "core/src/jmh/budgets.json")) {
            val decision = decide(universe, SmokeFixtures.other(path, FileKind.OTHER), dataNamed = { false })
            assertEquals(SmokeReason.UNREACHED, decision.reason, "$path: ${decision.detail}")
        }
    }

    @Test
    fun `a dump a build script names stays unknown file`() {
        val universe = universe()
        val dump = SmokeFixtures.other("core/api/core.api", FileKind.OTHER)
        assertEquals(SmokeReason.UNKNOWN_FILE, decide(universe, dump, dataNamed = { true }).reason)
        assertEquals(SmokeReason.UNKNOWN_FILE, decide(universe, dump).reason)
    }

    @Test
    fun `a dump a text of the classpath names is not mapped`() {
        val universe = universe(files = mapOf("config.yml" to "check: core/api/core.api\n"))
        val decision = decide(universe, SmokeFixtures.other("core/api/core.api", FileKind.OTHER), dataNamed = { false })
        assertEquals(SmokeReason.CHANGE_NOT_MAPPED, decision.reason, decision.detail)
    }

    @Test
    fun `a data file of a smoke set, a proto file and a renamed dump keep the old answer`() {
        val universe = universe()
        for (path in listOf("app/src/smokeTest/data/x.json", "core/src/main/proto/a.proto")) {
            assertEquals(SmokeReason.UNKNOWN_FILE, decide(universe, SmokeFixtures.other(path, FileKind.OTHER), dataNamed = { false }).reason, path)
        }
        val renamed = ChangedFile(
            ChangeStatus.RENAMED,
            FileSnapshot("core/api/core.api", FileKind.OTHER),
            FileSnapshot("core/src/main/data/core.bin", FileKind.OTHER),
        )
        assertEquals(SmokeReason.UNKNOWN_FILE, decide(universe, renamed, dataNamed = { false }).reason)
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
    fun `a nested jar that could not be expanded is a run before the graph is read`() {
        val request = SmokeRequest(
            universe(), emptyList(), SmokeFixtures.known(main(appMain)), RedState.NONE,
            scan = { error("the graph must not be read") },
            nestedProblems = listOf("plugin.jar!/META-INF/waves/implementation.jar is not a readable jar"),
        )
        val decision = SmokeReach.decide(request)
        assertEquals(SmokeReason.GRAPH_UNKNOWN, decision.reason)
        assertContains(decision.detail, "implementation.jar")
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
        for (set in listOf("test", "jmh", "functionalTest")) {
            val outside = SmokeFixtures.source("plugin/src/$set/java", "other.Foreign")
            assertEquals(SmokeReason.UNREACHED, decide(universe, outside).reason, set)
        }
    }

    @Test
    fun `test fixtures are loaded by other projects, so they count as production code`() {
        val fixture = SmokeFixtures.source("storage/src/testFixtures/java", "other.Fixture")
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decide(universe(), fixture).reason)
    }

    @Test
    fun `a set named for tests is test-like and any other set is main-like`() {
        val universe = universe()
        for (set in listOf("unitTests", "jmh")) {
            val outside = SmokeFixtures.source("plugin/src/$set/java", "other.Foreign")
            assertEquals(SmokeReason.UNREACHED, decide(universe, outside).reason, set)
        }
        val bootstrap = SmokeFixtures.source("plugin/src/bootstrap/java", "other.Foreign")
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decide(universe, bootstrap).reason)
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
        assertContains(island.detail, "(reflects or loads by name, scope all) via ")
        val outside = decide(universe, main("other.Foreign"))
        assertEquals(SmokeReason.OUTSIDE_GRAPH, outside.reason)
    }

    @Test
    fun `a load by constant name vetoes only a change inside its packages`() {
        val universe = universe(main = name("dyn.ConstMain"))
        val inside = decide(universe, main(name("dyn.Island")))
        assertEquals(SmokeReason.DYNAMIC_LOADING, inside.reason, inside.detail)
        assertContains(inside.detail, name("dyn.ConstMain"))
        assertContains(inside.detail, "(reflects or loads by constant name, scope packages ${name("dyn")}) via ")
        assertContains(inside.detail, "acts on the package ${name("dyn")}")
        val outside = decide(universe, main(name("lib.Deep")))
        assertEquals(SmokeReason.UNREACHED, outside.reason, outside.detail)
        assertTrue(outside.skip)
    }

    @Test
    fun `a load by a computed name vetoes a change outside its packages too`() {
        val decision = decide(universe(main = name("dyn.DynMain")), main(name("lib.Deep")))
        assertEquals(SmokeReason.DYNAMIC_LOADING, decision.reason, decision.detail)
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
