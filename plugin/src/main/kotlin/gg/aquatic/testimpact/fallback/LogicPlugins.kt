package gg.aquatic.testimpact.fallback

/**
 * Maps a changed file of a logic build to the ids of the precompiled script plugins it defines. Only a script at
 * `<root>/src/main/kotlin/<any directory>/<name>.gradle.kts` or `<root>/src/main/groovy/<name>.gradle` is narrowable; everything
 * else, and every file whose text cannot be judged, has no ids (null) and stays a full run.
 */
internal object LogicPlugins {
    private const val KOTLIN_SOURCES = "src/main/kotlin/"
    private const val GROOVY_SOURCES = "src/main/groovy/"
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
        val kotlin = logicRoots.any { path.startsWith("$it/$KOTLIN_SOURCES") } && path.endsWith(KOTLIN_SUFFIX)
        val groovy = !kotlin && logicRoots.any { root ->
            path.startsWith("$root/$GROOVY_SOURCES") && '/' !in path.removePrefix("$root/$GROOVY_SOURCES")
        } && path.endsWith(GROOVY_SUFFIX)
        if (!kotlin && !groovy) return null
        val name = path.substringAfterLast('/').removeSuffix(if (kotlin) KOTLIN_SUFFIX else GROOVY_SUFFIX)
        if (name.isEmpty() || name in NOT_PLUGINS || name.endsWith(".settings") || name.endsWith(".init")) return null
        if (!kotlin) return setOf(name)
        val ids = HashSet<String>()
        for (text in listOf(beforeText, afterText)) ids += kotlinId(name, text) ?: return null
        return ids
    }

    private fun kotlinId(name: String, text: String): String? {
        val declared = PACKAGE.find(text)?.groupValues?.get(1) ?: return name
        return if (IDENTIFIER.matches(declared)) "$declared.$name" else null
    }
}
