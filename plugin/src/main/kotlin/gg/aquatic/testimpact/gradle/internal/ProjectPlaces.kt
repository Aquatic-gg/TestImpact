package gg.aquatic.testimpact.gradle.internal

import org.gradle.api.Project
import java.io.File

/**
 * Where every project of the build lies and which build script it has, captured at configuration time, so nothing at
 * execution time has to ask a project for another one. A configuration cache value: it holds paths and files only.
 */
internal class ProjectPlaces(private val directories: Map<String, File>, val buildFiles: List<File>) {

    /** The directory of the project at [path], null when this build has no such project. */
    fun directory(path: String): File? = directories[path]

    /**
     * The directories of the projects above the one at [path], the root excluded: a child inherits from its parents
     * without naming them, wherever its directory lies.
     */
    fun above(path: String): List<File> =
        generateSequence(parent(path)) { parent(it) }.filter { it != ROOT }.mapNotNull(directories::get).toList()

    private fun parent(path: String): String? = if (path == ROOT) null else path.substringBeforeLast(':').ifEmpty { ROOT }

    companion object {
        private const val ROOT = ":"

        /**
         * Null under isolated projects, which forbid looking at the other projects, and when they cannot be listed:
         * the caller then keeps the full run.
         */
        fun of(project: Project): ProjectPlaces? {
            if (IsolatedProjects.active(project)) return null
            return try {
                val all = project.rootProject.allprojects
                ProjectPlaces(all.associate { it.path to it.projectDir }, all.map { it.buildFile })
            } catch (e: Exception) {
                project.logger.info("testImpact: the projects of the build could not be listed, build scripts run in full", e)
                null
            }
        }
    }
}
