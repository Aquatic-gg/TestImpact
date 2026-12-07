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
 * Finds the classes a smoke run loads first: the entry points of the plugin descriptors on the smoke classpath, the
 * classes a resource of the classpath names, the classes the `roots` patterns match, and every class of an element that
 * is no plugin jar (the harness and what it calls). Descriptors and resources come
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
     * harness elements: every element but a jar whose descriptor names an entry point. A server starts a plugin from
     * a jar, so only such a jar is loaded at known classes. A class directory is loaded through a class path, at any
     * class, whatever descriptor it holds, and so is a jar without an entry point: a project library reaches the
     * classpath as a jar, and a jar of a dependency holds no changed class, so counting it costs nothing. An element
     * with a problem is left out, the problem alone forces a run. A jar of [nestedIn] is part of the jar that holds it:
     * it is harness exactly when that jar is, and left out when that jar is broken.
     */
    fun read(universe: List<Path>, nestedIn: Map<Path, Path> = emptyMap()): DescriptorRoots {
        val entries = TreeSet<String>()
        val problems = ArrayList<String>()
        val harness = ArrayList<Path>()
        val harnessOuter = HashMap<Path, Boolean>()
        var found = 0
        for (element in universe) {
            var broken = false
            var plugin = false
            for (name in DESCRIPTORS) {
                val bytes = try {
                    load(element, name)
                } catch (e: IOException) {
                    problems.add("$element cannot be read: ${e.javaClass.simpleName}")
                    broken = true
                    break
                } ?: continue
                if (++found > MAX_DESCRIPTORS) {
                    problems.add("more than $MAX_DESCRIPTORS descriptors on the smoke classpath")
                    return DescriptorRoots(entries, problems)
                }
                if (bytes.size > MAX_DESCRIPTOR_BYTES) {
                    problems.add("$element!$name is larger than $MAX_DESCRIPTOR_BYTES bytes")
                    broken = true
                    continue
                }
                val text = decode(bytes)
                if (text == null) {
                    problems.add("$element!$name is not UTF-8 text")
                    broken = true
                    continue
                }
                val named = entriesOf(text)
                if (named.isNotEmpty()) plugin = true
                entries.addAll(named)
            }
            val outer = nestedIn[element]
            val isHarness = if (outer != null) harnessOuter[outer] == true else !broken && (!plugin || Files.isDirectory(element))
            harnessOuter[element] = isHarness
            if (isHarness) harness.add(element)
        }
        return DescriptorRoots(entries, problems, harness)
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
     * descriptor-like file naming a class makes it a root. [harness] are the classes of the harness elements:
     * something other than a server at a known class loads them, so each one is a root. With no descriptor entry
     * at all nothing tells a plugin from the harness and every class is a root, whatever the patterns match.
     */
    fun resolve(
        classes: Collection<String>,
        topLevel: Collection<String>,
        descriptors: DescriptorRoots,
        patterns: Collection<String>,
        resources: List<ResourceFacts>,
        harness: Collection<String> = emptyList(),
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
        val names = TreeSet<String>()
        if (valid) {
            for (pattern in patterns.distinct().sorted()) {
                val matched = SeedRules.of(emptyList(), listOf(pattern)).alwaysRun(topLevel)
                if (matched.isEmpty()) problems.add("root pattern $pattern matches no class")
                names.addAll(matched)
            }
        }
        if (descriptors.entries.isEmpty() && problems.isEmpty()) {
            return ResolvedRoots(topLevel.sorted(), true, emptyList())
        }
        for (entry in descriptors.entries) {
            if (entry in known) names.add(entry) else problems.add("descriptor entry $entry is not a class of the smoke classpath")
        }
        for (resource in resources) {
            if (resource.descriptor) resource.tokens.filterTo(names) { it in known }
        }
        val top = topLevel.toHashSet()
        harness.filterTo(names) { it in top }
        if (names.isEmpty()) problems.add("no smoke root is a class of the smoke classpath")
        return ResolvedRoots(names.toList(), false, problems)
    }

    /** The entry [name] of a directory or jar, at most [MAX_DESCRIPTOR_BYTES] + 1 bytes of it; null when it has none. */
    fun load(element: Path, name: String): ByteArray? {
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

    fun decode(bytes: ByteArray): String? = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
