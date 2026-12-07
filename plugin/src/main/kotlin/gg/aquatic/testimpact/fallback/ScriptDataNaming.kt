package gg.aquatic.testimpact.fallback

import java.nio.file.Files
import java.nio.file.Path

/**
 * Whether the build scripts and the build logic of a build name a data file: a script of the project or above the file,
 * a script one of those applies, or a string of the build logic, which may run for any project. A script outside the
 * repository, one that cannot be read and build logic that cannot be read name everything. Scripts are read when the
 * first file asks and kept for the lifetime of the object, which is one run.
 *
 * @param top the top level of the repository the scripts are read from.
 * @param rootDir repo-relative directory of the build root, null when it lies outside the repository.
 * @param ownScripts repo-relative scripts of the project the answer is for, null for one outside the repository.
 * @param scriptContent the text of a script of the worktree, null when it cannot be read.
 * @param logicSources the build logic of the build, read on first use.
 * @param namedByLogic whether the build logic names the data file at a repo-relative path.
 */
internal class ScriptDataNaming(
    private val top: Path,
    private val rootDir: String?,
    private val ownScripts: List<String?>,
    private val scriptContent: (script: String) -> String?,
    private val logicSources: (rootDir: String) -> LogicSources,
    private val namedByLogic: (rootDir: String, path: String) -> Boolean,
) {

    private class ScriptText(val content: String?, val exists: Boolean)

    private val texts = HashMap<String, ScriptText>()

    /** Whether a script or the build logic names the data file at the repo-relative [path]. */
    fun names(path: String): Boolean =
        anyScript((ownScripts + ScriptNaming.scriptsAbove(path)).distinct()) { script, text ->
            val scriptDir = script.substringBeforeLast('/', "")
            ScriptNaming.names(path, scriptDir, text) ||
                (rootDir != null && BuildReach.appliesUnknown(logicSources(rootDir), rootDir, scriptDir, text))
        } || rootDir == null || namedByLogic(rootDir, path)

    private fun textOf(script: String): ScriptText = texts.getOrPut(script) {
        if (Files.isRegularFile(top.resolve(script))) ScriptText(scriptContent(script), exists = true) else ScriptText(null, exists = false)
    }

    private fun anyScript(scripts: List<String?>, test: (script: String, text: String) -> Boolean): Boolean =
        scripts.any { script ->
            if (script == null) return@any true
            val text = textOf(script)
            text.exists && (text.content == null || test(script, text.content))
        }
}
