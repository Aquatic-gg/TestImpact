package gg.aquatic.testimpact.incremental

import java.nio.file.Path

/** Starts the nested build in [dir] with [arguments] and returns its exit code. */
internal fun interface BaselineLaunch {
    fun launch(dir: Path, arguments: List<String>): Int
}
