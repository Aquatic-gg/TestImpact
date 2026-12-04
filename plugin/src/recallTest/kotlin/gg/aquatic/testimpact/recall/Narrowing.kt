package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path

/**
 * A narrowing of the result cache that only recall can vouch for: [test] is the class the narrowing must make reusable, [testFile]
 * its source and [target] the file it reads by name, so a mutant of [target] must break [test] and move its key. A narrowing whose
 * test the primed tree does not reuse proves nothing, and the harness says so. The corpus proves that the test is reused at
 * the start; that the target's bytes are part of its key is proven by the unit test of the closure keys, as the corpus class
 * also references the target directly. A service loader is not a narrowing: its providers are not part of the key.
 */
internal data class Narrowing(val label: String, val test: String, val testFile: String, val target: String) {

    /** Whether the project holds either file; a project with neither is not the corpus and has no such narrowing to check. */
    fun appliesTo(project: Path): Boolean = Files.exists(project.resolve(testFile)) || Files.exists(project.resolve(target))

    companion object {
        /** The narrowings of the recall corpus. */
        val CORPUS: List<Narrowing> = listOf(
            Narrowing(
                "constant class-by-name lookup", "core.ConstLookupTest",
                "core/src/test/kotlin/core/ConstLookupTest.kt", "core/src/main/kotlin/named/Target.kt",
            ),
        )
    }
}
