package gg.aquatic.testimpact.recall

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
}
