package gg.aquatic.testimpact.smoke.gradle

import gg.aquatic.testimpact.escalation.EscalationWiring
import gg.aquatic.testimpact.gradle.ClassGraphService
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.TestImpactExtension
import gg.aquatic.testimpact.gradle.internal.SelectionRun
import gg.aquatic.testimpact.gradle.internal.TestTaskWiring
import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test
import java.util.concurrent.Callable

/** Registers `testImpactSmokeReach` in a project, fed with the `testImpact.smoke` block and the settings of the selection. */
internal object SmokeReachTasks {

    const val TASK_NAME = "testImpactSmokeReach"

    fun register(
        project: Project,
        extension: TestImpactExtension,
        classGraph: Provider<ClassGraphService>,
        selectionInputs: Provider<SelectionInputsService>,
    ) {
        val sets = { project.extensions.findByType(SourceSetContainer::class.java) }
        val task = project.tasks.register(TASK_NAME, SmokeReachTask::class.java) { task ->
            task.group = "verification"
            task.description = "Reports whether the changes can reach a class the smoke run loads."
            task.reportFile.convention(project.layout.buildDirectory.file("reports/testimpact/smoke-reach.json"))
            task.settingsDir.set(project.layout.settingsDirectory)
            task.projectDirectory.set(project.layout.projectDirectory)
            task.gradleUserHome.set(project.gradle.gradleUserHomeDir)
            task.classGraph.set(classGraph)
            task.usesService(classGraph)
            task.selectionInputs.set(selectionInputs)
            task.usesService(selectionInputs)
            task.baseRef.convention(TestTaskWiring.baseRef(project, extension))
            task.classpath.from(extension.smoke.classpath)
            task.roots.set(extension.smoke.roots)
            task.dynamicPackages.set(extension.dynamicPackages)
            task.sourceSets.set(
                project.providers.provider { sets()?.map { it.output.classesDirs.files to SelectionRun.sources(it) }.orEmpty() },
            )
            task.sourceRoots.from(Callable { sets()?.flatMap(SelectionRun::sources).orEmpty() })
            task.resourceRoots.from(Callable { sets()?.flatMap(SelectionRun::resources).orEmpty() })
        }
        project.afterEvaluate {
            task.configure { smoke ->
                for (name in project.tasks.withType(Test::class.java).names.toList()) {
                    if (EscalationWiring.isQuick(project.tasks.getByName(name))) continue
                    smoke.states.put("${project.path}:$name", EscalationWiring.stateFile(project, name))
                }
            }
        }
    }
}
