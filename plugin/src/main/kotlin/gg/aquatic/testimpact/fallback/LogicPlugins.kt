package gg.aquatic.testimpact.fallback

/**
 * Maps a changed file of a logic build to the ids of the precompiled script plugins it defines. Only a script at
 * `<root>/<project>/src/main/kotlin/<any directory>/<name>.gradle.kts` or `<root>/<project>/src/main/groovy/<name>.gradle` is
 * narrowable, where `<project>` is zero or more directories (a nested logic project such as `build-logic/convention`), none
 * named `src`. The path shape is enough: the id of a compiled script does not depend on where it sits, a script no project
 * compiles has no effect, and an id no plugin descriptor names stays unresolved. Everything else, and every file whose text
 * cannot be judged, has no ids (null) and stays a full run.
 */
internal object LogicPlugins {
    private const val KOTLIN = "kotlin"
    private const val GROOVY = "groovy"
    private const val KOTLIN_SUFFIX = ".gradle.kts"
    private const val GROOVY_SUFFIX = ".gradle"
    private val NOT_PLUGINS = setOf("settings", "init")
    private val PACKAGE = Regex("""(?m)^[ \t]*package[ \t]+([^\s;]+)""")
    private val IDENTIFIER = Regex("""[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)*""")

    /**
     * @param path repo-relative path of the changed file.
     * @param beforeText text of the file at the base, null when it cannot be read there.
     * @param afterText text of the file at HEAD, null when it cannot be read there.
     * @param logicRoots repo-relative directories of the logic builds, see [LogicSources.roots].
     * @return the plugin ids the file can have on either side, null when the file is not a precompiled script plugin
     * or a side cannot be read.
     */
    fun idsOf(path: String, beforeText: String?, afterText: String?, logicRoots: List<String>): Set<String>? {
        if (beforeText == null || afterText == null) return null
        val language = logicRoots.firstNotNullOfOrNull { root -> sourceLanguage(path, root) } ?: return null
        val kotlin = language == KOTLIN
        if (!path.endsWith(if (kotlin) KOTLIN_SUFFIX else GROOVY_SUFFIX)) return null
        val name = path.substringAfterLast('/').removeSuffix(if (kotlin) KOTLIN_SUFFIX else GROOVY_SUFFIX)
        if (name.isEmpty() || name in NOT_PLUGINS || name.endsWith(".settings") || name.endsWith(".init")) return null
        if (!kotlin) return setOf(name)
        val ids = HashSet<String>()
        for (text in listOf(beforeText, afterText)) ids += kotlinId(name, text) ?: return null
        return ids
    }

    /**
     * The source language of [path] below [root], null when it is not a candidate script location. The directories
     * between the root and `src/main` (a nested logic project) must hold no `src` segment, so the first `src` decides.
     */
    private fun sourceLanguage(path: String, root: String): String? {
        if (!path.startsWith("$root/")) return null
        val segments = path.substring(root.length + 1).split('/')
        val src = segments.indexOf("src")
        if (src < 0 || src + 3 >= segments.size || segments[src + 1] != "main") return null
        val rest = segments.size - (src + 3)
        return when (segments[src + 2]) {
            KOTLIN -> KOTLIN
            GROOVY -> if (rest == 1) GROOVY else null
            else -> null
        }
    }

    private fun kotlinId(name: String, text: String): String? {
        val declared = PACKAGE.find(text)?.groupValues?.get(1) ?: return name
        return if (IDENTIFIER.matches(declared)) "$declared.$name" else null
    }
}
