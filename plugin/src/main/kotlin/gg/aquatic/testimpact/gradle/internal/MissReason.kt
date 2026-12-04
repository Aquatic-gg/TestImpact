package gg.aquatic.testimpact.gradle.internal

/** Why a class that has a result key still runs. [id] is the code the report carries. */
internal enum class MissReason(val id: String) {
    /** The class failed lately and carries a red mark. */
    RED("red"),

    /** No green entry exists under the key of today: the key is new, or an input of it changed. */
    NO_ENTRY("no-entry"),

    /** An entry exists, but fewer builds than [ResultCacheLookup.MIN_RUNS] passed it. */
    FEW_RUNS("few-runs"),
}
