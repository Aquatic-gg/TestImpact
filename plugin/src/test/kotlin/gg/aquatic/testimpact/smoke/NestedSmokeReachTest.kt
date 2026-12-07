package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.graph.internal.classfile.ClassBytes
import gg.aquatic.testimpact.seed.SeedScanner
import gg.aquatic.testimpact.smoke.SmokeFixtures.main
import gg.aquatic.testimpact.smoke.SmokeFixtures.name
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.readBytes
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NestedSmokeReachTest {

    @TempDir
    lateinit var directory: Path

    private val loaderClasses = listOf("dyn/DynMain.class", "dyn/Loader.class")

    private fun pack(source: Path, target: Path, extra: Map<String, ByteArray> = emptyMap()): Path {
        val files = Files.walk(source).use { stream -> stream.filter { Files.isRegularFile(it) }.sorted().toList() }
        JarOutputStream(Files.newOutputStream(target)).use { out ->
            for (file in files) {
                out.putNextEntry(JarEntry(source.relativize(file).joinToString("/")))
                Files.copy(file, out)
                out.closeEntry()
            }
            for ((entry, bytes) in extra) {
                out.putNextEntry(JarEntry(entry))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return target
    }

    /**
     * A plugin jar holding a loader (`dyn.DynMain`, `dyn.Loader`) and the jar of the other fixture classes nested at the
     * Waves entry; [entrypoint] is the class its loader manifest names, none for no manifest.
     */
    private fun pluginJar(
        entrypoint: String? = name("app.Main"),
        nestedBytes: ByteArray? = null,
        nestedExtra: Map<String, ByteArray> = emptyMap(),
        manifest: String? = entrypoint?.let { "waves-loader-manifest 1\nentrypoint $it\n" },
    ): Path {
        val content = SmokeFixtures.universe(directory.resolve("content"), null).single()
        val loader = directory.resolve("loader")
        for (entry in loaderClasses) {
            val target = loader.resolve("gg/aquatic/testimpact/smoke/fixture/$entry")
            target.parent.createDirectories()
            Files.move(content.resolve("gg/aquatic/testimpact/smoke/fixture/$entry"), target)
        }
        val nested = nestedBytes ?: pack(content, directory.resolve("implementation.jar"), nestedExtra).readBytes()
        val extra = LinkedHashMap<String, ByteArray>()
        extra["plugin.yml"] = "name: Nested\nmain: ${name("dyn.DynMain")}\n".toByteArray()
        extra[NestedJars.IMPLEMENTATION_ENTRY] = nested
        if (manifest != null) extra["META-INF/waves/loader-manifest.txt"] = manifest.toByteArray()
        return pack(loader, directory.resolve("plugin.jar"), extra)
    }

    private fun decide(plugin: Path, vararg files: ChangedFile): SmokeDecision {
        val expanded = NestedJars.expand(listOf(plugin), directory.resolve("work"))
        return SmokeReach.decide(
            SmokeRequest(
                universe = expanded.elements,
                patterns = emptyList(),
                detection = SmokeFixtures.known(*files),
                red = RedState.NONE,
                seedScan = { SeedScanner.scan(it, emptyList(), nestedJars = true) },
                nested = expanded.nestedIn,
                nestedProblems = expanded.problems,
            ),
        )
    }

    @Test
    fun `a nested class the entrypoint reaches is reached and the loader does not veto`() {
        val decision = decide(pluginJar(), main(name("app.Main")))
        assertEquals(SmokeReason.REACHED, decision.reason, decision.detail)
    }

    @Test
    fun `a nested class no root reaches is unreached`() {
        val decision = decide(pluginJar(), main(name("lib.Deep")))
        assertEquals(SmokeReason.UNREACHED, decision.reason, decision.detail)
        assertTrue(decision.skip)
    }

    @Test
    fun `a change of the loader is reached`() {
        assertEquals(SmokeReason.REACHED, decide(pluginJar(), main(name("dyn.Loader")), main(name("dyn.DynMain"))).reason)
    }

    @Test
    fun `test-only and docs-only changes are a skip`() {
        val plugin = pluginJar()
        val test = SmokeFixtures.source("plugin/src/test/java", name("other.Unrelated"))
        assertEquals(SmokeReason.UNREACHED, decide(plugin, test).reason)
        assertEquals(SmokeReason.UNREACHED, decide(plugin, SmokeFixtures.other("README.md", FileKind.OTHER)).reason)
    }

    @Test
    fun `a corrupt nested jar is a run with an unknown graph`() {
        val decision = decide(pluginJar(nestedBytes = "not a zip".toByteArray()), main(name("app.Main")))
        assertEquals(SmokeReason.GRAPH_UNKNOWN, decision.reason)
        assertContains(decision.detail, NestedJars.IMPLEMENTATION_ENTRY)
    }

    @Test
    fun `a nested jar whose entrypoint no resource names keeps the loader as a dynamic veto`() {
        val decision = decide(pluginJar(entrypoint = null), main(name("app.Main")))
        assertEquals(SmokeReason.DYNAMIC_LOADING, decision.reason, decision.detail)
    }

    private fun assertRefused(manifest: String) {
        val decision = decide(pluginJar(manifest = manifest), main(name("app.Main")))
        assertEquals(SmokeReason.DYNAMIC_LOADING, decision.reason, decision.detail)
    }

    private val entry get() = name("app.Main")

    @Test
    fun `a manifest without a header hands nothing over`() {
        assertRefused("entrypoint $entry\n")
    }

    @Test
    fun `a manifest of a version this reader does not know hands nothing over`() {
        assertRefused("waves-loader-manifest 4\nentrypoint $entry\n")
    }

    @Test
    fun `a manifest with an unknown directive hands nothing over`() {
        assertRefused("waves-loader-manifest 1\nentrypoint $entry\nspawn $entry\n")
    }

    @Test
    fun `a manifest with two entrypoints hands nothing over`() {
        assertRefused("waves-loader-manifest 1\nentrypoint $entry\nentrypoint $entry\n")
    }

    @Test
    fun `a manifest with an export before version 2 hands nothing over`() {
        assertRefused("waves-loader-manifest 1\nentrypoint $entry\nexport a.b.\n")
    }

    @Test
    fun `a manifest with an entrypoint without a value hands nothing over`() {
        assertRefused("waves-loader-manifest 1\nentrypoint\n")
    }

    @Test
    fun `a manifest without an entrypoint hands nothing over`() {
        assertRefused("waves-loader-manifest 1\nrepository https://example.org/\n")
    }

    @Test
    fun `an entrypoint outside the nested jar hands nothing over`() {
        val decision = decide(pluginJar(entrypoint = name("dyn.Loader")), main(name("app.Main")))
        assertEquals(SmokeReason.DYNAMIC_LOADING, decision.reason, decision.detail)
    }

    @Test
    fun `a manifest with comments and the newer directives still hands over`() {
        val manifest = "# built\nwaves-loader-manifest 3\n\nentrypoint ${name("app.Main")}\nexport a.b.\nrepository https://example.org/\n"
        val decision = decide(pluginJar(manifest = manifest), main(name("app.Main")))
        assertEquals(SmokeReason.REACHED, decision.reason, decision.detail)
    }

    @Test
    fun `a services file inside the nested jar does not exempt the loader`() {
        val services = mapOf("META-INF/services/java.lang.Runnable" to "${name("app.Main")}\n".toByteArray())
        val decision = decide(pluginJar(entrypoint = null, nestedExtra = services), main(name("app.Main")))
        assertEquals(SmokeReason.DYNAMIC_LOADING, decision.reason, decision.detail)
    }

    @Test
    fun `a nested entrypoint that loads by name is still a veto`() {
        val decision = decide(pluginJar(entrypoint = name("dyn.ServiceMain")), main(name("app.Main")), main(name("dyn.ServiceMain")))
        assertEquals(SmokeReason.DYNAMIC_LOADING, decision.reason, decision.detail)
    }

    private fun classBytes(internalName: String, superName: String = "java/lang/Object"): ByteArray {
        val bytes = ClassBytes()
        val self = bytes.classRef(internalName)
        return bytes.classFile(self, bytes.classRef(superName))
    }

    private fun jar(target: Path, entries: Map<String, ByteArray>): Path {
        JarOutputStream(Files.newOutputStream(target)).use { out ->
            for ((entry, bytes) in entries) {
                out.putNextEntry(JarEntry(entry))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return target
    }

    /**
     * A plugin that depends on the loader plugin: its outer jar holds only an empty bootstrap, its nested jar the
     * [entrypoint] its loader manifest names, which extends `b.Impl`. The loader of the other plugin loads it by name.
     */
    private fun dependantJar(entrypoint: String): Path {
        val internal = entrypoint.replace('.', '/')
        val nested = jar(
            directory.resolve("dependant-implementation.jar"),
            mapOf("$internal.class" to classBytes(internal, "b/Impl"), "b/Impl.class" to classBytes("b/Impl")),
        )
        return jar(
            directory.resolve("dependant.jar"),
            mapOf(
                "plugin.yml" to "name: Dependant\nmain: dep.Boot\n".toByteArray(),
                "dep/Boot.class" to classBytes("dep/Boot"),
                "META-INF/waves/loader-manifest.txt" to "waves-loader-manifest 1\nentrypoint $entrypoint\n".toByteArray(),
                NestedJars.IMPLEMENTATION_ENTRY to nested.readBytes(),
            ),
        )
    }

    private fun decideBoth(dependant: Path, vararg files: ChangedFile): SmokeDecision {
        val expanded = NestedJars.expand(listOf(pluginJar(), dependant), directory.resolve("work"))
        assertEquals(2, expanded.nestedIn.size, expanded.problems.toString())
        return SmokeReach.decide(
            SmokeRequest(
                universe = expanded.elements,
                patterns = emptyList(),
                detection = SmokeFixtures.known(*files),
                red = RedState.NONE,
                seedScan = { SeedScanner.scan(it, emptyList(), nestedJars = true) },
                nested = expanded.nestedIn,
                nestedProblems = expanded.problems,
            ),
        )
    }

    @Test
    fun `a dependant whose entry point has no package runs, though the loader plugin is exempt`() {
        val decision = decideBoth(dependantJar("Entry"), main("b.Impl"))
        assertEquals(SmokeReason.DYNAMIC_LOADING, decision.reason, decision.detail)
        assertContains(decision.detail, "dependant.jar: the entry point Entry of its loader manifest is no smoke root")
    }

    @Test
    fun `a dependant whose entry point is a root of its nested jar is reached as before`() {
        val decision = decideBoth(dependantJar("c.Entry"), main("b.Impl"))
        assertEquals(SmokeReason.REACHED, decision.reason, decision.detail)
    }

    @Test
    fun `a dependant change no entry point reaches stays unreached when every entry point is a root`() {
        val decision = decideBoth(dependantJar("c.Entry"), main(name("lib.Deep")))
        assertEquals(SmokeReason.UNREACHED, decision.reason, decision.detail)
    }

    @Test
    fun `a deleted nested class is outside the graph`() {
        val decision = decide(pluginJar(), main(name("app.Gone")))
        assertEquals(SmokeReason.OUTSIDE_GRAPH, decision.reason, decision.detail)
    }
}
