package gg.aquatic.testimpact.recall

import java.util.Locale

/**
 * Text and JSON forms of a run. The aggregate-only form carries counts and ratios per kind and nothing that names a class,
 * file, scenario or path, so numbers of a private project can be published. [modes] holds every harness mode that ran, by id, and
 * adds a section per mode: its own counts and recall, and outside the aggregate form its faults and escapes. The skip reasons of a mode hold counts only, so they stay in the aggregate form.
 */
internal class RecallReport(
    private val header: ReportHeader,
    private val score: RecallScore,
    private val modes: Map<String, ModeRun> = emptyMap(),
) {

    fun text(aggregateOnly: Boolean = false): String = buildString {
        appendLine("Recall report${if (header.partial) " (partial: budget reached)" else ""}")
        appendLine("seed ${header.seed}, per kind ${header.perKind ?: "all"}, tree ${header.treeSha}, plugin ${header.pluginVersion}")
        if (!aggregateOnly) appendLine("rerun: ${header.rerunCommand}")
        appendLine()
        appendLine(metricsLine("total", score.total))
        score.perKind.forEach { (kind, metrics) -> appendLine(metricsLine(kind.name.lowercase(), metrics)) }
        fallbackRules().takeIf { it.isNotEmpty() }?.let { rules ->
            appendLine("full-fallback rules: ${rules.entries.joinToString(", ") { "${it.key} ${it.value}" }}")
            appendLine("full-run share per rule: ${ruleShares().entries.joinToString(", ") { "${it.key} ${percent(it.value)}" }}")
        }
        val wide = score.wideChange
        if (wide.tasks > 0) {
            appendLine(
                "wide-change counterfactual: tasks ${wide.tasks}, median selected share ${percent(wide.medianSelectedShare)}, " +
                    "counterfactual recall ${percent(wide.counterfactualRecall)}",
            )
        }
        if (modes.isNotEmpty()) {
            appendLine()
            appendLine("modes:")
            modes.values.forEach { mode ->
                appendLine("  ${modeLine(mode)}")
                mode.skips.forEach { appendLine("  ${mode.id} skipped: $it") }
            }
        }
        if (aggregateOnly) return@buildString
        modes.values.forEach { mode ->
            mode.faults.forEach { appendLine("  ${mode.id} fault: $it") }
            mode.score.escaped.forEach { appendLine("  ${mode.id} escaped ${escapeLine(it)}") }
        }
        appendLine()
        if (score.escaped.isEmpty()) {
            appendLine("escaped: none")
        } else {
            appendLine("escaped (${score.escaped.size}):")
            score.escaped.forEach { appendLine("  ${escapeLine(it)}") }
        }
        val fallbacks = score.results.filter { it.isKilled && it.observation.fullFallback }
        if (fallbacks.isNotEmpty()) {
            appendLine()
            appendLine("full fallbacks (${fallbacks.size}):")
            fallbacks.forEach { appendLine("  ${it.observation.mutant.kind} ${it.observation.fallbackNotes.joinToString("; ")}") }
        }
    }

    fun json(aggregateOnly: Boolean = false): String = buildString {
        append("{")
        append("\"seed\":${header.seed},")
        append("\"perKind\":${header.perKind ?: "null"},")
        append("\"treeSha\":${quote(header.treeSha)},")
        append("\"pluginVersion\":${quote(header.pluginVersion)},")
        append("\"partial\":${header.partial},")
        if (!aggregateOnly) append("\"rerunCommand\":${quote(header.rerunCommand)},")
        append("\"total\":${metricsJson(score.total)},")
        append("\"kinds\":{")
        append(score.perKind.entries.joinToString(",") { (kind, metrics) -> "${quote(kind.name)}:${metricsJson(metrics)}" })
        append("},")
        append("\"fallbackRules\":{")
        append(fallbackRules().entries.joinToString(",") { "${quote(it.key)}:${it.value}" })
        append("},")
        append("\"fallbackRuleShares\":{")
        append(ruleShares().entries.joinToString(",") { "${quote(it.key)}:${ratio(it.value)}" })
        append("},")
        val wide = score.wideChange
        append("\"wideChange\":{\"tasks\":${wide.tasks},\"medianSelectedShare\":${ratio(wide.medianSelectedShare)},")
        append("\"counterfactualRecall\":${ratio(wide.counterfactualRecall)}}")
        append(",\"modes\":{")
        append(modes.values.joinToString(",") { "${quote(it.id)}:${modeJson(it, aggregateOnly)}" })
        append("}")
        if (!aggregateOnly) {
            append(",\"escaped\":[")
            append(score.escaped.joinToString(",") { escapeJson(it) })
            append("]")
        }
        append("}")
    }

    private fun fallbackRules(): Map<String, Int> = score.results
        .filter { it.isKilled && it.observation.fullFallback }
        .flatMap { it.observation.fallbackRules.distinct() }
        .groupingBy { it }.eachCount().toSortedMap()

    private fun ruleShares(): Map<String, Double?> {
        val killed = score.total.killed
        return fallbackRules().mapValues { (_, count) -> if (killed == 0) null else count.toDouble() / killed }
    }

    private fun metricsLine(label: String, m: KindMetrics): String =
        "$label: mutants ${m.mutants}, stillborn ${m.stillborn}, survived ${m.survived}, unattributed ${m.unattributed}, " +
            "killed ${m.killed}, caught ${m.caught}, escaped ${m.escaped}, flaky ${m.flaky}, full-fallback ${m.fullFallback}, " +
            "full-run share ${percent(m.fullShare)}, recall ${percent(m.recall)}, precision ${percent(m.precision)}, saving ${percent(m.saving)}"

    private fun modeLine(mode: ModeRun): String {
        val m = mode.score.total
        return "${mode.id}: planned ${mode.planned}, measured ${mode.measured}, killed ${m.killed}, caught ${m.caught}, " +
            "escaped ${m.escaped}, flaky ${m.flaky}, faults ${mode.faults.size}, skipped ${mode.skips.size}, recall ${percent(m.recall)}"
    }

    private fun modeJson(mode: ModeRun, aggregateOnly: Boolean): String {
        val faults = if (aggregateOnly) "" else ",\"faultMessages\":[${mode.faults.joinToString(",") { quote(it) }}]"
        val escaped = if (aggregateOnly) "" else ",\"escaped\":[${mode.score.escaped.joinToString(",") { escapeJson(it) }}]"
        val skips = ",\"skips\":[${mode.skips.joinToString(",") { quote(it) }}]"
        return "{\"planned\":${mode.planned},\"measured\":${mode.measured},\"faults\":${mode.faults.size}," +
            "\"metrics\":${metricsJson(mode.score.total)}$faults$skips$escaped}"
    }

    private fun escapeLine(escape: ClassifiedMutant): String {
        val mutant = escape.observation.mutant
        val detail = escape.observation.detail.let { if (it.isEmpty()) "" else ", $it" }
        return "${mutant.kind} ${mutant.path}:${mutant.line} scenario ${mutant.scenario} missed ${escape.missed.sorted().joinToString()}$detail"
    }

    private fun metricsJson(m: KindMetrics): String =
        "{\"mutants\":${m.mutants},\"stillborn\":${m.stillborn},\"survived\":${m.survived},\"unattributed\":${m.unattributed}," +
            "\"killed\":${m.killed},\"caught\":${m.caught},\"escaped\":${m.escaped},\"flaky\":${m.flaky}," +
            "\"fullFallback\":${m.fullFallback},\"fullShare\":${ratio(m.fullShare)},\"recall\":${ratio(m.recall)},\"precision\":${ratio(m.precision)}," +
            "\"saving\":${ratio(m.saving)}}"

    private fun escapeJson(escape: ClassifiedMutant): String {
        val mutant = escape.observation.mutant
        return "{\"kind\":${quote(mutant.kind.name)},\"path\":${quote(mutant.path)},\"line\":${mutant.line}," +
            "\"scenario\":${quote(mutant.scenario)},\"missed\":[${escape.missed.sorted().joinToString(",") { quote(it) }}]," +
            "\"detail\":${quote(escape.observation.detail)}}"
    }

    private fun percent(value: Double?): String = if (value == null) "n/a" else String.format(Locale.ROOT, "%.1f%%", value * 100)

    private fun ratio(value: Double?): String = if (value == null) "null" else String.format(Locale.ROOT, "%.4f", value)

    private fun quote(text: String): String = buildString {
        append('"')
        for (c in text) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append(String.format(Locale.ROOT, "\\u%04x", c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}
