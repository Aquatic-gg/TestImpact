package gg.aquatic.testimpact.recall

/** One single-line change of a project file; [path] is relative to the project and always uses `/`. */
internal data class Mutant(
    val kind: MutantKind,
    val path: String,
    val line: Int,
    val scenario: String = NO_SCENARIO,
) {
    init {
        require(line >= 1) { "Mutant line is 1-based, got $line" }
        require('\\' !in path) { "Mutant path must use '/', got $path" }
    }

    val id: String = "$path:$line:$kind"

    companion object {
        const val NO_SCENARIO = "-"
    }
}
