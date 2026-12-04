package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.select.gradle.TestTaskCapture
import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import java.io.File

/**
 * What the history rules need from the build, captured at configuration time. It holds no project or task field, so it
 * is a configuration cache value; the files are read at execution time.
 *
 * @property historyFile the marker of the task in the build directory of its project.
 * @property toolchain identity of the Java launcher of the task, empty when it cannot be resolved.
 * @property taskModel the capture whose model fingerprints the history marker records, null to record none.
 */
internal class FallbackCapture(
    val historyFile: File,
    private val toolchain: Provider<String>,
    private val taskModel: TestTaskCapture? = null,
) {

    /** The marker of a full run that ends now: the launcher and the fingerprints of the model of the task. Never throws. */
    fun record(): RunRecord {
        val fingerprints = taskModel?.fingerprints()
        return RunRecord(currentToolchain(), fingerprints?.classpath, fingerprints?.config)
    }

    /** The launcher identity now, or null when it is not known. Never throws. */
    fun currentToolchain(): String? = try {
        toolchain.getOrElse("").takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    /** Never throws: what cannot be read counts as no history and an unknown launcher. */
    fun facts(): FallbackFacts = FallbackFacts(RunHistory.read(historyFile.toPath()), currentToolchain())

    companion object {
        /** [name] as a file name: anything but letters, digits, `-`, `_` and `.` becomes `_`. */
        fun fileName(name: String): String =
            name.map { if (it.isLetterOrDigit() || it == '-' || it == '_' || it == '.') it else '_' }.joinToString("")

        /** @param model the capture of [test] when the caller has one; otherwise it is made here. */
        fun of(project: Project, test: Test, model: TestTaskCapture? = null): FallbackCapture {
            val name = fileName(test.name)
            val file = project.layout.buildDirectory.file("testimpact/history/$name.properties").get().asFile
            val launcher = test.javaLauncher.map { launcher ->
                val metadata = launcher.metadata
                "${metadata.languageVersion}|${metadata.vendor}|${metadata.javaRuntimeVersion}"
            }.orElse("")
            val captured = model ?: TestTaskCapture.of(test, project.providers, project.objects, project.gradle.gradleUserHomeDir)
            return FallbackCapture(file, launcher, captured)
        }
    }
}
