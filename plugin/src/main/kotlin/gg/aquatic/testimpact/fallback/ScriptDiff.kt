package gg.aquatic.testimpact.fallback

/**
 * One build script as the merge base and the work tree hold it, with the hunks between them; the input of
 * [DependencyDiff.judge]. A part that could not be read is null.
 */
internal class ScriptDiff(val base: ByteArray?, val head: ByteArray?, val hunks: List<DependencyDiff.Hunk>?)
