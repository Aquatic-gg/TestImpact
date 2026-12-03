package gg.aquatic.testimpact.recall

/**
 * A [HarnessMode] made ready for one harness run. [enter] puts the project in the state every selecting build of the mode starts
 * from, [exit] puts it back and runs even when the build threw, so a mode never leaves its edits or snapshots to the next one.
 */
internal interface PreparedMode : AutoCloseable {
    /** Why the mode cannot be measured, null when it is ready; a mode with a fault measures nothing and fails the gate. */
    val fault: String?

    /** Whether [mutant] lies in the file this mode's [enter] edits, so the edit and the mutant are one changed file. */
    fun touches(mutant: Mutant): Boolean

    fun enter()

    fun exit()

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
