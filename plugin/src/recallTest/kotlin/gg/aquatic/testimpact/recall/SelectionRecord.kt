package gg.aquatic.testimpact.recall

/**
 * What the plugin wrote for one Test task: [listed] is the selection file (null = every class runs), the rest the readable record.
 * [outcome] and [fullRule] are null when no readable record exists. [incremental] is what the build printed about the snapshot
 * (only the console carries it), null when the task printed none. [reused] are the classes the result cache left out, each with
 * the run it was recorded by.
 */
internal data class SelectionRecord(
    val listed: Set<String>?,
    val outcome: String?,
    val fullRule: String?,
    val changed: Int?,
    val selected: Int?,
    val candidates: Int?,
    val fullDetail: String? = null,
    val affected: Set<String>? = null,
    val incremental: IncrementalLine? = null,
    val reused: Map<String, String> = emptyMap(),
) {
    val isFull: Boolean get() = listed == null || outcome == "FULL"

    fun describe(): String =
        "outcome ${outcome ?: "?"}, fullRule ${fullRule ?: "-"}, changed ${changed ?: "?"}, selected ${selected ?: "?"}, candidates ${candidates ?: "?"}"
}
