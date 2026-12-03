package gg.aquatic.testimpact.results

/** Why a test class has no closure key and therefore always runs; the first matching reason in this order. */
internal enum class KeyRefusal {
    /** A class in the closure calls the clock, a random source, the network or a container runtime. */
    NONDETERMINISTIC,

    /** A class in the closure uses reflection or service loading, or lies under a `dynamicPackages` entry. */
    DYNAMIC,

    /** A class in the closure has no content key or no seed facts, so its content cannot be pinned. */
    NO_CONTENT_KEY,
}
