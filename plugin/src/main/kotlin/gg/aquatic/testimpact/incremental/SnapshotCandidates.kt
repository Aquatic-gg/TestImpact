package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangedFile

/** Builds the [TreeSnapshot] of a run from the full git diff. */
internal object SnapshotCandidates {
    /**
     * @param content the [ContentHash] of a repo-relative path.
     * @param output the [OutputFingerprint] of a changed file.
     * @return the tree with one entry per file of [detection], in its order, or null when the diff cannot be recorded:
     * too many files, or a path with a control character that the file format refuses.
     */
    fun build(
        task: String,
        detection: ChangeDetection.Known,
        pluginVersion: String,
        toolchain: String,
        settings: String,
        filter: String,
        content: (String) -> String,
        output: (ChangedFile) -> String,
    ): TreeSnapshot? {
        val files = detection.files
        if (files.size > SnapshotFile.MAX_ENTRIES) return null
        val values = listOf(task, detection.baseRef, detection.baseCommit, detection.mergeBase, toolchain)
        if (values.any { value -> value.any(Char::isISOControl) }) return null
        val entries = ArrayList<SnapshotEntry>(files.size)
        for (file in files) {
            val oldPath = file.before?.path
            val newPath = file.after?.path
            if (listOfNotNull(oldPath, newPath).any { path -> path.any(Char::isISOControl) }) return null
            entries.add(SnapshotEntry(file.status, oldPath, newPath, content(file.path), output(file)))
        }
        return TreeSnapshot(
            pluginVersion = pluginVersion,
            task = task,
            writtenAt = "",
            baseRef = detection.baseRef,
            baseCommit = detection.baseCommit,
            mergeBase = detection.mergeBase,
            toolchain = toolchain,
            settings = settings,
            filter = filter,
            selection = "",
            entries = entries,
        )
    }
}
