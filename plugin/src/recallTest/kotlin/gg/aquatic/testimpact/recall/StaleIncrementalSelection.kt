package gg.aquatic.testimpact.recall

/**
 * A deliberately wrong incremental selector for the harness self-test: the selecting run of the unmutated tree, taken once right
 * after the baseline, is replayed as the selection of every mutated tree, as a narrowing that trusted a stale snapshot over the
 * real change would. The incremental selecting build is never started on a mutant; the git-diff one still is.
 */
internal class StaleIncrementalSelection(private val inner: BuildRuns) : BuildRuns by inner {
    private var replayed: SelectedRun? = null

    override fun prime(): FullRun = inner.prime().also { replayed = inner.selecting(true) }

    override fun selecting(incremental: Boolean): SelectedRun =
        if (incremental) checkNotNull(replayed) { "selecting(true) needs prime() first" } else inner.selecting(false)
}
