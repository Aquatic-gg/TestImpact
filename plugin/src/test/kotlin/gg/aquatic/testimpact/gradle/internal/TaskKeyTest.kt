package gg.aquatic.testimpact.gradle.internal

import org.gradle.api.tasks.testing.Test
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.assertEquals

class TaskKeyTest {
    @kotlin.test.Test
    fun `the key joins the build tree path and the task name`() {
        assertEquals(":test", TaskKey.of(":", "test"))
        assertEquals(":app:test", TaskKey.of(":app", "test"))
        assertEquals(":incl:test", TaskKey.of(":incl", "test"))
        assertEquals(":incl:lib:test", TaskKey.of(":incl:lib", "test"))
    }

    @kotlin.test.Test
    fun `in a single build the key equals the task path`() {
        val root = ProjectBuilder.builder().build()
        val child = ProjectBuilder.builder().withName("app").withParent(root).build()

        val rootTest = root.tasks.register("test", Test::class.java).get()
        val childTest = child.tasks.register("test", Test::class.java).get()

        assertEquals(rootTest.path, TaskKey.of(root.buildTreePath, rootTest.name))
        assertEquals(childTest.path, TaskKey.of(child.buildTreePath, childTest.name))
    }
}
