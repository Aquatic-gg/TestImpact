package gg.aquatic.testimpact.gradle.internal

import java.io.IOException
import java.nio.file.Path

/** One spelling of a path, so a directory that git and Gradle name differently (a symbolic link) still compares equal. */
internal object CanonicalPath {
    /** The real path, or the normalized absolute path when it cannot be resolved. */
    fun of(path: Path): Path = try {
        path.toRealPath()
    } catch (_: IOException) {
        path.toAbsolutePath().normalize()
    }
}
