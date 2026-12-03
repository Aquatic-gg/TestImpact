package gg.aquatic.testimpact.incremental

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
     * @throws IllegalArgumentException on Windows for an argument `cmd` would expand (`"`, `%`, a control character)
     */
    fun process(
        gradleHome: Path,
        windows: Boolean,
        gradleUserHome: Path,
        javaHome: Path,
        target: Path,
        arguments: List<String>,
    ): BaselineProcess {
        val executable = gradleHome.resolve("bin").resolve(if (windows) "gradle.bat" else "gradle").toString()
        val command = listOf(
            executable,
            "--no-daemon",
            "--gradle-user-home", gradleUserHome.toString(),
            "-Pkotlin.compiler.execution.strategy=in-process",
            "-Dorg.gradle.vfs.watch=false",
        ) + arguments
        if (windows) {
            for (part in command) {
                require(part.none { it == '"' || it == '%' || it.isISOControl() }) {
                    "an argument is not safe for gradle.bat: ${part.take(80)}"
                }
            }
        }
        return BaselineProcess(command, target, mapOf("JAVA_HOME" to javaHome.toString()))
    }
}
