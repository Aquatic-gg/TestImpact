package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaskReachTest {

    private val side = FileSnapshot("build-logic/src/main/groovy/conv.x.gradle", FileKind.BUILD_LOGIC)

    private fun reach(verdict: LogicVerdict, script: ScriptReach?) =
        TaskReach(false, buildLogic = { verdict }, scripts = script?.let { s -> { _: String -> s } })

    private val full = ScriptReach.Full("reached", perTask = true)

    @Test
    fun `a plugin the task does not apply is cleared whatever the module script says`() {
        assertTrue(reach(LogicVerdict.NotApplied, null).cleared(side))
        assertTrue(reach(LogicVerdict.NotApplied, ScriptReach.Unreached).cleared(side))
        assertTrue(reach(LogicVerdict.NotApplied, full).cleared(side))
    }

    @Test
    fun `a plugin the task applies is never cleared, even when the module script is not reached`() {
        assertFalse(reach(LogicVerdict.Applied, null).cleared(side))
        assertFalse(reach(LogicVerdict.Applied, ScriptReach.Unreached).cleared(side))
        assertFalse(reach(LogicVerdict.Applied, full).cleared(side))
    }

    @Test
    fun `an unresolved plugin is cleared only when the module script is not reached`() {
        val unresolved = LogicVerdict.Unresolved("why")
        assertTrue(reach(unresolved, ScriptReach.Unreached).cleared(side))
        assertFalse(reach(unresolved, full).cleared(side))
        assertFalse(reach(unresolved, null).cleared(side))
    }
}
