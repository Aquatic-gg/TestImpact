package gg.aquatic.testimpact.incremental

/** The verdict of [BaselineChoice] on the baseline of a task. */
internal sealed interface BaselineDecision {
    /** There is nothing to judge: no repository, or no record. */
    data object Absent : BaselineDecision

    /** @property reason stable id of why the record cannot be used. */
    data class Refused(val reason: String) : BaselineDecision

    /**
     * @property snapshot the baseline with the base tip of the candidate, so only the merge base decides.
     * @property ref the baseline for the report.
     */
    data class Accepted(val snapshot: TreeSnapshot, val ref: BaselineRef) : BaselineDecision
}
