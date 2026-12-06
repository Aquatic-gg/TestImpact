package gg.aquatic.testimpact.fallback

import java.nio.file.Path

/**
 * Whether a module build script whose change is coordinate-only can still affect one Test task, judged from the Gradle
 * model alone. Pure; every missing fact is an answer that keeps the full run.
 */
internal object ModuleReach {

    /**
     * @property taskPath the path of the Test task, `:app:test`.
     * @property record the marker of its last full run, null when it has none.
     * @property model the model of the task now, null when it could not be read.
     * @property layout project path to canonical project directory of every project of the build, null when unknown.
     * @property named whether a string of the task's classes or resources names the script; asked last.
     */
    class Task(
        val taskPath: String,
        val record: RunRecord?,
        val model: ModelFacts?,
        val layout: Map<String, Path>?,
        val named: () -> Boolean,
    )

    /**
     * @param script the repo-relative path of the script, for the detail.
     * @param scriptDir the canonical directory of the script.
     */
    fun judge(script: String, scriptDir: Path, task: Task): ScriptReach {
        val layout = task.layout?.takeIf { it.isNotEmpty() }
            ?: return full(script, "the project layout of the build is not known", perTask = false)
        val module = layout.entries.firstOrNull { it.value == scriptDir }?.key
            ?: return full(script, "the script is outside every project directory", perTask = false)
        if (module == ROOT) return full(script, "the script belongs to the root project", perTask = false)
        val record = task.record
        if (record?.classpath == null || record.config == null) {
            return full(script, "no fingerprint of the last full run of the task is recorded", perTask = true)
        }
        val model = task.model ?: return full(script, "the model of the task could not be read", perTask = true)
        if (model.classpathFingerprint != record.classpath || model.configFingerprint != record.config) {
            return full(
                script,
                "the resolved test runtime classpath or the test configuration differs from the last full run",
                perTask = true,
            )
        }
        val family = layout.filter { (path, dir) -> path == module || path.startsWith("$module:") || dir.startsWith(scriptDir) }.keys
        reason(task, model, family, scriptDir)?.let { return ScriptReach.Full("$script reaches this task ($it)", perTask = true) }
        if (model.closure == null) return full(script, "the task graph of the task could not be read", perTask = true)
        return ScriptReach.Unreached
    }

    private fun reason(task: Task, model: ModelFacts, family: Set<String>, scriptDir: Path): String? {
        val project = task.taskPath.substringBeforeLast(':').ifEmpty { ROOT }
        if (project in family) return "the task belongs to the module"
        model.components.firstOrNull { it in family }?.let { return "its test runtime classpath resolves $it" }
        model.closure?.firstOrNull { it in family }?.let { return "it depends on a task of $it" }
        model.inputRoots.firstOrNull { it.startsWith(scriptDir) || scriptDir.startsWith(it) }
            ?.let { return "its declared input $it overlaps the module" }
        if (model.closure != null && task.named()) return "a string of the task names the script"
        return null
    }

    private fun full(script: String, reason: String, perTask: Boolean) = ScriptReach.Full("$script: $reason", perTask)

    private const val ROOT = ":"
}
