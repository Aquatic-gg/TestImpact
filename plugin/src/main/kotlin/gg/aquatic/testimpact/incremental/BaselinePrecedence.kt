package gg.aquatic.testimpact.incremental

/**
 * What this checkout has of its own beats a baseline: a task that ran here has its own history marker, and a snapshot of
 * a green run here that still matches the merge base is the better reference. The baseline fills only what is missing.
 * Pure, so the four combinations are pinned without Gradle.
 */
internal object BaselinePrecedence {
    /** Whether the store is read at all: not when this checkout already has both. */
    fun consults(hasMarker: Boolean, localUsable: Boolean): Boolean = !(hasMarker && localUsable)

    /** Whether an accepted baseline supplies the "the task ran before" marker; asked only once a baseline is accepted. */
    fun suppliesMarker(hasMarker: Boolean): Boolean = !hasMarker

    /** Whether an accepted baseline stands in for the snapshot of a green run; asked only once a baseline is accepted. */
    fun suppliesSnapshot(localUsable: Boolean): Boolean = !localUsable
}
