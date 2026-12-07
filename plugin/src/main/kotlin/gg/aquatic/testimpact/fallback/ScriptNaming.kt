package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.seed.internal.PathForm
import gg.aquatic.testimpact.seed.internal.ResourceNaming

/**
 * Whether a build script names a data file of a source tree: a code generator input (`source = files("src/test/schema")`)
 * or a directory a task copies (`processResources { from("src/main/templates") }`) reaches the tests through no string
 * of their classes, only through the script. Every string literal of the script is read by the rule a class string
 * names a resource by ([ResourceNaming]), against the repo-relative path and the path relative to the script's
 * directory. A string that is a single directory at or above the source set (`"test"`, `"main"`, `":core"`, `"src"`)
 * names a task, a set or a project far more often than a folder, and is not counted. Deliberately wide otherwise: a
 * match only costs the full run of the file's kind. Pure.
 */
internal object ScriptNaming {
    // Possessive: a greedy repeated group recurses once per character in java.util.regex and overflows the stack on a
    // long literal. The two branches never start with the same character, so nothing is lost by not backtracking.
    private val LITERAL = Regex(""""((?:[^"\\\r\n]|\\.)*+)"|'((?:[^'\\\r\n]|\\.)*+)'""")
    private val SCRIPTS = listOf("build.gradle.kts", "build.gradle")
    private const val SRC = "src"
    private const val API = "api"

    /**
     * @param path repo-relative path of the data file, `/` separators.
     * @param scriptDir repo-relative directory of the script, `""` for the top level.
     * @param text the script.
     */
    fun names(path: String, scriptDir: String, text: String): Boolean = names(path, listOf(scriptDir), text)

    /** The same for a text that may run for a project in any of [scriptDirs], such as a convention plugin. */
    fun names(path: String, scriptDirs: List<String>, text: String): Boolean {
        val relative = scriptDirs.filter(String::isNotEmpty).map { path.removePrefix("$it/") }
        val probes = (listOf(path) + relative).distinct().map { it to aboveSet(it) }
        val namings = probes.map { (probe, above) -> ResourceNaming(probe) to above }
        return LITERAL.findAll(text).any { match ->
            val literal = match.groupValues[1].ifEmpty { match.groupValues[2] }
            literal.isNotBlank() && PathForm.readings(literal).let { readings ->
                namings.any { (naming, above) -> naming.namedBy(readings.filterNot { it.isSingleDirectoryIn(above) }) }
            }
        }
    }

    /** The scripts in each directory that holds [path], the top level included, nearest first. */
    fun scriptsAbove(path: String): List<String> {
        val directories = path.split('/').dropLast(1)
        return (directories.size downTo 0).flatMap { depth ->
            val directory = directories.take(depth).joinToString("/")
            SCRIPTS.map { if (directory.isEmpty()) it else "$directory/$it" }
        }
    }

    /**
     * The lower-case segments of [path] up to and including the set after its last `src/<set>/`; for an ABI dump (no
     * `src` folder) the module folders above its last `api` folder, so `project(":core")` does not name `core/api/core.api`.
     */
    private fun aboveSet(path: String): Set<String> {
        val segments = path.lowercase().split('/')
        val src = segments.indices.lastOrNull { segments[it] == SRC && segments.size - it >= 3 }
        if (src != null) return segments.subList(0, src + 2).toSet()
        val api = segments.dropLast(1).lastIndexOf(API)
        return if (api > 0) segments.subList(0, api).toSet() else emptySet()
    }

    private fun PathForm.isSingleDirectoryIn(above: Set<String>): Boolean =
        !open && !remote && segments.size == 1 && segments[0] in above
}
