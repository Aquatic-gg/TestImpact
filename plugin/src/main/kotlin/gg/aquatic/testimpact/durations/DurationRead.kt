package gg.aquatic.testimpact.durations

/** What reading a duration file gave: no file, a file that cannot be trusted, or the entries of the last [run]. */
internal sealed interface DurationRead {
    data object None : DurationRead

    data object Damaged : DurationRead

    /** [entries] by class name; [run] is the number of the latest run that wrote the file. */
    data class Known(val run: Long, val entries: Map<String, DurationEntry>) : DurationRead
}
