package gg.aquatic.testimpact.durations

/** How a class ended in the run that measured it; the order is the severity, so the worst of several suites wins. */
internal enum class DurationResult(val text: String) {
    SKIPPED("skipped"),
    GREEN("green"),
    RED("red"),
    ;

    companion object {
        fun fromText(text: String): DurationResult? = entries.firstOrNull { it.text == text }
    }
}
