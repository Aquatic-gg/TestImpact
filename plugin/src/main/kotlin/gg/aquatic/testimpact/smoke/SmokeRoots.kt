package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.seed.ResourceFacts
import gg.aquatic.testimpact.seed.SeedRules
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.TreeSet
import java.util.zip.ZipFile

/**
 * Finds the classes a server loads first: the entry points of the plugin descriptors on the smoke classpath, the
 * classes a resource of the classpath names, and the classes the `roots` patterns match. Descriptors and resources come
 * from the build, but a jar of a dependency is not trusted: every read is bounded and a failure is reported, never
 * thrown.
 */
internal object SmokeRoots {
    const val MAX_DESCRIPTOR_BYTES = 1024 * 1024
    const val MAX_DESCRIPTORS = 2000

    private val DESCRIPTORS = listOf("plugin.yml", "paper-plugin.yml", "bungee.yml")
    private val ENTRY = Regex("""^(?:main|bootstrapper|loader)\s*:\s*(?:'([^']*)'|"([^"]*)"|([^\s#'"]+))\s*(?:#.*)?$""")
    private val CLASS_NAME = Regex("""[\p{L}_$][\p{L}\p{N}_$]*(?:\.[\p{L}_$][\p{L}\p{N}_$]*)*""")

    /**
     * The entry points of every descriptor at the root of an element of [universe] (a directory or a jar), and the
     * directories without one. A jar without a descriptor is a library, never harness code: a project's own source sets
     * reach its runtime classpath as class directories, and an external jar never holds a changed class.
     */
    fun read(universe: List<Path>): DescriptorRoots {
        val entries = TreeSet<String>()
        val problems = ArrayList<String>()
        val bare = ArrayList<Path>()
        var found = 0
        for (element in universe) {
            var carries = false
            var unreadable = false
            for (name in DESCRIPTORS) {
                val bytes = try {
                    load(element, name)
                } catch (e: IOException) {
                    problems.add("$element cannot be read: ${e.javaClass.simpleName}")
                    unreadable = true
                    break
                } ?: continue
                carries = true
                if (++found > MAX_DESCRIPTORS) {
                    problems.add("more than $MAX_DESCRIPTORS descriptors on the smoke classpath")
                    return DescriptorRoots(entries, problems)
                }
                if (bytes.size > MAX_DESCRIPTOR_BYTES) {
                    problems.add("$element!$name is larger than $MAX_DESCRIPTOR_BYTES bytes")
                    continue
                }
                val text = decode(bytes)
                if (text == null) {
                    problems.add("$element!$name is not UTF-8 text")
                    continue
                }
                entries.addAll(entriesOf(text))
            }
            if (!carries && !unreadable && Files.isDirectory(element)) bare.add(element)
        }
        return DescriptorRoots(entries, problems, if (found == 0) emptyList() else bare)
    }

    /** The class names a descriptor text names under a top-level `main`, `bootstrapper` or `loader` key. */
    fun entriesOf(text: String): Set<String> {
        val result = TreeSet<String>()
        for (line in text.removePrefix("﻿").split('\n')) {
            val match = ENTRY.matchEntire(line.trimEnd('\r', ' ', '\t')) ?: continue
            val value = (match.groups[1] ?: match.groups[2] ?: match.groups[3])?.value?.trim().orEmpty()
            if (CLASS_NAME.matches(value)) result.add(value)
        }
        return result
    }

    /**
     * Resolves the roots against the classes of the classpath. [resources] are the resources of the classpath; a
     * descriptor-like file naming a class makes it a root. With no descriptor entry and no pattern every class is one.
     */
    fun resolve(
        classes: Collection<String>,
        topLevel: Collection<String>,
        descriptors: DescriptorRoots,
        patterns: Collection<String>,
        resources: List<ResourceFacts>,
    ): ResolvedRoots {
        val problems = ArrayList(descriptors.problems)
        val known = classes.toHashSet()
        val valid = try {
            SeedRules.of(emptyList(), patterns)
            true
        } catch (e: IllegalArgumentException) {
            problems.add("invalid roots: ${e.message}")
            false
        }
        if (descriptors.entries.isEmpty() && patterns.isEmpty() && problems.isEmpty()) {
            return ResolvedRoots(topLevel.sorted(), true, emptyList())
        }
        val names = TreeSet<String>()
        for (entry in descriptors.entries) {
            if (entry in known) names.add(entry) else problems.add("descriptor entry $entry is not a class of the smoke classpath")
        }
        if (valid) {
            for (pattern in patterns.distinct().sorted()) {
                val matched = SeedRules.of(emptyList(), listOf(pattern)).alwaysRun(topLevel)
                if (matched.isEmpty()) problems.add("root pattern $pattern matches no class")
                names.addAll(matched)
            }
        }
        for (resource in resources) {
            if (resource.descriptor) resource.tokens.filterTo(names) { it in known }
        }
        if (names.isEmpty()) problems.add("no smoke root is a class of the smoke classpath")
        return ResolvedRoots(names.toList(), false, problems)
    }

    private fun load(element: Path, name: String): ByteArray? {
        if (Files.isDirectory(element)) {
            val file = element.resolve(name)
            if (!Files.isRegularFile(file)) return null
            return readBounded(Files.newInputStream(file))
        }
        if (!Files.isRegularFile(element)) return null
        ZipFile(element.toFile()).use { zip ->
            val entry = zip.getEntry(name) ?: return null
            return readBounded(zip.getInputStream(entry))
        }
    }

    private fun readBounded(input: InputStream): ByteArray = input.use { it.readNBytes(MAX_DESCRIPTOR_BYTES + 1) }

    private fun decode(bytes: ByteArray): String? = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
