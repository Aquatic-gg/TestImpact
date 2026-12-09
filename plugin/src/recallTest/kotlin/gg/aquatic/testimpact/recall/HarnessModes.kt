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
    val runnable: List<HarnessMode> =
        listOf(GitDiffMode) + IncrementalScenario.entries.map(::IncrementalMode) + ResultCacheMode + BaselineMode

    val planned: List<PlannedMode> = emptyList()

    /** The selection modes none of [modes] measures; the build fails while this is not empty. */
    fun uncovered(modes: List<HarnessMode> = runnable): Set<SelectionMode> =
        SelectionMode.entries.toSet() - modes.map { it.selection }.toSet()

    /** The file the scenarios' prior edit changes: that of the first planned mutant in code, null when there is none. */
    fun priorFile(planned: List<Mutant>): String? = planned.firstOrNull { PriorEdit.supports(it.path) }?.path

    /**
     * The file of the first planned constant mutant in a Kotlin file of [project] that can take the [ClockedConstant] and whose
     * mutant sits at or above the inserted line, so it survives the edit; null when none does.
     */
    fun constantFile(project: Path, planned: List<Mutant>): String? = constantCandidates(project, planned).firstOrNull()

    private fun constantCandidates(project: Path, planned: List<Mutant>): List<String> {
        val lines = HashMap<String, Int?>()
        return planned.filter {
            if (it.kind != MutantKind.CHANGE_CONSTANT || !it.path.endsWith(".kt")) return@filter false
            val line = lines.getOrPut(it.path) { KeyInputEdit.CONSTANT.insertionLine(project.resolve(it.path)) }
            line != null && it.line <= line
        }.map { it.path }.distinct()
    }

    /**
     * The files each [KeyInputEdit] of [project] may change, in plan order: for [KeyInputEdit.CONSTANT] every Kotlin file that
     * passes [constantFile]; for [KeyInputEdit.DURATION] and [KeyInputEdit.TRUSTED] every production Kotlin file that
     * [ClassProperty] can edit, that has a planned mutant above the inserted line and whose class is no service provider of its
     * module and is not spelled as a string literal in a Kotlin or Java source of [project]. A test reaches a provider only
     * through the service loader and a class named in a string only through reflection by name (`Class.forName("a.B")`). The
     * cache refuses a service loader and a lookup the class does not prove constant, and no trust lifts that; the filter cannot
     * tell a constant lookup from those, so it keeps every spelled-out class out. Which candidate each edit takes is decided by
     * [ResultCachePreparation], once it knows what the primed tree reuses. An edit without a candidate is left out.
     */
    fun keyInputCandidates(project: Path, planned: List<Mutant>): Map<KeyInputEdit, List<String>> {
        val constants = constantCandidates(project, planned)
        val spelled = lazy { spelledNames(project) }
        val classes = planned.groupBy { it.path }.filter { (path, mutants) ->
            path.endsWith(".kt") && "/src/main/" in "/$path" && editable(project, path, mutants, spelled)
        }.keys.toList()
        return buildMap {
            if (constants.isNotEmpty()) put(KeyInputEdit.CONSTANT, constants)
            if (classes.isNotEmpty()) {
                put(KeyInputEdit.DURATION, classes)
                put(KeyInputEdit.TRUSTED, classes)
            }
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
