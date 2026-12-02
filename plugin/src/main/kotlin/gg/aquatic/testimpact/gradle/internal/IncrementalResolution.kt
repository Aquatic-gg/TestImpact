package gg.aquatic.testimpact.gradle.internal

import java.util.Locale

/**
 * Chooses the `incremental` setting from its three sources: the Gradle property `-PtestImpact.incremental`, the
 * environment variable `TEST_IMPACT_INCREMENTAL` and the `incremental` property of the extension, in that order of
 * precedence.
 */
internal object IncrementalResolution {
    private const val GRADLE_PROPERTY = "Gradle property 'testImpact.incremental'"
    private const val ENVIRONMENT = "environment variable 'TEST_IMPACT_INCREMENTAL'"
    private const val MAX_SHOWN = 40

    /**
     * Blank values count as unset; without any source the setting is off.
     *
     * @throws IllegalArgumentException when the winning source holds a value that is not `true` or `false`; the
     * message names the source and the allowed values
     */
    fun resolve(gradleProperty: String?, env: String?, dsl: Boolean?): Boolean {
        for ((source, raw) in listOf(GRADLE_PROPERTY to gradleProperty, ENVIRONMENT to env)) {
            val value = raw?.trim().orEmpty()
            if (value.isNotEmpty()) return parse(source, value)
        }
        return dsl ?: false
    }

    private fun parse(source: String, value: String): Boolean = when (value.lowercase(Locale.ROOT)) {
        "true" -> true
        "false" -> false
        else -> throw IllegalArgumentException("$source is '${shown(value)}', expected one of: true, false")
    }

    private fun shown(value: String): String {
        val clean = value.map { if (it.isISOControl()) '?' else it }.joinToString("")
        return if (clean.length > MAX_SHOWN) clean.take(MAX_SHOWN) + "..." else clean
    }
}
