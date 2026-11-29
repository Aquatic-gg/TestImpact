package gg.aquatic.testimpact.recall

/** What a report states about its own run; [rerunCommand] names paths and is left out of aggregate-only reports. */
internal data class ReportHeader(
    val seed: Long,
    val perKind: Int?,
    val treeSha: String,
    val pluginVersion: String,
    val rerunCommand: String,
    val partial: Boolean = false,
)
