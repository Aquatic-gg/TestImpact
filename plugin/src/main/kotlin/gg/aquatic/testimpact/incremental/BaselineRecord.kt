package gg.aquatic.testimpact.incremental

/**
 * A green full run of a task at the merge base, kept in the Gradle user home for every worktree of the repository.
 *
 * @property repoId id of the repository the run belongs to.
 * @property build [BuildIdentity] of the Gradle build of the run; one repository can hold several builds.
 * @property commit the merge base the run measured; equals the merge base of [snapshot].
 * @property snapshot the tree of the run; it has no entries because the tree equalled [commit].
 */
internal data class BaselineRecord(
    val repoId: String,
    val build: String,
    val commit: String,
    val snapshot: TreeSnapshot,
)
