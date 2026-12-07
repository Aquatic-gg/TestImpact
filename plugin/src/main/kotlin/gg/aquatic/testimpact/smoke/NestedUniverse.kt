package gg.aquatic.testimpact.smoke

import java.nio.file.Path

/**
 * The smoke universe with the nested implementation jars of its plugin jars expanded beside them.
 *
 * @property elements every element of the universe in its order, each jar followed by the jar nested in it.
 * @property nestedIn the expanded nested jar to the jar that holds it.
 * @property problems one sentence per nested jar that could not be expanded; any of them makes the reach unknown.
 */
internal class NestedUniverse(
    val elements: List<Path>,
    val nestedIn: Map<Path, Path>,
    val problems: List<String>,
)
