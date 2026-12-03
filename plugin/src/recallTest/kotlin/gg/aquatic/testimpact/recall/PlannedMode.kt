package gg.aquatic.testimpact.recall

/**
 * A way of skipping tests that is planned but not in the plugin yet. [name] is the [gg.aquatic.testimpact.gradle.internal.SelectionMode]
 * it will get, [mutants] what its mutant set has to hold. The task that adds the selection removes this entry and supplies the
 * [HarnessMode]; until then no adapter exists, because there is nothing real to measure.
 */
internal data class PlannedMode(val name: String, val task: String, val mutants: String)
