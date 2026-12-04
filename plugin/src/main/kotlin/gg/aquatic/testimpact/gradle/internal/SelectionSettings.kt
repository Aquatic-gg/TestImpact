package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.incremental.ContentHash
import gg.aquatic.testimpact.seed.SeedRules

/**
 * The validated settings of one selection run.
 *
 * @property baseRef git ref the changes are measured against, or null to let change detection choose one.
 * @property wideChangePercent share of the candidate classes, in percent, above which a selection runs in full.
 * @property wideChangeMinClasses fewest candidate classes for which [wideChangePercent] applies.
 * @property rules the validated `dynamicPackages` and `alwaysRun` entries.
 * @property incremental whether the run is measured against the last green run of the task instead of the git base.
 * @property broadRules ids of the full-run rules kept in their broad form, see [BROAD_RULES].
 * @property resultCache whether classes that passed in earlier builds are left out of the run.
 */
internal class SelectionSettings private constructor(
    val baseRef: String?,
    val wideChangePercent: Int,
    val wideChangeMinClasses: Int,
    val rules: SeedRules,
    val incremental: Boolean,
    private val alwaysRunEntries: List<String>,
    val broadRules: Set<String>,
    val resultCache: Boolean,
) {
    fun isBroad(rule: FullRunRule): Boolean = rule.id in broadRules

    /**
     * A digest of what decides which classes a selection holds: the rules and the wide-change limits, not the base
     * ref, not [incremental] and not [resultCache]. Equal settings give an equal digest whatever the order of the entries.
     */
    fun settingsFingerprint(): String {
        val lines = mutableListOf(
            "dynamicPackages=" + rules.dynamicPackages.sorted().joinToString("\u0000"),
            "alwaysRun=" + alwaysRunEntries.joinToString("\u0000"),
            "wideChangePercent=$wideChangePercent",
            "wideChangeMinClasses=$wideChangeMinClasses",
        )
        // Only a non-empty value is written, so the digest of a build that never sets it stays what it was.
        if (broadRules.isNotEmpty()) lines.add("broadRules=" + broadRules.sorted().joinToString("\u0000"))
        return ContentHash.sha256(lines.joinToString("\n"))
    }

    companion object {
        const val MAX_REF_LENGTH: Int = 255
        const val MAX_MIN_CLASSES: Int = 1_000_000
        private const val SHOWN_LENGTH = 40

        /** The full-run rules whose narrowed form a setting can turn back to the broad one. */
        val BROAD_RULES: List<FullRunRule> = listOf(FullRunRule.UNKNOWN_FILE_TYPE, FullRunRule.WIDE_CHANGE, FullRunRule.BUILD_LOGIC)

        /** @throws IllegalArgumentException naming every invalid setting in one message */
        fun of(
            baseRef: String?,
            wideChangePercent: Int,
            wideChangeMinClasses: Int,
            dynamicPackages: Collection<String>,
            alwaysRun: Collection<String>,
            incremental: Boolean = false,
            broadRules: Collection<String> = emptyList(),
            resultCache: Boolean = false,
        ): SelectionSettings {
            val problems = ArrayList<String>()
            val ref = baseRef?.takeIf { it.isNotEmpty() }
            if (ref != null) refProblem(ref)?.let { problems.add("baseRef $it") }
            if (wideChangePercent !in 1..100) {
                problems.add("wideChangePercent is $wideChangePercent, expected 1 to 100")
            }
            if (wideChangeMinClasses !in 0..MAX_MIN_CLASSES) {
                problems.add("wideChangeMinClasses is $wideChangeMinClasses, expected 0 to $MAX_MIN_CLASSES")
            }
            val rules = try {
                SeedRules.of(dynamicPackages, alwaysRun)
            } catch (e: IllegalArgumentException) {
                problems.add(e.message ?: "invalid dynamicPackages or alwaysRun")
                SeedRules.NONE
            }
            val valid = BROAD_RULES.map { it.id }
            val unknown = broadRules.filter { it !in valid }.distinct().sorted()
            if (unknown.isNotEmpty()) {
                problems.add(
                    "broadRules has ${unknown.joinToString(", ") { "'${shown(it)}'" }}, expected ${valid.joinToString(", ")}",
                )
            }
            require(problems.isEmpty()) { problems.joinToString("; ") }
            return SelectionSettings(
                ref, wideChangePercent, wideChangeMinClasses, rules, incremental, alwaysRun.toSortedSet().toList(),
                broadRules.toSortedSet(),
                resultCache,
            )
        }

        private fun refProblem(ref: String): String? = when {
            ref.length > MAX_REF_LENGTH -> "is ${ref.length} characters long, at most $MAX_REF_LENGTH allowed"
            ref.startsWith("-") -> "'${shown(ref)}' must not start with '-'"
            ref.any { it.isWhitespace() || it.isISOControl() } ->
                "'${shown(ref)}' must not contain whitespace or control characters"
            ref.startsWith("..") || ref.endsWith("..") -> "'${shown(ref)}' must not start or end with '..'"
            else -> null
        }

        private fun shown(value: String): String {
            val clean = value.map { if (it.isISOControl()) '?' else it }.joinToString("")
            return if (clean.length > SHOWN_LENGTH) clean.take(SHOWN_LENGTH) + "..." else clean
        }
    }
}
