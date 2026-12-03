package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.gradle.TestImpactBaselineTask
import org.gradle.api.Project
import org.gradle.api.provider.Provider

/** Registers `testImpactBaseline`; nothing runs, and no process starts, before the task executes. */
internal object BaselineTasks {
    const val TASK_NAME = "testImpactBaseline"

    private const val BASE_REF_PROPERTY = "testImpact.baseRef"

    fun register(project: Project, runner: Provider<BaselineRunnerService>) {
        project.tasks.register(TASK_NAME, TestImpactBaselineTask::class.java) { task ->
            task.group = "verification"
            task.description = "Publishes the baseline of the base ref's tip from a scratch worktree, for new worktrees to start from."
            task.settingsDir.set(project.layout.settingsDirectory)
            task.gradleHome.fileProvider(project.provider { project.gradle.gradleHomeDir })
            task.gradleUserHome.set(project.gradle.gradleUserHomeDir)
            task.initScripts.set(project.gradle.startParameter.initScripts.map { it.absolutePath })
            task.offline.set(project.gradle.startParameter.isOffline)
            task.outerBaseRef.set(project.providers.gradleProperty(BASE_REF_PROPERTY))
            task.tasks.convention(listOf("test"))
            task.runnerService.set(runner)
            task.usesService(runner)
        }
    }
}
