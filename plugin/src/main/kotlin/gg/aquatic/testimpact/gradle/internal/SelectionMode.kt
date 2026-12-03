package gg.aquatic.testimpact.gradle.internal

/**
 * Every way the plugin decides which test classes to skip. The recall harness must hold a runnable mode for each entry, so a new
 * way of skipping tests cannot ship before it is measured with real builds.
 */
internal enum class SelectionMode {
    /** Selection from the full git diff against the base. */
    GIT_DIFF,

    /** Selection narrowed to what changed since the snapshot of the last green run. */
    INCREMENTAL;

    companion object {
        /** The modes that can decide the selection of a task run in [mode], [incremental] being the resolved setting. */
        fun of(mode: TestImpactMode, incremental: Boolean): Set<SelectionMode> = when (mode) {
            TestImpactMode.AUTO -> if (incremental) setOf(GIT_DIFF, INCREMENTAL) else setOf(GIT_DIFF)
            TestImpactMode.OFF, TestImpactMode.FULL -> emptySet()
        }
    }
}
