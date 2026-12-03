package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode

/** The selection from the git diff alone: every planned mutant, the incremental narrowing off. */
internal object GitDiffMode : HarnessMode {
    override val id: String = "git-diff"
    override val selection: SelectionMode = SelectionMode.GIT_DIFF
    override val incremental: Boolean = false

    override fun sample(planned: List<Mutant>): List<Mutant> = planned

    override fun prepare(environment: ModeEnvironment): PreparedMode = PreparedMode.NONE

    override fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String? = null
}
