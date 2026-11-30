package gg.aquatic.testimpact.graph.internal

/** Derives a binary class name from the relative path of a class entry. */
internal object ClassEntryName {
    private const val CLASS_SUFFIX = ".class"
    private const val MODULE_INFO = "module-info.class"
    private const val VERSIONS_PREFIX = "META-INF/versions/"

    /** Null for a path that is not a plain class entry: `module-info.class`, multi-release entries, an empty name. */
    fun of(relativePath: String): String? {
        if (!relativePath.endsWith(CLASS_SUFFIX)) return null
        if (relativePath == MODULE_INFO || relativePath.startsWith(VERSIONS_PREFIX)) return null
        val base = relativePath.removeSuffix(CLASS_SUFFIX)
        if (base.isEmpty() || base.startsWith("/") || base.endsWith("/") || base.contains("//")) return null
        return base.replace('/', '.')
    }
}
