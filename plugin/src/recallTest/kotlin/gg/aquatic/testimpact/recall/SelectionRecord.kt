package gg.aquatic.testimpact.recall

/**
 * What the plugin wrote for one Test task: [listed] is the selection file (null = every class runs), the rest the readable record.
 * [outcome] and [fullRule] are null when no readable record exists.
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
) {
    val isFull: Boolean get() = listed == null || outcome == "FULL"

    fun describe(): String =
        "outcome ${outcome ?: "?"}, fullRule ${fullRule ?: "-"}, changed ${changed ?: "?"}, selected ${selected ?: "?"}, candidates ${candidates ?: "?"}"
}
