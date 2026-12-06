package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.fallback.CachedRunRecorder
import gg.aquatic.testimpact.gradle.internal.AppliedPlugins
import gg.aquatic.testimpact.gradle.internal.BaselineRunnerService
import gg.aquatic.testimpact.gradle.internal.BaselineTasks
import gg.aquatic.testimpact.gradle.internal.ServiceNames
import gg.aquatic.testimpact.gradle.internal.TestTaskWiring
import gg.aquatic.testimpact.report.gradle.ReportTasks
import gg.aquatic.testimpact.smoke.gradle.SmokeReachTasks
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.configuration.BuildFeatures
import org.gradle.build.event.BuildEventsListenerRegistry
import javax.inject.Inject

/**
 * Entry point of the plugin. It registers the `testImpact` extension, the shared services and the `testImpactReport`
 * task, then connects every Test task to its selection once the project is evaluated.
 */
public class TestImpactPlugin @Inject constructor(
    private val buildEvents: BuildEventsListenerRegistry,
    private val features: BuildFeatures,
) : Plugin<Project> {
    override fun apply(target: Project) {
        AppliedPlugins.record(target, features)
        val extension = target.extensions.create("testImpact", TestImpactExtension::class.java)
        extension.mode.convention("auto")
        extension.incremental.convention(false)
        extension.resultCache.convention(false)
        extension.resultCacheTrust.convention(emptySet())
        extension.order.convention(false)
        extension.autoForks.convention(false)
        extension.wideChangePercent.convention(60)
        extension.wideChangeMinClasses.convention(12)
        extension.broadRules.convention(emptySet())
        extension.quickFailFast.convention(true)
        val sharedServices = target.gradle.sharedServices
        val classGraph = sharedServices.registerIfAbsent(ServiceNames.classGraph, ClassGraphService::class.java) { spec ->
            spec.parameters.cacheDirectory.set(target.layout.settingsDirectory.dir("build/testimpact/class-cache"))
            spec.parameters.sharedDirectory.fileValue(
                target.gradle.gradleUserHomeDir.resolve("caches").resolve("testimpact").resolve("analysis"),
            )
            spec.parameters.settingsDirectory.set(target.layout.settingsDirectory)
        }
        // The layout is read from every project, which isolated projects forbid; where that cannot be told, it is unknown.
        val isolated = features.isolatedProjects.active.getOrElse(true)
        val selectionInputs = sharedServices.registerIfAbsent(ServiceNames.selectionInputs, SelectionInputsService::class.java) { spec ->
            spec.parameters.layout.set(
                target.providers.provider<Map<String, String>> {
                    if (isolated) null else target.gradle.rootProject.allprojects.associate { it.path to it.projectDir.absolutePath }
                },
            )
        }
        val cachedRun = sharedServices.registerIfAbsent(ServiceNames.cachedRun, CachedRunRecorder::class.java) {}
        buildEvents.onTaskCompletion(cachedRun)
        target.afterEvaluate { TestTaskWiring.wire(target, extension, classGraph, selectionInputs, cachedRun, features) }
        ReportTasks.register(target, extension, classGraph, selectionInputs, features)
        val baselineRunner = sharedServices.registerIfAbsent(ServiceNames.baselineRunner, BaselineRunnerService::class.java) {
            it.maxParallelUsages.set(1)
        }
        BaselineTasks.register(target, extension, baselineRunner)
        SmokeReachTasks.register(target, extension, classGraph, selectionInputs)
    }
}
