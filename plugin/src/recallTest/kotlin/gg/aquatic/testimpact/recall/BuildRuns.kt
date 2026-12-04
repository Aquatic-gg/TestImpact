package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.incremental.BaselineLaunch
import java.nio.file.Path

/** The two real builds measured for a mutant of the project in its current state. */
internal interface BuildRuns {
    /** The oracle: every test class runs and fails or passes on its own, the plugin is off. */
    fun full(): FullRun

    /**
     * The baseline of the unmutated tree, which also leaves the run history a user would have after one green `auto` build,
     * so no mutant is measured on the first-run fallback. Without a history to record it is the oracle.
     */
    fun prime(): FullRun = full()

    /** The build under test: the plugin selects from the change, only its selection runs. */
    fun selecting(): SelectedRun

    /**
     * The build under test with the incremental narrowing switched on or off. A run that cannot switch it on must not pretend
     * to measure it, so the default refuses.
     */
    fun selecting(incremental: Boolean): SelectedRun {
        require(!incremental) { "${this::class.simpleName} cannot run the incremental selection" }
        return selecting()
    }

    /**
     * The incremental build that records snapshots: every task runs its whole suite (no run history, no build cache), so a green
     * one records a snapshot even for a task the prior edit alone selects nothing for, or one another checkout already cached.
     */
    fun recording(): SelectedRun = selecting(true)

    /**
     * The build under test with the result cache on, started as a first run: without run history every class is a candidate, so
     * the cache alone decides which of them run, and without the build cache a class it lets through really runs. The run history
     * the other builds rely on is left as it was. [trust] is passed as `resultCacheTrust`. A run that cannot switch the cache on
     * must not pretend to measure it, so the default refuses.
     */
    fun cached(trust: List<String> = emptyList()): SelectedRun = error("${this::class.simpleName} cannot run with the result cache")

    /**
     * Starts the nested build of the baseline runner in a scratch checkout, with the plugin and the TestKit directory of these
     * builds, or null when this run cannot. Its notes are those of [lastNotes] afterwards.
     */
    fun launcher(): BaselineLaunch? = null

    /** What the last selecting build said about its test tasks and their snapshots: outcome and the plugin's reason, for a fault text. */
    fun lastNotes(): List<String> = emptyList()

    /** The same builds in another checkout of the project at [root], or null when this run cannot build one. */
    fun forWorktree(root: Path): BuildRuns? = null

    /**
     * The same builds in the checkout at [root] with a TestKit directory (so a Gradle user home) of their own, or null when this run
     * cannot build one. What a build leaves in the Gradle user home, such as a baseline, then stays out of the other builds.
     */
    fun inKit(root: Path, testKitDir: Path): BuildRuns? = null

    /** Deletes the run history and the snapshots of the project, so the next selecting build starts without any of its own. */
    fun forget() {}

    /** The snapshot files the plugin left, by path relative to the project, so a scenario can set them back later. */
    fun snapshots(): Map<String, ByteArray> = emptyMap()

    /** Replaces every snapshot file by [snapshots]; an empty map leaves the project with none. */
    fun restoreSnapshots(snapshots: Map<String, ByteArray>) {}
}
