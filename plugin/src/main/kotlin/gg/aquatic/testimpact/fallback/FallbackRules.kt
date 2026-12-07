package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.DataFiles
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.change.UnknownReason

/**
 * The rules that send a task to a full run before any selection happens: a change set that cannot be trusted, a
 * changed file the plugin cannot map to classes, and a task without history. Pure, so it runs without Gradle.
 */
internal object FallbackRules {

    /**
     * @property detail what to tell the user, naming the first path that triggered the rule.
     * @property changeWide whether the rule comes from the change set and the repository alone, not from the history of
     * a task. The report compares all tasks of a project against it; a task whose class index is missing can still
     * differ, because [FullRunRule.NO_INDEX] also depends on that task's index.
     */
    data class Verdict(val rule: FullRunRule, val detail: String, val changeWide: Boolean)

    private val CHANGE_RULES = listOf(
        FullRunRule.DEPENDENCY_CHANGE,
        FullRunRule.TOOLCHAIN_CHANGE,
        FullRunRule.BUILD_LOGIC,
        FullRunRule.UNKNOWN_FILE_TYPE,
        FullRunRule.RESOURCE_CHANGE,
        FullRunRule.NO_INDEX,
    )

    private val TOOLCHAIN_PATHS = listOf(
        "gradle/wrapper/gradle-wrapper.properties",
        "gradle/wrapper/gradle-wrapper.jar",
        "gradle/gradle-daemon-jvm.properties",
    )
    private val TOOLCHAIN_NAMES = setOf(".java-version", ".tool-versions", ".sdkmanrc", "mise.toml", ".mise.toml", "gradlew", "gradlew.bat")
    private val SOURCE_EXTENSIONS = setOf("java", "kt", "groovy", "scala")
    private val DOCUMENTATION_EXTENSIONS = setOf("md", "adoc", "rst")
    private val DOCUMENTATION_NAMES = setOf("LICENSE", "NOTICE", "CODEOWNERS", ".gitignore", ".gitattributes")
    private val DOCUMENTATION_DIRECTORIES = setOf("docs", ".github", ".idea")

    fun beforeSelection(detection: ChangeDetection, facts: FallbackFacts, reach: TaskReach = TaskReach.NONE): Verdict? =
        forChanges(detection, reach) ?: forHistory(facts)

    /**
     * The detection failure, then the changed files; null when every changed file is one the selection can map.
     * Every build script forces the full run unless [reach] shows the task cannot be affected; with the default [reach]
     * so does every file of an unknown kind.
     */
    fun forChanges(detection: ChangeDetection, reach: TaskReach = TaskReach.NONE): Verdict? = when (detection) {
        is ChangeDetection.Unknown -> Verdict(
            if (detection.reason.failedAnalysis()) FullRunRule.ANALYSIS_ERROR else FullRunRule.NO_BASE,
            "${detection.reason}: ${detection.detail}",
            true,
        )
        is ChangeDetection.Known -> forFiles(detection.files, reach)
    }

    /** The task has never had a green full run, or ran it with another Java launcher. */
    fun forHistory(facts: FallbackFacts): Verdict? {
        val record = facts.history
            ?: return Verdict(
                FullRunRule.FIRST_RUN,
                "no earlier full run of this task is recorded" + facts.baselineNote?.let { "; $it" }.orEmpty(),
                false,
            )
        val before = record.toolchain
        val now = facts.toolchain
        if (!before.isNullOrEmpty() && !now.isNullOrEmpty() && before != now) {
            return Verdict(FullRunRule.TOOLCHAIN_CHANGE, "the Java launcher changed from $before to $now", false)
        }
        return null
    }

    private fun UnknownReason.failedAnalysis(): Boolean = when (this) {
        UnknownReason.GIT_FAILED, UnknownReason.ANALYSIS_ERROR -> true
        UnknownReason.NOT_A_REPOSITORY,
        UnknownReason.GIT_UNAVAILABLE,
        UnknownReason.NO_HEAD_COMMIT,
        UnknownReason.DETACHED_HEAD,
        UnknownReason.SHALLOW_CLONE,
        UnknownReason.BASE_REF_NOT_FOUND,
        UnknownReason.NO_MERGE_BASE,
        -> false
    }

    /** A rule a changed file fires; [perTask] when it holds for this task only, because a script of the task names the file. */
    private data class Hit(val rule: FullRunRule, val perTask: Boolean = false, val detail: String? = null)

    private fun forFiles(files: List<ChangedFile>, reach: TaskReach): Verdict? {
        val byRule = files.sortedBy { it.path }.mapNotNull { file -> ruleOf(file, reach)?.let { it to file.path } }
        val rule = CHANGE_RULES.firstOrNull { wanted -> byRule.any { it.first.rule == wanted } } ?: return null
        val fired = byRule.filter { it.first.rule == rule }
        val more = if (fired.size > 1) " and ${fired.size - 1} more" else ""
        val first = fired.first()
        return Verdict(rule, "${first.first.detail ?: first.second}$more", changeWide = !fired.all { it.first.perTask })
    }

    private fun ruleOf(file: ChangedFile, reach: TaskReach): Hit? {
        val hits = hitsOf(file, reach)
        val rule = hits.minOfOrNull { CHANGE_RULES.indexOf(it.rule) }?.let(CHANGE_RULES::get) ?: return null
        val fired = hits.filter { it.rule == rule }
        return Hit(rule, fired.all { it.perTask }, fired.firstNotNullOfOrNull { it.detail })
    }

    private fun hitsOf(file: ChangedFile, reach: TaskReach): List<Hit> {
        val sides = listOfNotNull(file.before, file.after)
        val hits = sides.mapNotNull { ruleOf(it, reach) }.toMutableList()
        if (sides.any { it.kind == FileKind.SOURCE } && unmapped(file)) hits.add(Hit(FullRunRule.NO_INDEX))
        if (sides.any { it.kind == FileKind.RESOURCE } && sides.any { it.kind != FileKind.RESOURCE }) {
            hits.add(Hit(FullRunRule.RESOURCE_CHANGE))
        }
        return hits
    }

    /**
     * Every rule the changed files trigger, not only the one that wins by precedence, plus [FullRunRule.UNKNOWN_FILE_TYPE]
     * for a file outside every source tree that may be test data (anything but documentation and repository metadata):
     * the selection ignores such a file, but a recorded green result cannot vouch for it. Empty when nothing fired.
     * Judged without a task's reach: a data file no script of the task names still fires, a result cannot vouch for it.
     * This stays the result-cache judgement for every changed data file, an API dump too; a caller that asks what can
     * read a file by its name (a Test task, the smoke reach) narrows on top of it.
     */
    fun firedBy(detection: ChangeDetection): Set<FullRunRule> = when (detection) {
        is ChangeDetection.Unknown -> setOfNotNull(forChanges(detection)?.rule)
        is ChangeDetection.Known -> detection.files.flatMapTo(LinkedHashSet()) { file ->
            val rules = hitsOf(file, TaskReach.NONE).map { it.rule }
            if (rules.isEmpty() && listOfNotNull(file.before, file.after).any { it.kind == FileKind.OTHER && mayBeData(it.path) }) {
                listOf(FullRunRule.UNKNOWN_FILE_TYPE)
            } else {
                rules
            }
        }
    }

    private fun mayBeData(path: String): Boolean {
        val segments = path.split('/')
        val name = segments.last()
        return segments.first() !in DOCUMENTATION_DIRECTORIES && name !in DOCUMENTATION_NAMES &&
            name.substringAfterLast('.', "") !in DOCUMENTATION_EXTENSIONS
    }

    private fun ruleOf(side: FileSnapshot, reach: TaskReach): Hit? {
        val path = side.path
        val name = path.substringAfterLast('/')
        return when {
            name.endsWith(".versions.toml") || name.endsWith(".lockfile") || name == "verification-metadata.xml" ->
                Hit(FullRunRule.DEPENDENCY_CHANGE)
            name in TOOLCHAIN_NAMES || TOOLCHAIN_PATHS.any { path == it || path.endsWith("/$it") } ->
                Hit(FullRunRule.TOOLCHAIN_CHANGE)
            side.kind == FileKind.BUILD_LOGIC -> when (reach.buildLogic(side)) {
                LogicVerdict.NotApplied -> null
                LogicVerdict.Applied -> Hit(FullRunRule.BUILD_LOGIC, perTask = true)
                is LogicVerdict.Unresolved -> when (val script = reach.scripts(path)) {
                    ScriptReach.Unreached -> null
                    is ScriptReach.Full -> Hit(FullRunRule.BUILD_LOGIC, script.perTask, script.detail.takeIf { it.isNotEmpty() })
                }
            }
            side.kind == FileKind.RESOURCE && side.resourcePath.isNullOrEmpty() -> Hit(FullRunRule.RESOURCE_CHANGE)
            side.kind == FileKind.OTHER && reach.dataFiles && DataFiles.isNarrowed(side) ->
                if (reach.dataNamed(path)) Hit(FullRunRule.UNKNOWN_FILE_TYPE, perTask = true) else null
            side.kind == FileKind.OTHER &&
                (name.substringAfterLast('.', "") in SOURCE_EXTENSIONS || DataFiles.inSourceTree(path)) ->
                Hit(FullRunRule.UNKNOWN_FILE_TYPE)
            else -> null
        }
    }

    /** Whether the classes of a changed source file cannot start a graph walk, judged like the seed mapping does. */
    private fun unmapped(file: ChangedFile): Boolean {
        val before = file.before?.takeIf { it.kind == FileKind.SOURCE }
        val after = file.after?.takeIf { it.kind == FileKind.SOURCE }
        val sides = if (before != null && after != null && !before.classesResolved && after.classesResolved) {
            listOf(after)
        } else {
            listOfNotNull(before, after)
        }
        return sides.isEmpty() || sides.any { !it.classesResolved || it.classes.isEmpty() }
    }
}
