package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.results.NondeterminismPolicy
import gg.aquatic.testimpact.seed.SeedRules

/**
 * Chooses the `resultCacheTrust` setting from its three sources: the Gradle property
 * `-PtestImpact.resultCacheTrust`, the environment variable `TEST_IMPACT_RESULT_CACHE_TRUST` (both a comma separated
 * list) and the `resultCacheTrust` property of the extension, in that order of precedence. The winning source replaces
 * the others; a blank value counts as unset.
 *
 * An entry is the group `clock` or `random`, or a class name pattern with the syntax of `alwaysRun`. The groups
 * `duration`, `network` and `container` cannot be trusted as a whole, and neither can a pattern without a literal
 * character (only `*` and `.`, such as `*` or `*.*`), which would match every class; the message says to name the class
 * instead.
 */
internal object ResultCacheTrustResolution {
    private const val GRADLE_SOURCE = "Gradle property 'testImpact.resultCacheTrust'"
    private const val ENVIRONMENT_SOURCE = "environment variable 'TEST_IMPACT_RESULT_CACHE_TRUST'"
    private const val DSL_SOURCE = "'resultCacheTrust' of the testImpact block"
    private const val MAX_SHOWN = 60
    private val untrustable = setOf("duration", "network", "container")

    /**
     * @return the entries, distinct and sorted
     * @throws IllegalArgumentException naming the source and every bad entry, or the limit that was exceeded
     */
    fun resolve(gradleProperty: String?, env: String?, dsl: Collection<String>): List<String> {
        for ((source, raw) in listOf(GRADLE_SOURCE to gradleProperty, ENVIRONMENT_SOURCE to env)) {
            if (raw != null && raw.isNotBlank()) return validate(source, raw.split(','))
        }
        return validate(DSL_SOURCE, dsl)
    }

    private fun validate(source: String, entries: Collection<String>): List<String> {
        val trimmed = entries.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        require(trimmed.size <= SeedRules.MAX_ENTRIES) {
            "$source has ${trimmed.size} entries, at most ${SeedRules.MAX_ENTRIES} allowed"
        }
        val problems = trimmed.mapNotNull { entry -> problem(entry)?.let { "entry '${shown(entry)}' $it" } }
        require(problems.isEmpty()) { "$source: ${problems.joinToString("; ")}" }
        return trimmed
    }

    private fun problem(entry: String): String? = when {
        entry.length > SeedRules.MAX_LENGTH -> "is longer than ${SeedRules.MAX_LENGTH} characters"
        entry.lowercase() in untrustable -> "cannot be trusted as a group, name the classes instead"
        entry.all { it == '*' || it == '.' } -> "matches every class, name the classes instead"
        entry == NondeterminismPolicy.TRUST_CLOCK || entry == NondeterminismPolicy.TRUST_RANDOM -> null
        !SeedRules.isPattern(entry) -> "is neither clock, random nor a class name pattern"
        else -> null
    }

    private fun shown(entry: String): String {
        val clean = entry.map { if (it.isISOControl()) '?' else it }.joinToString("")
        return if (clean.length > MAX_SHOWN) clean.take(MAX_SHOWN) + "..." else clean
    }
}
