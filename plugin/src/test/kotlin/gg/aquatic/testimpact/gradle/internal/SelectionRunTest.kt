package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.fallback.BuildScriptReach
import gg.aquatic.testimpact.fallback.TaskRoots
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SelectionRunTest {
    private val main = setOf(File("build/classes/main"))
    private val test = setOf(File("build/classes/test"))
    private val functional = setOf(File("build/classes/functionalTest"))
    private val sets = listOf(
        main to setOf(File("src/main/java")),
        test to setOf(File("src/test/java")),
        functional to setOf(File("src/functionalTest/java")),
    )

    @Test
    fun `only the source sets whose classes the task runs against are own`() {
        val own = SelectionRun.ownSources(sets, test + main)
        assertEquals(listOf(File("src/main/java"), File("src/test/java")), own)
    }

    @Test
    fun `the functional source set is own for its own task only`() {
        assertEquals(listOf(File("src/functionalTest/java")), SelectionRun.ownSources(sets, functional))
    }

    @Test
    fun `no class output on the path leaves no own root`() {
        assertEquals(emptyList(), SelectionRun.ownSources(sets, emptySet()))
    }

    private val above = listOf(File("modules"))
    private val modules = listOf(File("modules/b"))
    private val depended = listOf(File("c"))

    @Test
    fun `the project roots join the projects above, on the class path and depended on`() {
        assertEquals(listOf(File("modules"), File("modules/b"), File("c")), SelectionRun.projectRoots(above, modules, depended))
        assertEquals(emptyList(), SelectionRun.projectRoots(emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun `one unknown input of the project roots leaves them unknown and the module script wide`() {
        val unknown = listOf(
            SelectionRun.projectRoots(null, modules, depended),
            SelectionRun.projectRoots(above, null, depended),
            SelectionRun.projectRoots(above, modules, null),
        )
        val reach = { path: String, task: TaskRoots -> BuildScriptReach.reaches(path, "x = 1", task, setOf("d", "modules/b")) { emptyList() } }
        for (roots in unknown) {
            assertNull(roots)
            val task = TaskRoots("", "a", roots = { roots?.map(File::invariantSeparatorsPath) })
            assertEquals(BuildScriptReach.Reach.CROSS_PROJECT, reach("d/build.gradle.kts", task))
            val everyModule = TaskRoots("", "a", readsEveryModule = { true }, roots = { roots?.map(File::invariantSeparatorsPath) })
            assertEquals(BuildScriptReach.Reach.REACHED, reach("d/build.gradle.kts", everyModule))
        }
        val known = TaskRoots("", "a", roots = { SelectionRun.projectRoots(above, modules, depended)?.map(File::invariantSeparatorsPath) })
        assertEquals(BuildScriptReach.Reach.REACHED, reach("modules/b/build.gradle.kts", known))
        assertEquals(BuildScriptReach.Reach.NOT_REACHED, reach("d/build.gradle.kts", known))
    }
}
