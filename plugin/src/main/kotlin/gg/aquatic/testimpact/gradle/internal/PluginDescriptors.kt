package gg.aquatic.testimpact.gradle.internal

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.FileSystemNotFoundException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.zip.ZipFile

/**
 * The plugin descriptors (`META-INF/gradle-plugins/<id>.properties`) of the logic builds, to tell which implementation
 * class answers to which plugin id. The files are untrusted: only a bounded number is read, each below a size limit, and
 * what cannot be read contributes nothing, so an id with no descriptor stays unresolved.
 */
internal object PluginDescriptors {
    internal const val MAX_DESCRIPTORS = 2000
    internal const val MAX_FILE_BYTES = 512 * 1024
    private const val MAX_SCANNED = 100_000
    private const val MAX_DEPTH = 16
    private const val MAX_PROJECT_DEPTH = 3
    private const val MAX_PROJECT_DIRECTORIES = 500
    private const val DESCRIPTOR_DIRECTORY = "gradle-plugins"
    private const val GENERATED_DIRECTORY = "pluginDescriptors"
    private const val JAR_PREFIX = "META-INF/gradle-plugins/"
    private const val SUFFIX = ".properties"
    private const val IMPLEMENTATION_CLASS = "implementation-class"
    private val ID = Regex("""[A-Za-z0-9_.\-]{1,200}""")

    /** The code source locations of the applied-plugin [entries] (`class<TAB>location`) that are files or directories. */
    fun locations(entries: Collection<String>): List<Path> = entries
        .mapNotNull { it.substringAfter('\t', "").takeIf(String::isNotEmpty) }
        .distinct()
        .mapNotNull { location ->
            try {
                Path.of(URI(location))
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: FileSystemNotFoundException) {
                null
            } catch (_: URISyntaxException) {
                null
            }
        }

    /**
     * @param locations jars and directories to read the descriptors of; the caller passes those of the repository, a
     * jar of the Gradle distribution or a repository names no plugin of the build logic.
     * @param logicRoots the logic build directories; their `build` directory and the default-named `build` directories of nested logic projects
     * (at most 3 directories below the root, in at most 500 directories) are read first, they hold the descriptors
     * of the plugins of the repository, so a crowded location cannot use up the cap before them.
     * @return implementation class to the ids that name it.
     */
    fun read(locations: List<Path>, logicRoots: List<Path>): Map<String, Set<String>> {
        val found = LinkedHashMap<String, MutableSet<String>>()
        var count = 0
        val add = { id: String, bytes: ByteArray ->
            if (count < MAX_DESCRIPTORS && ID.matches(id)) {
                implementationClass(bytes)?.let {
                    found.getOrPut(it) { LinkedHashSet() } += id
                    count++
                }
            }
        }
        for (root in logicRoots) for (directory in buildDirectories(root)) scan(directory, add)
        for (location in locations) scan(location, add)
        return found
    }

    /**
     * The `build` directory of a logic build and of its nested projects (`build-logic/convention/build`): the jar a
     * nested plugin is loaded from can lie outside the repository (an instrumented copy in the Gradle user home).
     */
    private fun buildDirectories(root: Path): List<Path> {
        val found = ArrayList<Path>()
        val pending = ArrayDeque<Pair<Path, Int>>()
        pending.add(root to 0)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < MAX_PROJECT_DIRECTORIES) {
            val (directory, depth) = pending.removeFirst()
            found.add(directory.resolve("build"))
            if (depth >= MAX_PROJECT_DEPTH) continue
            val children = try {
                Files.newDirectoryStream(directory).use { stream -> stream.filter(Files::isDirectory).sortedBy { it.fileName.toString() } }
            } catch (_: IOException) {
                emptyList()
            }
            for (child in children) {
                val name = child.fileName.toString()
                if (name == "build" || name == "src" || name.startsWith(".")) continue
                pending.add(child to depth + 1)
            }
        }
        return found
    }

    private fun scan(location: Path, add: (String, ByteArray) -> Unit) {
        try {
            when {
                Files.isDirectory(location) -> scanDirectory(location, add)
                Files.isRegularFile(location) -> scanArchive(location, add)
            }
        } catch (_: IOException) {
            // A location that cannot be read has no descriptors; an id it would have named stays unresolved.
        } catch (_: SecurityException) {
            // Same: nothing of this location counts.
        }
    }

    private fun scanDirectory(directory: Path, add: (String, ByteArray) -> Unit) {
        val files = Files.walk(directory, MAX_DEPTH).use { stream ->
            stream.limit(MAX_SCANNED.toLong())
                .filter { file ->
                    val name = file.fileName?.toString().orEmpty()
                    name.endsWith(SUFFIX) && file.parent?.fileName?.toString().let { it == DESCRIPTOR_DIRECTORY || it == GENERATED_DIRECTORY }
                }
                .limit(MAX_DESCRIPTORS.toLong())
                .toList()
        }
        for (file in files) {
            val bytes = try {
                if (Files.isRegularFile(file) && Files.size(file) <= MAX_FILE_BYTES) Files.readAllBytes(file) else null
            } catch (_: IOException) {
                null
            } ?: continue
            add(file.fileName.toString().removeSuffix(SUFFIX), bytes)
        }
    }

    private fun scanArchive(archive: Path, add: (String, ByteArray) -> Unit) {
        ZipFile(archive.toFile()).use { zip ->
            var scanned = 0
            val entries = zip.entries()
            while (entries.hasMoreElements() && scanned++ < MAX_SCANNED) {
                val entry = entries.nextElement()
                val name = entry.name
                if (entry.isDirectory || !name.startsWith(JAR_PREFIX) || !name.endsWith(SUFFIX)) continue
                val id = name.removePrefix(JAR_PREFIX).removeSuffix(SUFFIX)
                if ('/' in id) continue
                val bytes = try {
                    zip.getInputStream(entry).use(::bounded)
                } catch (_: IOException) {
                    null
                } ?: continue
                add(id, bytes)
            }
        }
    }

    private fun bounded(input: InputStream): ByteArray? {
        val bytes = input.readNBytes(MAX_FILE_BYTES + 1)
        return bytes.takeIf { it.size <= MAX_FILE_BYTES }
    }

    private fun implementationClass(bytes: ByteArray): String? = try {
        val properties = Properties()
        properties.load(ByteArrayInputStream(bytes))
        properties.getProperty(IMPLEMENTATION_CLASS)?.trim()?.takeIf { it.isNotEmpty() }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IOException) {
        null
    }
}
