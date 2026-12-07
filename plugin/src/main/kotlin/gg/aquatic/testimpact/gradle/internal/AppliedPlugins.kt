package gg.aquatic.testimpact.gradle.internal

import org.gradle.api.Project
import org.gradle.api.ProjectState
import org.gradle.api.configuration.BuildFeatures
import org.gradle.api.invocation.Gradle
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.provider.Provider
import java.util.concurrent.ConcurrentHashMap

/**
 * Which plugins every project of the build applied, taken from the Gradle model while the projects are configured. The
 * registry holds only JDK and Gradle API types, so it stays readable when per-project class loaders load this plugin
 * more than once.
 *
 * An entry is the implementation class of the plugin, a tab and the location of its code source (empty when it has none).
 */
internal object AppliedPlugins {
    private const val APPLIED = "gg.aquatic.testimpact.appliedPlugins"
    private const val BUILD_DIRECTORIES = "gg.aquatic.testimpact.appliedPlugins.buildDirectories"
    private const val STATES = "gg.aquatic.testimpact.appliedPlugins.states"
    private const val FAILED = "gg.aquatic.testimpact.appliedPlugins.failed"
    private const val DECORATED = "_Decorated"
    private val ISOLATED_PROPERTIES = listOf("org.gradle.isolated-projects", "org.gradle.unsafe.isolated-projects")

    /**
     * Starts recording the plugins of the build of [project], those already applied included, for every project of the
     * build: a project that does not apply this plugin still owns a build directory, and the owner of a path must not be
     * guessed. Under isolated projects a project may not reach the shared registry, so nothing is recorded and the
     * snapshot is null. Under configure-on-demand a project that Gradle never configures keeps its plugins empty and the
     * default build directory, so its state is kept and the snapshot is null while one is not configured; recording never
     * configures a project itself.
     */
    fun record(project: Project, features: BuildFeatures?) {
        try {
            val gradle = project.gradle
            if (isolated(gradle, features)) return
            val applied = registry<ConcurrentHashMap<String, MutableSet<String>>>(gradle, APPLIED)
            val directories = registry<ConcurrentHashMap<String, Provider<String>>>(gradle, BUILD_DIRECTORIES)
            val states = registry<ConcurrentHashMap<String, ProjectState>>(gradle, STATES)
            for (member in (gradle.rootProject.allprojects + project).distinct()) {
                val entries = ConcurrentHashMap.newKeySet<String>()
                if (applied.putIfAbsent(member.path, entries) != null) continue
                directories[member.path] = member.layout.buildDirectory.map { it.asFile.absolutePath }
                states[member.path] = member.state
                member.plugins.all { plugin ->
                    entries += plugin.javaClass.name.removeSuffix(DECORATED) + "\t" + (plugin.javaClass.protectionDomain?.codeSource?.location?.toString() ?: "")
                }
            }
        } catch (failure: RuntimeException) {
            project.logger.info("TestImpact could not record the plugins applied to ${project.path}", failure)
            fail(project.gradle)
        }
    }

    /**
     * @param features the build features service, null when it is not at hand: the isolated projects properties then decide.
     * @return project path to its build directory and the entries it applied, null when the model cannot be trusted
     * (isolated projects, a failed recording, a project not configured under configure-on-demand, a failure reading it):
     * every change then stays a full run.
     */
    fun snapshot(gradle: Gradle, features: BuildFeatures?): Map<String, Pair<String, List<String>>>? {
        return try {
            if (isolated(gradle, features) || gradle.extras().has(FAILED)) return null
            val applied = registry<ConcurrentHashMap<String, MutableSet<String>>>(gradle, APPLIED)
            val directories = registry<ConcurrentHashMap<String, Provider<String>>>(gradle, BUILD_DIRECTORIES)
            val states = registry<ConcurrentHashMap<String, ProjectState>>(gradle, STATES)
            if (states.values.any { !it.executed }) return null
            val result = LinkedHashMap<String, Pair<String, List<String>>>()
            for ((path, entries) in applied) {
                val directory = directories[path]?.orNull ?: return null
                result[path] = directory to entries.sorted()
            }
            result
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun isolated(gradle: Gradle, features: BuildFeatures?): Boolean {
        if (features != null) {
            return try {
                features.isolatedProjects.active.getOrElse(false)
            } catch (_: RuntimeException) {
                true
            }
        }
        val start = gradle.startParameter
        return ISOLATED_PROPERTIES.any { key ->
            val value = start.projectProperties[key] ?: start.systemPropertiesArgs[key] ?: System.getProperty(key)
            value != null && !value.equals("false", ignoreCase = true)
        }
    }

    private fun fail(gradle: Gradle) {
        try {
            gradle.extras().set(FAILED, true)
        } catch (_: RuntimeException) {
            // The registry itself is unusable then, and the snapshot fails reading it and gives null.
        }
    }

    private fun Gradle.extras() = (this as ExtensionAware).extensions.extraProperties

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> registry(gradle: Gradle, key: String): T = synchronized(gradle) {
        val properties = gradle.extras()
        if (!properties.has(key)) properties.set(key, ConcurrentHashMap<Any, Any>())
        properties.get(key) as T
    }
}
