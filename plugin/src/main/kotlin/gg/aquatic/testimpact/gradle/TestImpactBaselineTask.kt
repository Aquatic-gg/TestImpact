package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.gradle.internal.BaselineRunnerService
import gg.aquatic.testimpact.incremental.BaselineCommand
import gg.aquatic.testimpact.incremental.BaselineLaunch
import gg.aquatic.testimpact.incremental.BaselineRunResult
import gg.aquatic.testimpact.incremental.BaselineRunner
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option
import java.io.IOException
import java.nio.file.Path

/**
 * Publishes the baseline of the base ref's tip: runs the Test tasks of a detached scratch worktree in a separate Gradle
 * process of the invoking distribution, so the record is keyed exactly like the one a developer's checkout looks up.
 */
internal abstract class TestImpactBaselineTask : DefaultTask() {

    @get:Internal
    abstract val settingsDir: DirectoryProperty

    @get:Internal
    abstract val gradleHome: DirectoryProperty

    @get:Internal
    abstract val gradleUserHome: DirectoryProperty

    /** The init scripts given to the invoking build with `--init-script`; the ones of the user home are found by the nested build itself. */
    @get:Internal
    abstract val initScripts: ListProperty<String>

    @get:Internal
    abstract val offline: Property<Boolean>

    /** The `testImpact.baseRef` Gradle property of the invoking build; an extension value comes from the checked-out script itself. */
    @get:Internal
    abstract val outerBaseRef: Property<String>

    @get:Internal
    @get:Option(option = "task", description = "A Test task to run in the scratch worktree, repeatable. Default: test.")
    abstract val tasks: ListProperty<String>

    @get:Internal
    abstract val runnerService: Property<BaselineRunnerService>

    init {
        doNotTrackState("It writes into the Gradle user home and reads the git repository.")
    }

    @TaskAction
    fun publish() {
        val settings = settingsDir.get().asFile.toPath()
        val owner = runnerService.get().claim(settings.toString(), path)
        if (owner != null) {
            logger.lifecycle("TestImpact: the baseline of {} is already handled by {}", settings, owner)
            return
        }
        val home = gradleHome.orNull?.asFile?.toPath()
            ?: throw GradleException("TestImpact: the Gradle installation of this build is not known, so the nested build cannot start")
        val userHome = gradleUserHome.get().asFile.toPath()
        val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
        val javaHome = Path.of(System.getProperty("java.home"))
        val launch = BaselineLaunch { dir, arguments ->
            val process = BaselineCommand.process(home, windows, userHome, javaHome, dir, arguments)
            run(process.command, process.workingDir, process.environment)
        }
        val taskNames = tasks.get()
        val result = BaselineRunner(launch = launch).run(
            settingsDir = settings,
            gradleUserHome = userHome,
            outerBaseRef = outerBaseRef.orNull?.takeIf { it.isNotEmpty() },
            tasks = taskNames,
            offline = offline.getOrElse(false),
            initScripts = initScripts.getOrElse(emptyList()),
        )
        when (result) {
            is BaselineRunResult.Failed -> throw GradleException("TestImpact: ${result.reason}")
            is BaselineRunResult.Published -> logger.lifecycle(
                "TestImpact: baseline of {} ({}) {} for {} task(s)",
                result.commit,
                result.ref,
                if (result.fresh) "written" else "already present",
                taskNames.size,
            )
        }
    }

    private fun run(command: List<String>, workingDir: Path, environment: Map<String, String>): Int {
        val builder = ProcessBuilder(command).directory(workingDir.toFile()).redirectErrorStream(true)
        builder.environment().putAll(environment)
        val process = try {
            builder.start()
        } catch (e: IOException) {
            throw IOException("cannot start ${command.first()}: ${e.message}", e)
        }
        try {
            process.outputStream.close()
            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { logger.lifecycle(it) } }
            return process.waitFor()
        } finally {
            if (process.isAlive) {
                process.descendants().forEach { it.destroyForcibly() }
                process.destroyForcibly()
            }
        }
    }
}
