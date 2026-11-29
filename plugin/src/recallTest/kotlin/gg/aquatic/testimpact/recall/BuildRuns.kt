package gg.aquatic.testimpact.recall

/** The two real builds measured for a mutant of the project in its current state. */
internal interface BuildRuns {
    /** The oracle: every test class runs and fails or passes on its own, the plugin is off. */
    fun full(): FullRun

    /** The build under test: the plugin selects from the change, only its selection runs. */
    fun selecting(): SelectedRun
}
