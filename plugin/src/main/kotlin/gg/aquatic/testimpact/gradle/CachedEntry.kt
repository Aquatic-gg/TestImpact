package gg.aquatic.testimpact.gradle

import java.time.Instant

/**
 * A test class the result cache left out of a run.
 *
 * @property className the top-level class.
 * @property runId the build that last recorded its green result.
 * @property at when that result was recorded.
 * @property runs how many distinct builds recorded it.
 */
internal data class CachedEntry(
    val className: String,
    val runId: String,
    val at: Instant,
    val runs: Int,
)
