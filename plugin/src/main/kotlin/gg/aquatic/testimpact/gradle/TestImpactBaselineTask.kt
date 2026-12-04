package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.gradle.internal.BaselineRunnerService
import gg.aquatic.testimpact.gradle.internal.LineSink
import gg.aquatic.testimpact.incremental.BaselineCommand
import gg.aquatic.testimpact.incremental.BaselineLaunch
import gg.aquatic.testimpact.incremental.BaselineRunResult
import gg.aquatic.testimpact.incremental.BaselineRunner
import org.gradle.api.BuildCancelledException
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.api.tasks.options.Option
import org.gradle.process.ExecOperations
import java.io.IOException
import java.nio.file.Path
import javax.inject.Inject

/**
 * Publishes the baseline of the base ref's tip: runs the Test tasks of a detached scratch worktree in a separate Gradle
 * process of the invoking distribution, so the record is keyed exactly like the one a developer's checkout looks up.
 */
@UntrackedTask(because = "It publishes baselines outside Gradle's output tracking, so it has to run every time.")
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

    /** The base ref of the invoking build as a selection resolves it: the `testImpact.baseRef` property, else the `testImpact` block. */
    @get:Internal
    abstract val outerBaseRef: Property<String>

    @get:Inject
    protected abstract val execOperations: ExecOperations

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
        val result = BaselineRunner(launch = launch).run(
            settingsDir = settings,
            gradleUserHome = userHome,
            outerBaseRef = outerBaseRef.orNull?.takeIf { it.isNotEmpty() },
            tasks = tasks.get(),
            offline = offline.getOrElse(false),
            initScripts = initScripts.getOrElse(emptyList()),
        )
        when (result) {
            is BaselineRunResult.Failed -> throw GradleException("TestImpact: ${result.reason}")
            is BaselineRunResult.Published -> if (result.written > 0) {
                logger.lifecycle(
                    "TestImpact: baseline of {} ({}): {} written, {} unchanged",
                    result.commit, result.ref, result.written, result.unchanged,
                )
            } else {
                logger.lifecycle(
                    "TestImpact: baseline of {} ({}): nothing written, the {} baseline(s) of that commit in the store are unchanged",
                    result.commit, result.ref, result.unchanged,
                )
            }
        }
    }

    /** Gradle's own process handling: a cancelled build or a stopping daemon destroys the nested build, and the scratch worktree is cleaned up by the runner afterwards. */
    private fun run(command: List<String>, workingDir: Path, environment: Map<String, String>): Int {
        val out = LineSink { logger.lifecycle(it) }
        val err = LineSink { logger.lifecycle(it) }
        try {
            return execOperations.exec { spec ->
                spec.commandLine(command)
                spec.workingDir(workingDir.toFile())
                spec.environment(environment)
                spec.isIgnoreExitValue = true
                spec.standardOutput = out
                spec.errorOutput = err
            }.exitValue
        } catch (e: BuildCancelledException) {
            throw e
        } catch (e: GradleException) {
            throw IOException("cannot start ${command.first()}: ${e.message}", e)
        } finally {
            out.close()
            err.close()
        }
    }
}
