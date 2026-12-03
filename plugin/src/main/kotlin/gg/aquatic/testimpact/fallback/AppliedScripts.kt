package gg.aquatic.testimpact.fallback

/**
 * The scripts a build script pulls in with `apply(from = ..)`, Groovy `apply from: ..` or `apply { from(..) }`: their
 * text runs as part of the applying project, so it is judged like that project's own script. Only a target written as
 * a constant path is placed: a string, `file("..")` or `rootProject.file("..")`, optionally starting with the root or
 * the project directory. Every other target (a variable, a URL, a path built from pieces) is unknown, and the caller
 * assumes the worst. Pure text.
 */
internal object AppliedScripts {

    /** One applied script: [path] below the root directory of the build when [fromRoot], else below the applying project. */
    class Target(val path: String, val fromRoot: Boolean)

    private val APPLY = Regex("""\bapply\b(?:[^\n{};]*?|\s*\{[^{}]*?)\bfrom\b\s*[=:(]?\s*""")
    private val LITERAL = Regex("""(["'])([^"'\r\n]*)\1""")
    private val FILE = Regex("""(?:(rootProject)\s*\.\s*|project\s*\.\s*)?file\s*\(\s*(["'])([^"'\r\n]*)\2\s*\)""")
    private val ROOT_PREFIXES = listOf(
        "\$rootDir/", "\${rootDir}/", "\$rootProject.projectDir/", "\${rootProject.projectDir}/",
        "\$rootProject.rootDir/", "\${rootProject.rootDir}/",
    )
    private val PROJECT_PREFIXES = listOf("\$projectDir/", "\${projectDir}/", "\$project.projectDir/", "\${project.projectDir}/")
    private const val UNPLACED = "\$:\\"

    /** The targets [text] applies, one entry per `apply`; null for a target that cannot be placed. */
    fun of(text: String): List<Target?> = APPLY.findAll(text).map { target(text, it.range.last + 1) }.toList()

    /**
     * The repo-relative path of [target], null when it leaves the repository or lies below a project that is not
     * known.
     *
     * @param scriptDir repo-relative directory of the applying project, `""` for the top level, null when unknown.
     * @param rootDir repo-relative root directory of the build.
     */
    fun resolve(target: Target, scriptDir: String?, rootDir: String): String? {
        val base = (if (target.fromRoot) rootDir else scriptDir) ?: return null
        val segments = ArrayList<String>()
        for (segment in "$base/${target.path}".split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (segments.isEmpty()) return null else segments.removeAt(segments.size - 1)
                else -> segments += segment
            }
        }
        return segments.joinToString("/")
    }

    private fun target(text: String, at: Int): Target? {
        val file = FILE.matchAt(text, at)
        if (file != null) return placed(file.groupValues[3], fromRoot = file.groupValues[1].isNotEmpty())
        return LITERAL.matchAt(text, at)?.let { placed(it.groupValues[2], fromRoot = false) }
    }

    private fun placed(literal: String, fromRoot: Boolean): Target? {
        val root = ROOT_PREFIXES.firstOrNull(literal::startsWith)
        val project = PROJECT_PREFIXES.firstOrNull(literal::startsWith)
        val path = literal.removePrefix(root ?: project ?: "")
        if (path.isBlank() || path.startsWith("/") || path.any { it in UNPLACED }) return null
        return Target(path, fromRoot = root != null || (fromRoot && project == null))
    }
}
