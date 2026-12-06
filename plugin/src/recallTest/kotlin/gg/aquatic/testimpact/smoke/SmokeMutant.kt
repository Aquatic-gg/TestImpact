package gg.aquatic.testimpact.smoke

/** One planned change of a corpus file; [edit] returns the new content or null when the file no longer offers the change. */
internal class SmokeMutant(
    val id: String,
    /** Relative to the corpus root, always `/`. */
    val path: String,
    val categories: Set<SmokeCategory>,
    val variant: String = "plain",
    val edit: (String) -> String?,
)
