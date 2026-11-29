package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** The validated `--key=value` arguments of the `recall` task; values come from Gradle properties and are never trusted. */
internal data class RecallArguments(
    val seed: Long,
    val project: Path?,
    val perKind: Int?,
    val maxMutants: Int?,
    val budgetMinutes: Int?,
    val reportDir: Path,
) {
    companion object {
        const val DEFAULT_SEED = 1L
        const val MAX_COUNT = 10_000
        const val MAX_BUDGET_MINUTES = 1_440
        private const val DEFAULT_REPORT_DIR = "build/reports/recall"
        private val KEYS = setOf("seed", "project", "per-kind", "max-mutants", "budget-minutes", "report-dir")

        /** @throws IllegalArgumentException naming the argument and the accepted values */
        fun parse(args: List<String>): RecallArguments {
            val values = linkedMapOf<String, String>()
            for (arg in args) {
                require(arg.startsWith("--") && '=' in arg) { "Argument '${show(arg)}' is not of the form --name=value" }
                val key = arg.substring(2).substringBefore('=')
                val value = arg.substringAfter('=')
                require(key in KEYS) { "Unknown argument --${show(key)}; known: ${KEYS.joinToString { "--$it" }}" }
                require(key !in values) { "Argument --$key is given twice" }
                require(value.isNotBlank()) { "Argument --$key has no value" }
                values[key] = value
            }
            val seed = values["seed"]?.let {
                it.toLongOrNull() ?: throw IllegalArgumentException("--seed must be an integer, got '${show(it)}'")
            } ?: DEFAULT_SEED
            return RecallArguments(
                seed = seed,
                project = values["project"]?.let(::projectPath),
                perKind = values["per-kind"]?.let { bounded("per-kind", it, MAX_COUNT) },
                maxMutants = values["max-mutants"]?.let { bounded("max-mutants", it, MAX_COUNT) },
                budgetMinutes = values["budget-minutes"]?.let { bounded("budget-minutes", it, MAX_BUDGET_MINUTES) },
                reportDir = values["report-dir"]?.let { path("report-dir", it) } ?: Path.of(DEFAULT_REPORT_DIR),
            )
        }

        private fun bounded(name: String, raw: String, max: Int): Int {
            val value = raw.trim().toIntOrNull()
            require(value != null && value in 1..max) { "--$name must be an integer from 1 to $max, got '${show(raw)}'" }
            return value
        }

        private fun path(name: String, raw: String): Path = try {
            Path.of(raw.trim())
        } catch (e: InvalidPathException) {
            throw IllegalArgumentException("--$name is not a valid path: '${show(raw)}'", e)
        }

        private fun projectPath(raw: String): Path {
            val project = path("project", raw).toAbsolutePath().normalize()
            require(Files.isDirectory(project)) { "--project is not an existing directory: $project" }
            require(Files.exists(project.resolve(".git"))) { "--project is not the root of a git work tree: $project" }
            return project
        }

        private fun show(text: String): String = text.take(60).map { if (it.isISOControl()) '?' else it }.joinToString("")
    }
}
