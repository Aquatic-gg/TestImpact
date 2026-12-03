package gg.aquatic.testimpact.incremental

import java.nio.file.Path

/**
 * Where a baseline is stored and found: the repository of the project's own work tree, not of the settings directory,
 * which an included build can place in another repository. Publishing and lookup both derive it here.
 *
 * @property repoId null when the project is in no git repository.
 */
internal class BaselineKey(val repoId: String?, val build: String) {
    companion object {
        /**
         * @param candidate the tree measured for the task; its top level names the repository.
         * @param settingsDir the directory of the settings file, which only scopes the build identity.
         * @param repoIdOf the repository id of a directory, null when it is in none.
         */
        fun of(candidate: SnapshotCandidate, settingsDir: Path, buildTreePath: String, repoIdOf: (Path) -> String?): BaselineKey =
            BaselineKey(repoIdOf(candidate.top), BuildIdentity.of(candidate.top, settingsDir, buildTreePath))
    }
}
