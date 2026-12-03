package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Every harness mode and the plugin selection modes still waiting for one. */
internal object HarnessModes {
    val runnable: List<HarnessMode> = listOf(GitDiffMode) + IncrementalScenario.entries.map(::IncrementalMode) + ResultCacheMode

    val planned: List<PlannedMode> = listOf(
        PlannedMode(
            "BASELINE", "TIA-36",
            "changes the baseline snapshot depends on: a file it covers, a file it does not, a stale baseline, a baseline of another base",
        ),
    )

    /** The selection modes none of [modes] measures; the build fails while this is not empty. */
    fun uncovered(modes: List<HarnessMode> = runnable): Set<SelectionMode> =
        SelectionMode.entries.toSet() - modes.map { it.selection }.toSet()

    /** The file the scenarios' prior edit changes: that of the first planned mutant in code, null when there is none. */
    fun priorFile(planned: List<Mutant>): String? = planned.firstOrNull { PriorEdit.supports(it.path) }?.path

    /**
     * The file of the first planned constant mutant in a Kotlin file of [project] that can take the [ClockedConstant] and whose
     * mutant sits at or above the inserted line, so it survives the edit; null when none does.
     */
    fun constantFile(project: Path, planned: List<Mutant>): String? = planned.firstOrNull {
        if (it.kind != MutantKind.CHANGE_CONSTANT || !it.path.endsWith(".kt")) return@firstOrNull false
        val line = KeyInputEdit.CONSTANT.insertionLine(project.resolve(it.path))
        line != null && it.line <= line
    }?.path

    /**
     * The file each [KeyInputEdit] of [project] changes: the [constantFile], then the first two other production Kotlin files,
     * in plan order, that [ClassProperty] can edit, that have a planned mutant above the inserted line and whose class is no
     * service provider of its module and is not spelled as a string literal in a Kotlin or Java source of [project], for
     * [KeyInputEdit.DURATION] and [KeyInputEdit.TRUSTED]. A test reaches a provider only through the service loader and a
     * class named in a string only through reflection by name (`Class.forName("a.B")`); the cache refuses both and no trust
     * lifts that, so the mutants of such a class could never show a reused class. An edit without a file is left out.
     */
    fun keyInputs(project: Path, planned: List<Mutant>): Map<KeyInputEdit, String> {
        val constant = constantFile(project, planned)
        val spelled = lazy { spelledNames(project) }
        val classes = planned.groupBy { it.path }.filter { (path, mutants) ->
            path != constant && path.endsWith(".kt") && "/src/main/" in "/$path" && editable(project, path, mutants, spelled)
        }.keys.take(2)
        return buildMap {
            constant?.let { put(KeyInputEdit.CONSTANT, it) }
            classes.getOrNull(0)?.let { put(KeyInputEdit.DURATION, it) }
            classes.getOrNull(1)?.let { put(KeyInputEdit.TRUSTED, it) }
        }
    }

    private fun editable(project: Path, path: String, mutants: List<Mutant>, spelled: Lazy<Set<String>>): Boolean {
        val file = project.resolve(path)
        val line = KeyInputEdit.DURATION.insertionLine(file) ?: return false
        if (mutants.none { it.line <= line }) return false
        val name = KeyInputEdit.className(file) ?: return false
        if (name in spelled.value) return false
        val module = "/$path".substringBefore("/src/main/").trimStart('/')
        val services = project.resolve(module).resolve("src/main/resources/META-INF/services")
        if (!Files.isDirectory(services)) return true
        return Files.list(services).use { files ->
            files.noneMatch { service ->
                Files.isRegularFile(service) && Files.readAllLines(service, StandardCharsets.ISO_8859_1).any { it.substringBefore('#').trim() == name }
            }
        }
    }

    /** Every dotted name a Kotlin or Java source of [project] holds as a whole string literal; build output is skipped. */
    private fun spelledNames(project: Path): Set<String> {
        val names = HashSet<String>()
        Files.walkFileTree(project, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                if (dir != project && dir.fileName.toString() in SKIPPED) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val name = file.fileName.toString()
                if (name.endsWith(".kt") || name.endsWith(".java")) {
                    val text = String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)
                    QUALIFIED_LITERAL.findAll(text).mapTo(names) { it.groupValues[1] }
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
        return names
    }

    private val QUALIFIED_LITERAL = Regex(""""([A-Za-z_][\w$]*(?:\.[A-Za-z_][\w$]*)+)"""")
    private val SKIPPED = setOf(".git", ".gradle", "build", "node_modules", "out", ".idea")
}
