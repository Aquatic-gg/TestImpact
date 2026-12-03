package gg.aquatic.testimpact.durations

/** Why a fork count was chosen; [label] is what the log and the report show. */
internal enum class ForkReason(val label: String) {
    COMPUTED("computed"),
    OWN_SETTING("own-setting"),
    NO_HISTORY("no-history"),
    LONG_POLE_BOUND("long-pole-bound"),
    TOO_SHORT("too-short"),
    NO_FREE_CORES("no-free-cores"),
    NOT_FORK_SAFE("not-fork-safe"),
    RECHECK("recheck"),
}
