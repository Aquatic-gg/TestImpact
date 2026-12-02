package gg.aquatic.testimpact.incremental

import java.nio.file.Path

/**
 * The tree a selection measured, waiting for the run that may verify it.
 *
 * @property snapshot the tree; its `selection` is empty until the selection file is written.
 * @property top top level of the repository the entries are relative to.
 */
internal data class SnapshotCandidate(
    val snapshot: TreeSnapshot,
    val top: Path,
) {
    /** The candidate of the run that applies the selection file whose SHA-256 is [hash]. */
    fun withSelection(hash: String): SnapshotCandidate = copy(snapshot = snapshot.copy(selection = hash))
}
