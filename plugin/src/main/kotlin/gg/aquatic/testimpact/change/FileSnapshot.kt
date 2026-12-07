package gg.aquatic.testimpact.change

/**
 * One side of a changed file.
 *
 * @property path repo-relative path with `/` separators.
 * @property classes top-level binary class names declared by a source file, sorted. A nested class `N$...` belongs to `N`.
 * @property resourcePath path relative to its resource root, set for resources only.
 * @property classesResolved false when the declared classes could not be determined reliably.
 * @property classesCompiled false when a class of a source file outside the project's own source roots is not on the
 * class path of the task; the selector then checks the file against the task's class graph. Always true on the base
 * side, which is never verified.
 * @property inSourceRoot true for a file that is neither source nor resource but lies under a configured source folder
 * of the projects (a flat `srcDir("src")`, a custom `srcDir`, `src/test/java`): a library such as ApprovalTests builds
 * the path of a file stored beside the test code at run time, so its full-run rule is never narrowed.
 */
internal data class FileSnapshot(
    val path: String,
    val kind: FileKind,
    val classes: List<String> = emptyList(),
    val resourcePath: String? = null,
    val classesResolved: Boolean = true,
    val classesCompiled: Boolean = true,
    val inSourceRoot: Boolean = false,
)
