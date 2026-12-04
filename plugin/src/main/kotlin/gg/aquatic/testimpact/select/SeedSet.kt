package gg.aquatic.testimpact.select

/**
 * Seeds derived from one change detection.
 *
 * @property seeds sorted by origin, without duplicates.
 * @property forced set when the change cannot be trusted; the seeds are then informational only.
 * @property others changed files outside every known root that may still be a resource of the task; the selector
 * turns each one that matches an entry of a class root into a resource seed.
 * @property data the documentation and data files of a source tree among [others]; the selector runs everything when a
 * string of the task names one, see `DataFiles`.
 */
internal data class SeedSet(
    val seeds: List<Seed>,
    val forced: Forced? = null,
    val others: List<OtherChange> = emptyList(),
    val data: List<OtherChange> = emptyList(),
)
