package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.report.internal.JsonWriter

/**
 * `smoke-reach.json`, schema [SCHEMA_VERSION]. A reader takes `configured` and `decision` (`run` or `skip`); every
 * other key is for people. An unconfigured project still writes the file, with `decision` `run`.
 */
internal object SmokeReachJson {
    const val SCHEMA_VERSION = 1

    fun notConfigured(project: String): String = JsonWriter.write(
        linkedMapOf(
            "schemaVersion" to SCHEMA_VERSION,
            "project" to project,
            "configured" to false,
            "decision" to "run",
            "reason" to SmokeReason.NOT_CONFIGURED.id,
            "detail" to "no smoke classpath is configured",
            "changes" to null,
            "reached" to emptyList<Any>(),
        ),
    )

    /** [text] cleans every free text of a machine specific path. */
    fun render(project: String, decision: SmokeDecision, detection: ChangeDetection?, text: (String) -> String): String =
        JsonWriter.write(
            linkedMapOf(
                "schemaVersion" to SCHEMA_VERSION,
                "project" to project,
                "configured" to true,
                "decision" to if (decision.skip) "skip" else "run",
                "reason" to decision.reason.id,
                "detail" to text(decision.detail),
                "changes" to detection?.let { changes(it, text) },
                "reached" to decision.reached.map { path ->
                    linkedMapOf(
                        "origin" to text(path.origin),
                        "start" to path.start,
                        "path" to path.edges.map { linkedMapOf("from" to it.from, "to" to it.to) },
                    )
                },
            ),
        )

    private fun changes(detection: ChangeDetection, text: (String) -> String): Map<String, Any?> = when (detection) {
        is ChangeDetection.Known -> linkedMapOf(
            "state" to "known",
            "baseRef" to detection.baseRef,
            "files" to detection.files.map { text(it.path) },
        )
        is ChangeDetection.Unknown -> linkedMapOf(
            "state" to "unknown",
            "baseRef" to null,
            "files" to emptyList<String>(),
        )
    }
}
