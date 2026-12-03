package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.cache.ContentKey
import java.nio.file.Path
import java.util.HexFormat
import java.util.TreeMap

/**
 * Everything about one Test task, besides the classes, that decides whether a green run still counts. Each field
 * moves the key; a field that is not here cannot invalidate an entry.
 *
 * - [pluginVersion], [taskPath]: a new plugin or another task (`test` against `integrationTest`) never shares an entry.
 * - [toolchain], [osName], [osArch]: the JVM and platform the tests ran on.
 * - [filterFingerprint], [jvmArgs], [environment], [workingDir]: how the task runs the tests; [environment] holds
 *   only the entries the build script added (see [addedEnvironment]), [workingDir] is relative to the project
 *   when it lies inside it (see [relativeWorkingDir]).
 * - [libraries]: the digests of the runtime classpath libraries, in classpath order.
 * - [resources]: one digest of every non-class file on the scanned roots, see [ResourceDigest].
 * - [gradleVersion]: the build tool that ran the tests.
 * - [globals]: one digest of the closure keys of the classes that act on every test (registered extensions and
 *   listeners, Kotest project configuration), so a change in one of them moves every key.
 */
internal class KeyInputs(
    val pluginVersion: String,
    val taskPath: String,
    val toolchain: String,
    val osName: String,
    val osArch: String,
    val filterFingerprint: String,
    val jvmArgs: List<String>,
    val environment: Map<String, String>,
    val workingDir: String,
    val libraries: List<String>,
    val resources: String,
    val gradleVersion: String,
    val globals: String,
) {
    private val taskDigest: ByteArray by lazy {
        val writer = DigestWriter().int(FORMAT_VERSION)
            .text(pluginVersion).text(taskPath).text(toolchain).text(osName).text(osArch)
            .text(filterFingerprint).texts(jvmArgs).text(workingDir)
            .texts(libraries).text(resources).text(gradleVersion).text(globals)
        val sorted = TreeMap(environment)
        writer.int(sorted.size)
        for ((name, value) in sorted) writer.text(name).text(value)
        writer.finish()
    }

    /** The store key of a test class whose closure key is [closure]: 64 lowercase hex characters. */
    fun keyFor(closure: ContentKey): String =
        HexFormat.of().formatHex(DigestWriter().bytes(taskDigest).bytes(closure.toBytes()).finish())

    companion object {
        const val FORMAT_VERSION = 1

        /**
         * The entries of [task] that the build script put there: those missing from [inherited] or with another
         * value. An entry the task only inherits from the build process is left out, so the key does not move with
         * the shell it was started from.
         */
        fun addedEnvironment(task: Map<String, String>, inherited: Map<String, String>): Map<String, String> =
            task.filter { (name, value) -> inherited[name] != value }

        /** [workingDir] relative to [projectDir] with `/` separators, or its absolute form when it lies outside. */
        fun relativeWorkingDir(projectDir: Path, workingDir: Path): String {
            val project = projectDir.toAbsolutePath().normalize()
            val dir = workingDir.toAbsolutePath().normalize()
            if (!dir.startsWith(project)) return dir.toString()
            return project.relativize(dir).joinToString("/")
        }
    }
}
