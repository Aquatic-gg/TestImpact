package gg.aquatic.testimpact.recall

/**
 * A deliberately wrong incremental selector for the harness self-test: the first narrowed incremental run of a mutated tree is
 * real, and its selection, snapshot line included, is replayed for every later mutant, as a narrowing that trusted a stale
 * snapshot over the real change would. Builds that prepare a scenario, before the first mutant, are real too. The git-diff
 * selecting build is never touched.
 */
internal class StaleIncrementalSelection(private val inner: BuildRuns) : BuildRuns by inner {
    private var measuring = false
    private var replayed: SelectedRun? = null

    override fun full(): FullRun = inner.full().also { measuring = true }

    override fun selecting(incremental: Boolean): SelectedRun {
        if (!incremental || !measuring) return inner.selecting(incremental)
        return replayed ?: inner.selecting(true).also { replayed = it }
    }
}
