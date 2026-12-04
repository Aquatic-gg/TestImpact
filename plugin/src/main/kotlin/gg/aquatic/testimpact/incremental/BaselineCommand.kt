package gg.aquatic.testimpact.incremental

import java.nio.file.Files
import java.nio.file.Path

/** A nested Gradle process: [command] run in [workingDir] with [environment] added to the inherited one. */
internal data class BaselineProcess(
    val command: List<String>,
    val workingDir: Path,
    val environment: Map<String, String>,
)

/**
 * The command line of the nested build that records a baseline in a scratch worktree. Pure: it validates and assembles,
 * the task launches. Task names and the base ref come from the command line, so nothing that could be read as a Gradle option
 * gets through.
 */
internal object BaselineCommand {
    const val MAX_TASKS: Int = 32

    private const val MAIN_CLASS = "org.gradle.launcher.GradleMain"

    private val TASK_NAME = Regex("^:?[A-Za-z0-9_.\\-]+(:[A-Za-z0-9_.\\-]+)*$")

    /**
     * Arguments shared by the task launcher and the recall harness. `--rerun` follows every task: a fresh worktree is never
     * up to date, but a shared build cache would restore a test task without running it, and a restored task writes no baseline.
     *
     * @throws IllegalArgumentException for a task name or base ref that is not acceptable
     */
    fun buildArguments(
        tasks: List<String>,
        outerBaseRef: String?,
        offline: Boolean,
        initScripts: List<String>,
    ): List<String> {
        require(tasks.size in 1..MAX_TASKS) { "between 1 and $MAX_TASKS tasks are expected, got ${tasks.size}" }
        for (task in tasks) require(!task.startsWith("-") && TASK_NAME.matches(task)) { "not a task name: ${task.take(80)}" }
        if (outerBaseRef != null) {
            require(outerBaseRef.isNotEmpty() && !outerBaseRef.startsWith("-") && outerBaseRef.none { it.isISOControl() }) {
                "unusable base ref"
            }
        }
        val arguments = ArrayList<String>()
        for (task in tasks) {
            arguments += task
            arguments += "--rerun"
        }
        arguments += "-PtestImpact=auto"
        arguments += "-PtestImpact.incremental=true"
        arguments += "-PtestImpact.resultCache=false"
        if (outerBaseRef != null) arguments += "-PtestImpact.baseRef=$outerBaseRef"
        if (offline) arguments += "--offline"
        arguments += "--console=plain"
        for (script in initScripts) {
            arguments += "--init-script"
            arguments += script
        }
        return arguments
    }

    /**
     * The launch of the invoking distribution: a separate process without a daemon, so no daemon holds files of the scratch
     * tree, and with the Gradle user home and Java of the invoking build, so the baseline is keyed like the developer's.
     *
     * The JVM starts the Gradle main class directly, as the `bin/gradle` scripts do, so no shell (`cmd.exe` on Windows) re-reads
     * an argument and a ref or path with `&`, `|`, `<`, `>` or `^` is only data.
     *
     * @throws IllegalArgumentException when [gradleHome] has no launcher jar
     */
    fun process(
        gradleHome: Path,
        windows: Boolean,
        gradleUserHome: Path,
        javaHome: Path,
        target: Path,
        arguments: List<String>,
    ): BaselineProcess {
        val java = javaHome.resolve("bin").resolve(if (windows) "java.exe" else "java").toString()
        val command = ArrayList<String>()
        command += java
        command += "-Xmx64m"
        command += "-Xms64m"
        command += "-Dorg.gradle.appname=gradle"
        val cli = launcherJar(gradleHome, "gradle-gradle-cli-main-")
        if (cli != null) {
            command += "-jar"
            command += cli.toString()
        } else {
            val launcher = requireNotNull(launcherJar(gradleHome, "gradle-launcher-")) {
                "no Gradle launcher jar in ${gradleHome.resolve("lib")}"
            }
            command += "-classpath"
            command += launcher.toString()
            command += MAIN_CLASS
        }
        command += "--no-daemon"
        command += "--gradle-user-home"
        command += gradleUserHome.toString()
        command += "-Pkotlin.compiler.execution.strategy=in-process"
        command += "-Dorg.gradle.vfs.watch=false"
        command += arguments
        return BaselineProcess(command, target, mapOf("JAVA_HOME" to javaHome.toString()))
    }

    private fun launcherJar(gradleHome: Path, prefix: String): Path? {
        val lib = gradleHome.resolve("lib")
        if (!Files.isDirectory(lib)) return null
        return Files.newDirectoryStream(lib, "$prefix*.jar").use { jars ->
            jars.filter { Files.isRegularFile(it) }.minByOrNull { it.fileName.toString() }
        }
    }
}
