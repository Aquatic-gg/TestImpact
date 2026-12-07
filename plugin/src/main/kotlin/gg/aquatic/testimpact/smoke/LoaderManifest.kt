package gg.aquatic.testimpact.smoke

import java.io.IOException
import java.nio.file.Path

/**
 * The entry point of a Waves loader manifest, `META-INF/waves/loader-manifest.txt` of a plugin jar: UTF-8, one
 * directive per line, `#` comments, first the header `waves-loader-manifest <version>`. The file is read like the
 * loader reads it, strictly: an unknown version or directive, a directive with the wrong number of values, a second
 * entry point, `export` before version 2 or `isolated` before version 3 make it unreadable, and an unreadable manifest
 * names no entry point, so nothing is handed over to a class of the nested jar because of it.
 */
internal object LoaderManifest {
    const val PATH = "META-INF/waves/loader-manifest.txt"
    private const val HEADER = "waves-loader-manifest"
    private const val NEWEST = 3
    private val WHITESPACE = Regex("[ \t]+")
    private val CLASS_NAME = Regex("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*")

    /** The values each directive takes, and the first manifest version that has it. */
    private val DIRECTIVES = mapOf(
        "entrypoint" to (1 to 1),
        "implementation" to (1 to 1),
        "repository" to (1 to 1),
        "relocate" to (2 to 1),
        "artifact" to (4 to 1),
        "export" to (1 to 2),
        "isolated" to (5 to 3),
    )

    /** The entry point class the manifest of [element] names, or null when there is none or it cannot be trusted. */
    fun entrypoint(element: Path): String? {
        val bytes = try {
            SmokeRoots.load(element, PATH)
        } catch (_: IOException) {
            return null
        } ?: return null
        if (bytes.size > SmokeRoots.MAX_DESCRIPTOR_BYTES) return null
        return entrypointOf(SmokeRoots.decode(bytes) ?: return null)
    }

    fun entrypointOf(text: String): String? {
        var version = 0
        var entrypoint: String? = null
        for (raw in text.split(Regex("\r?\n"))) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val tokens = line.split(WHITESPACE)
            if (version == 0) {
                if (tokens.size != 2 || tokens[0] != HEADER) return null
                version = tokens[1].toIntOrNull()?.takeIf { it in 1..NEWEST } ?: return null
                continue
            }
            val (values, since) = DIRECTIVES[tokens[0]] ?: return null
            if (tokens.size != values + 1 || version < since) return null
            if (tokens[0] != "entrypoint") continue
            if (entrypoint != null || !CLASS_NAME.matches(tokens[1])) return null
            entrypoint = tokens[1]
        }
        return entrypoint
    }
}
