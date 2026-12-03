package gg.aquatic.testimpact.durations

/**
 * One class of the duration file: [millis] it took in the run numbered [run], and how it ended.
 *
 * @property forks the peak number of test JVMs that ran at once in that run, 0 when unknown (a version 1 file).
 * @property runs how many runs timed the class (a skipped run is not counted); [minMs] and [maxMs] bound its recorded times.
 * @property forkedRedRun the latest run in which the class failed with more than one fork, 0 for never.
 * @property singleGreenRun the latest run in which the class passed with a single fork, 0 for never.
 */
internal data class DurationEntry(
    val className: String,
    val millis: Long,
    val result: DurationResult,
    val run: Long,
    val forks: Int = 0,
    val runs: Long = 1,
    val minMs: Long = millis,
    val maxMs: Long = millis,
    val forkedRedRun: Long = 0,
    val singleGreenRun: Long = 0,
)
