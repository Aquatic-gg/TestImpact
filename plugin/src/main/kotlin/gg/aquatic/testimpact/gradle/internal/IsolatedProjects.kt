package gg.aquatic.testimpact.gradle.internal

import org.gradle.api.Project
import org.gradle.api.configuration.BuildFeatures
import javax.inject.Inject

/**
 * Whether the build runs with isolated projects, read through the public [BuildFeatures] service. Under isolated
 * projects a project may not walk task dependencies, so the walks that need it are skipped and their callers keep
 * the full run.
 */
internal abstract class IsolatedProjects @Inject constructor(private val features: BuildFeatures) {
    private val active: Boolean get() = features.isolatedProjects.active.getOrElse(true)

    companion object {
        /** True under isolated projects, and when that cannot be told: the caller then keeps the full run. */
        fun active(project: Project): Boolean =
            try {
                project.objects.newInstance(IsolatedProjects::class.java).active
            } catch (e: Exception) {
                project.logger.info("testImpact: isolated projects could not be told, task dependencies are not walked", e)
                true
            }
    }
}
