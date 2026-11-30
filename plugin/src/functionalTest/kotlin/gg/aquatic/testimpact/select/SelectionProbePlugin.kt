package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.gradle.TestImpactSelectTask
import gg.aquatic.testimpact.select.gradle.TestTaskCapture
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test

/** Registers `selectionProbe` in a project and feeds it a capture of each of the project's test tasks. */
class SelectionProbePlugin : Plugin<Project> {

    override fun apply(project: Project) {
        val probe = project.tasks.register("selectionProbe", SelectionProbeTask::class.java) { task ->
            task.seedNames.convention(project.providers.gradleProperty("impactSeeds"))
            task.outputDir.convention(project.layout.buildDirectory.dir("impact-probe"))
        }
        if (project.providers.gradleProperty(FAIL_SELECTION).orNull == "true") {
            project.tasks.withType(TestImpactSelectTask::class.java).configureEach { task ->
                task.doFirst {
                    task.selectionInputs.get().gitReadOf = { _, _ -> throw IllegalStateException("probe: the git read fails") }
                }
            }
        }
        project.afterEvaluate {
            val userHome = project.gradle.gradleUserHomeDir
            val tests = project.tasks.withType(Test::class.java).toList()
            probe.configure { task ->
                for (test in tests) {
                    val capture = TestTaskCapture.of(test, project.providers, project.objects, userHome)
                    task.captures.add(capture)
                    task.runtimeFiles.from(test.testClassesDirs, test.classpath, capture.compileOnlyRoots)
                }
            }
        }
    }

    private companion object {
        /** With this Gradle property set to `true`, the selection tasks fail while reading git, to exercise the analysis error. */
        const val FAIL_SELECTION = "testimpact.probe.failSelection"
    }
}
