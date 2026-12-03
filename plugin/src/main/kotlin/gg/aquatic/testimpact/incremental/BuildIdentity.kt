package gg.aquatic.testimpact.incremental

import java.nio.file.Path

/**
 * Names the Gradle build a baseline belongs to. A repository can hold several builds, or one build included in another;
 * their tasks can share a path, so the repository alone does not say whose run a baseline is.
 */
internal object BuildIdentity {
    /**
     * @param top the top level of the work tree.
     * @param settingsDir the directory of the settings file of the build.
     * @param buildTreePath the path of the root project of the build in the build tree.
     * @return a hash of [settingsDir] relative to [top] and of [buildTreePath], the same in every worktree.
     */
    fun of(top: Path, settingsDir: Path, buildTreePath: String): String {
        val home = top.toAbsolutePath().normalize()
        val settings = settingsDir.toAbsolutePath().normalize()
        val relative = if (settings.startsWith(home)) home.relativize(settings).toString() else settings.toString()
        return ContentHash.sha256(relative.replace('\\', '/') + "\n" + buildTreePath)
    }
}
