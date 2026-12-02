package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeStatus

/**
 * One changed file of the tree a green run verified.
 *
 * @property oldPath repo-relative path of the old side, null for an added or untracked file.
 * @property newPath repo-relative path of the new side, null for a deleted file.
 * @property content [ContentHash] of the file in the worktree.
 * @property output [OutputFingerprint] of the compiled files the file produces.
 */
internal data class SnapshotEntry(
    val status: ChangeStatus,
    val oldPath: String?,
    val newPath: String?,
    val content: String,
    val output: String,
)
