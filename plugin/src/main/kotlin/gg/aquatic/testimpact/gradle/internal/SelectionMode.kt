package gg.aquatic.testimpact.gradle.internal

/**
 * Every way the plugin decides which test classes to skip. The recall harness must hold a runnable mode for each entry, so a new
 * way of skipping tests cannot ship before it is measured with real builds.
 */
internal enum class SelectionMode {
    /** Selection from the full git diff against the base. */
    GIT_DIFF,

    /** Selection narrowed to what changed since the snapshot of the last green run. */
    INCREMENTAL,

    /** Classes left out because earlier builds passed them with the same inputs. */
    RESULT_CACHE;

    companion object {
        /** The modes that can decide the selection of a task run in [mode], [incremental] and [resultCache] being the resolved settings. */
        fun of(mode: TestImpactMode, incremental: Boolean, resultCache: Boolean = false): Set<SelectionMode> = when (mode) {
            TestImpactMode.AUTO -> buildSet {
                add(GIT_DIFF)
                if (incremental) add(INCREMENTAL)
                if (resultCache) add(RESULT_CACHE)
            }
            TestImpactMode.OFF, TestImpactMode.FULL -> emptySet()
        }
    }
}
