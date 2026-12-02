package gg.aquatic.testimpact.incremental

/**
 * What a green run of one Test task verified: the base it measured against, the settings it ran under and every file
 * that differed from the base with the content it had.
 *
 * @property pluginVersion version of the plugin that wrote it.
 * @property task path of the Test task.
 * @property writtenAt ISO-8601 instant in UTC.
 * @property toolchain launcher of the test JVM, empty when unknown.
 * @property settings fingerprint of the selection settings.
 * @property filter fingerprint of the test filter, tags and JVM arguments.
 * @property selection SHA-256 of the selection file the run applied.
 * @property entries every changed file of the full git diff, sorted.
 */
internal data class TreeSnapshot(
    val pluginVersion: String,
    val task: String,
    val writtenAt: String,
    val baseRef: String,
    val baseCommit: String,
    val mergeBase: String,
    val toolchain: String,
    val settings: String,
    val filter: String,
    val selection: String,
    val entries: List<SnapshotEntry>,
)
