package gg.aquatic.testimpact.gradle.internal

/**
 * Identity of a task inside the whole build tree, such as `:incl:test`. It equals `Task.path` in the root build and
 * differs from it for a task of an included build, whose own path (`:test`) repeats the root's. Per-build state that
 * one Test task hands to another phase of itself is keyed by it, so a same-named task of another build never reads it.
 */
internal object TaskKey {
    fun of(buildTreePath: String, taskName: String): String = buildTreePath.trimEnd(':') + ":" + taskName
}
