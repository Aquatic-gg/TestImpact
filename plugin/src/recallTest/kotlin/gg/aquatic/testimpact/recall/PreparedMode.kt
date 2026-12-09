package gg.aquatic.testimpact.recall

import java.nio.file.Path

/**
 * A [HarnessMode] made ready for one harness run. [enter] puts the project in the state every selecting build of the mode starts
 * from, [exit] puts it back and runs even when the build threw, so a mode never leaves its edits or snapshots to the next one.
 */
internal interface PreparedMode : AutoCloseable {
    /** Why the mode cannot be measured, null when it is ready; a mode with a fault measures nothing and fails the gate. */
    val fault: String?

    /** Whether [mutant] lies in the file this mode's [enter] edits, so the edit and the mutant are one changed file. */
    fun touches(mutant: Mutant): Boolean

    /** The checkout the mutant is applied in and the selecting builds run in, null for the project the harness measures. */
    val root: Path? get() = null

    /** The builds of [root], null for those of the harness. */
    val builds: BuildRuns? get() = null

    /** Why what a task printed breaks a promise only this prepared state can make (the commit of its baseline), or null. */
    fun expect(line: IncrementalLine): String? = null

    /** The `resultCacheTrust` entries every build of a [HarnessMode.resultCache] mode passes; empty for the others. */
    val trust: List<String> get() = emptyList()

    /** The file each key-input edit of a [HarnessMode.resultCache] mode changes once the mode is ready; empty for the others. */
    val keyInputs: Map<KeyInputEdit, String> get() = emptyMap()

    /** One reason line per edit the mode could not place; a skipped edit is no fault. */
    fun skips(): List<String> = emptyList()

    /**
     * Why no sampled mutant reusing a class is no fault of the harness, or null when nothing explains it; a mode whose every
     * key-input edit was skipped, on a primed tree that did reuse classes, has no mutant whose key could be tested.
     */
    fun emptyCacheCheckSkip(): String? = null

    fun enter()

    fun exit()

    /** What the state of the mode failed to show for [mutant], whose full run broke [broken]; one `<id>: harness fault, ...` each. */
    fun faults(mutant: Mutant, broken: Set<String>): List<String> = emptyList()

    /** What the state of the mode failed to show over all measured mutants; one `harness fault, ...` each. */
    fun unchecked(): List<String> = emptyList()

    /** Releases what [HarnessMode.prepare] created, such as a second work tree. */
    override fun close()

    companion object {
        /** A mode that changes nothing before its builds. */
        val NONE: PreparedMode = object : PreparedMode {
            override val fault: String? = null
            override fun touches(mutant: Mutant): Boolean = false
            override fun enter() {}
            override fun exit() {}
            override fun close() {}
        }
    }
}
