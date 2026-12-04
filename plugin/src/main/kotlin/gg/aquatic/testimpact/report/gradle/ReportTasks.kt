package gg.aquatic.testimpact.report.gradle

import gg.aquatic.testimpact.escalation.EscalationWiring
import gg.aquatic.testimpact.gradle.ClassGraphService
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.TestImpactExtension
import gg.aquatic.testimpact.gradle.internal.FilterFingerprint
import gg.aquatic.testimpact.gradle.internal.SelectionRun
import gg.aquatic.testimpact.gradle.internal.TestImpactMode
import gg.aquatic.testimpact.gradle.internal.TestTaskWiring
import org.gradle.api.Project
import org.gradle.api.configuration.BuildFeatures
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test

/**
 * Registers `testImpactReport` in a project and feeds it the [SelectionRun] of each of the project's Test tasks, with
 * the settings and the mode the selection tasks get.
 */
internal object ReportTasks {

    const val TASK_NAME = "testImpactReport"

    fun register(
        project: Project,
        extension: TestImpactExtension,
        classGraph: Provider<ClassGraphService>,
        selectionInputs: Provider<SelectionInputsService>,
        features: BuildFeatures? = null,
    ) {
        val report = project.tasks.register(TASK_NAME, TestImpactReportTask::class.java) { task ->
            task.group = "verification"
            task.description = "Reports which test classes the current changes select, and why."
            task.reportDir.convention(project.layout.buildDirectory.dir("reports/testimpact"))
            task.settingsDir.set(project.layout.settingsDirectory)
            task.gradleUserHome.set(project.gradle.gradleUserHomeDir)
            task.classGraph.set(classGraph)
            task.usesService(classGraph)
            task.selectionInputs.set(selectionInputs)
            task.usesService(selectionInputs)
            task.baseRef.convention(TestTaskWiring.baseRef(project, extension))
            task.dynamicPackages.set(extension.dynamicPackages)
            task.alwaysRun.set(extension.alwaysRun)
            task.wideChangePercent.set(extension.wideChangePercent)
            task.wideChangeMinClasses.set(extension.wideChangeMinClasses)
            task.broadRules.set(extension.broadRules)
        }
        project.afterEvaluate {
            report.configure { task ->
                val mode = TestTaskWiring.mode(project, extension)
                val incremental = TestTaskWiring.incremental(project, extension) && mode == TestImpactMode.AUTO
                val resultCache = TestTaskWiring.resultCache(project, extension) && mode == TestImpactMode.AUTO
                if (resultCache) task.resultCache.set(true)
                val trust = if (resultCache) TestTaskWiring.resultCacheTrust(project, extension) else emptyList()
                task.mode.set(mode.name)
                task.userTests.set(TestTaskWiring.userTests(project))
                task.ordering.set(TestTaskWiring.order(project, extension))
                task.autoForks.set(TestTaskWiring.autoForks(project, extension))
                if (incremental) task.incremental.set(true)
                for (test in project.tasks.withType(Test::class.java).toList()) {
                    if (EscalationWiring.isQuick(test)) continue
                    val run = SelectionRun.of(project, test, features)
                    task.runs.add(run)
                    task.ownForks.put(run.taskPath, test.maxParallelForks)
                    if (incremental || resultCache) {
                        task.filterFingerprints.put(run.taskPath, project.providers.provider { FilterFingerprint.of(test) })
                    }
                    if (resultCache) task.resultCacheRequests.put(run.taskPath, TestTaskWiring.resultCacheRequest(project, test, trust))
                    task.states.put(run.taskPath, EscalationWiring.stateFile(project, test.name))
                    task.durationFiles.put(run.taskPath, TestTaskWiring.durationsFile(project, test.name))
                    task.runtimeFiles.from(test.testClassesDirs, test.classpath)
                }
            }
        }
    }
}
