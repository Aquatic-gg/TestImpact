package gg.aquatic.testimpact.fallback

/**
 * What the last green full run of a Test task left behind.
 *
 * @property toolchain identity of the Java launcher of that run, null when it was not known.
 * @property classpath digest of the resolved test runtime classpath of that run, null for a marker written without one.
 * @property config digest of the Test configuration of that run, null for a marker written without one. A marker
 * without either never lets a changed module build script be narrowed for the task.
 */
internal data class RunRecord(val toolchain: String?, val classpath: String? = null, val config: String? = null)
