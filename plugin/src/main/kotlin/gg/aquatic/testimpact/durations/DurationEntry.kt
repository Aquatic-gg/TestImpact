package gg.aquatic.testimpact.durations

/** One class of the duration file: [millis] it took in the run numbered [run], and how it ended. */
internal data class DurationEntry(
    val className: String,
    val millis: Long,
    val result: DurationResult,
    val run: Long,
)
