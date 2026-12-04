package gg.aquatic.testimpact.fallback

/** What a changed build-logic file means for one task, see [LogicReach]. */
internal sealed interface LogicVerdict {

    /** The task applies the changed plugin or consumes the build output of a project that does: it runs in full. */
    data object Applied : LogicVerdict

    /** The task has nothing to do with the changed plugin: the file fires no rule for it. */
    data object NotApplied : LogicVerdict

    /**
     * The model cannot show who the change reaches: every task runs in full.
     *
     * @property detail why, for the log and for tests.
     */
    data class Unresolved(val detail: String) : LogicVerdict
}
