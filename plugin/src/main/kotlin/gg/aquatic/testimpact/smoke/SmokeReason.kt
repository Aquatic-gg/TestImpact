package gg.aquatic.testimpact.smoke

/**
 * Why the smoke run is skipped or has to run, in the order the decision checks them. The [id] is part of the report
 * and never changes; every reason but [UNREACHED] means "run".
 */
internal enum class SmokeReason(val id: String) {
    NOT_CONFIGURED("not-configured"),
    NO_BASE("no-base"),
    ANALYSIS_ERROR("analysis-error"),
    RED_MEMORY("red-memory"),
    BUILD_INPUT("build-input"),
    RESOURCE("resource"),
    UNKNOWN_FILE("unknown-file"),
    GRAPH_UNKNOWN("graph-unknown"),
    CHANGE_NOT_MAPPED("change-not-mapped"),
    RESOURCE_NOT_MAPPED("resource-not-mapped"),
    OUTSIDE_GRAPH("outside-graph"),
    HARNESS_CHANGED("harness-changed"),
    ROOT_MISSING("root-missing"),
    DYNAMIC_LOADING("dynamic-loading"),
    REACHED("reached"),
    UNREACHED("unreached"),
}
