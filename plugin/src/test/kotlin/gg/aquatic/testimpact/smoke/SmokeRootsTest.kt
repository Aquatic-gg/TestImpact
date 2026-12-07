package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.seed.ResourceFacts
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.smoke.SmokeFixtures.name
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.outputStream
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmokeRootsTest {

    @TempDir
    lateinit var directory: Path

    private fun jar(name: String, entries: Map<String, ByteArray>): Path {
        val file = directory.resolve(name)
        JarOutputStream(file.outputStream()).use { out ->
            for ((entry, bytes) in entries) {
                out.putNextEntry(JarEntry(entry))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `main, bootstrapper and loader of a descriptor are entries in every spelling`() {
        val text = "﻿name: X\r\nmain: a.Main\r\nbootstrapper: 'a.Boot'\r\nloader: \"a.Load\" # comment\r\n" +
            "api-version: 1.21\r\ndepend:\r\n  main: b.Nested\r\nmain-class: c.Wrong\r\n"
        assertEquals(setOf("a.Main", "a.Boot", "a.Load"), SmokeRoots.entriesOf(text))
    }

    @Test
    fun `a value that is no class name is not an entry`() {
        assertEquals(emptySet(), SmokeRoots.entriesOf("main: not a class\nloader: ..bad\nbootstrapper:\n"))
    }

    @Test
    fun `descriptors of directories and jars are read`() {
        val dir = directory.resolve("dir").createDirectories()
        dir.resolve("plugin.yml").writeText("main: d.Main\n")
        dir.resolve("paper-plugin.yml").writeText("bootstrapper: d.Boot\nmain: d.Paper\n")
        val jar = jar("p.jar", mapOf("plugin.yml" to "main: j.Main\n".toByteArray(), "x/plugin.yml" to "main: j.Deep\n".toByteArray()))
        val roots = SmokeRoots.read(listOf(dir, jar, directory.resolve("missing.jar")))
        assertEquals(setOf("d.Main", "d.Boot", "d.Paper", "j.Main"), roots.entries)
        assertTrue(roots.problems.isEmpty())
    }

    @Test
    fun `every element but a jar whose descriptor names an entry point is harness`() {
        val plugin = jar("plugin.jar", mapOf("plugin.yml" to "main: p.Main\n".toByteArray()))
        val merged = directory.resolve("merged").createDirectories()
        merged.resolve("plugin.yml").writeText("main: m.Main\n")
        val harness = directory.resolve("harness").createDirectories()
        val library = jar("lib.jar", mapOf("l/L.class" to byteArrayOf(1)))
        val nameless = jar("nameless.jar", mapOf("plugin.yml" to "name: X\n".toByteArray()))
        val roots = SmokeRoots.read(listOf(plugin, merged, harness, library, nameless))
        assertEquals(listOf(merged, harness, library, nameless), roots.harness)
        assertEquals(setOf("p.Main", "m.Main"), roots.entries)
        assertEquals(listOf(harness, library), SmokeRoots.read(listOf(harness, library)).harness)
    }

    @Test
    fun `a nested jar follows the jar that holds it`() {
        val plugin = jar("plugin.jar", mapOf("plugin.yml" to "main: p.Main\n".toByteArray()))
        val pluginNested = jar("n1.jar", mapOf("a/A.class" to byteArrayOf(1)))
        val library = jar("lib.jar", mapOf("l/L.class" to byteArrayOf(1)))
        val libraryNested = jar("n2.jar", mapOf("b/B.class" to byteArrayOf(1)))
        val broken = directory.resolve("broken.jar")
        Files.write(broken, "not a zip".toByteArray())
        val brokenNested = jar("n3.jar", mapOf("c/C.class" to byteArrayOf(1)))
        val nestedIn = mapOf(pluginNested to plugin, libraryNested to library, brokenNested to broken)
        val roots = SmokeRoots.read(listOf(plugin, pluginNested, library, libraryNested, broken, brokenNested), nestedIn)
        assertEquals(listOf(library, libraryNested), roots.harness)
        assertEquals(1, roots.problems.size)
    }

    @Test
    fun `an element with a descriptor problem is not harness`() {
        val broken = directory.resolve("broken.jar")
        Files.write(broken, "not a zip".toByteArray())
        val binary = directory.resolve("bin").createDirectories()
        binary.resolve("plugin.yml").writeBytes(byteArrayOf(0x6d, 0x61, 0x69, 0x6e, 0x3a, 0x20, -1, -2))
        assertEquals(emptyList(), SmokeRoots.read(listOf(broken, binary)).harness)
    }

    @Test
    fun `a descriptor that is too large, not text or not a zip is a problem and no entry`() {
        val big = directory.resolve("big").createDirectories()
        big.resolve("plugin.yml").writeText("main: big.Main\n" + "#".repeat(SmokeRoots.MAX_DESCRIPTOR_BYTES))
        val binary = directory.resolve("bin").createDirectories()
        binary.resolve("plugin.yml").writeBytes(byteArrayOf(0x6d, 0x61, 0x69, 0x6e, 0x3a, 0x20, -1, -2))
        val broken = directory.resolve("broken.jar")
        Files.write(broken, "not a zip".toByteArray())
        val elements = listOf(big, binary, broken)
        val roots = SmokeRoots.read(elements)
        assertEquals(emptySet(), roots.entries)
        assertEquals(elements.size, roots.problems.size)
    }

    @Test
    fun `too many descriptors is a problem`() {
        val folders = (0..SmokeRoots.MAX_DESCRIPTORS).map { index ->
            directory.resolve("d$index").createDirectories().also { it.resolve("plugin.yml").writeText("main: m.M$index\n") }
        }
        val roots = SmokeRoots.read(folders)
        assertTrue(roots.problems.any { it.contains("${SmokeRoots.MAX_DESCRIPTORS}") })
    }

    private fun resolve(
        descriptors: DescriptorRoots = DescriptorRoots.NONE,
        patterns: List<String> = emptyList(),
        resources: List<ResourceFacts> = emptyList(),
    ): ResolvedRoots {
        val classes = SmokeFixtures.classNames
        return SmokeRoots.resolve(classes, classes, descriptors, patterns, resources)
    }

    @Test
    fun `nothing configured makes every class a root`() {
        val roots = resolve()
        assertTrue(roots.everything)
        assertEquals(SmokeFixtures.classNames.sorted(), roots.names)
    }

    @Test
    fun `descriptor entries, patterns and resource tokens add up`() {
        val resource = ResourceFacts("modules.yml", listOf(name("lib.Helper"), "not.A.Class"), descriptor = true)
        val plain = ResourceFacts("notes.txt", listOf(name("lib.Deep")), descriptor = false)
        val roots = resolve(
            DescriptorRoots(setOf(name("app.Main")), emptyList()),
            listOf("Island"),
            listOf(resource, plain),
        )
        assertFalse(roots.everything)
        assertEquals(listOf(name("app.Main"), name("dyn.Island"), name("lib.Helper")).sorted(), roots.names)
        assertTrue(roots.problems.isEmpty())
    }

    @Test
    fun `without a descriptor entry a pattern leaves every class a root`() {
        val roots = resolve(patterns = listOf("Island"))
        assertTrue(roots.everything)
        assertEquals(SmokeFixtures.classNames.sorted(), roots.names)
    }

    @Test
    fun `the classes of the harness elements are roots beside the descriptor entries`() {
        val classes = SmokeFixtures.classNames
        val roots = SmokeRoots.resolve(
            classes, classes, DescriptorRoots(setOf(name("app.Main")), emptyList()), emptyList(), emptyList(),
            listOf(name("app.Orphan"), "not.On.The.Classpath"),
        )
        assertFalse(roots.everything)
        assertEquals(listOf(name("app.Main"), name("app.Orphan")), roots.names)
        assertTrue(roots.problems.isEmpty())
    }

    @Test
    fun `an entry or a pattern that names nothing is a problem`() {
        val missing = resolve(DescriptorRoots(setOf(name("app.Gone")), emptyList()))
        assertTrue(missing.problems.any { name("app.Gone") in it })
        val pattern = resolve(patterns = listOf("Nothing*Here"))
        assertTrue(pattern.problems.any { "Nothing*Here" in it })
        val bad = resolve(patterns = listOf("a b"))
        assertTrue(bad.problems.any { it.startsWith("invalid roots") })
    }

    @Test
    fun `a descriptor problem is kept even when there is nothing else`() {
        val roots = resolve(DescriptorRoots(emptySet(), listOf("p.jar!plugin.yml cannot be read")))
        assertFalse(roots.everything)
        assertTrue(roots.problems.any { "p.jar" in it })
    }

    @Test
    fun `more patterns than the limit is a problem`() {
        val patterns = (0..SeedRules.MAX_ENTRIES).map { "P$it" }
        assertTrue(resolve(patterns = patterns).problems.any { it.startsWith("invalid roots") })
    }
}
