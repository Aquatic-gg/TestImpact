package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.gradle.internal.TestTaskWiring
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TestImpactExtensionTest {

    @Test
    fun `the extension is registered as testImpact`() {
        val project = ProjectBuilder.builder().build()

        project.pluginManager.apply("gg.aquatic.testimpact")

        assertNotNull(project.extensions.findByType(TestImpactExtension::class.java))
        assertNotNull(project.extensions.findByName("testImpact"))
    }

    @Test
    fun `both properties are empty by default`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")

        val extension = project.extensions.getByType(TestImpactExtension::class.java)

        assertTrue(extension.dynamicPackages.get().isEmpty())
        assertTrue(extension.alwaysRun.get().isEmpty())
    }

    @Test
    fun `incremental is off by default and set by the block`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")
        val extension = project.extensions.getByType(TestImpactExtension::class.java)

        assertFalse(TestTaskWiring.incremental(project, extension))
        extension.incremental.set(true)

        assertTrue(TestTaskWiring.incremental(project, extension))
    }

    @Test
    fun `resultCache is off by default and set by the block`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")
        val extension = project.extensions.getByType(TestImpactExtension::class.java)

        assertFalse(TestTaskWiring.resultCache(project, extension))
        extension.resultCache.set(true)

        assertTrue(TestTaskWiring.resultCache(project, extension))
    }

    @Test
    fun `resultCacheTrust is empty by default and resolved by the wiring`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")
        val extension = project.extensions.getByType(TestImpactExtension::class.java)

        assertTrue(extension.resultCacheTrust.get().isEmpty())
        assertEquals(emptyList(), TestTaskWiring.resultCacheTrust(project, extension))
        extension.resultCacheTrust.addAll("random", "clock")

        assertEquals(listOf("clock", "random"), TestTaskWiring.resultCacheTrust(project, extension))
    }

    @Test
    fun `the quick phase stops at the first failure by default and the block can turn it off`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")
        val extension = project.extensions.getByType(TestImpactExtension::class.java)

        assertTrue(extension.quickFailFast.get())
        extension.quickFailFast.set(false)

        assertFalse(extension.quickFailFast.get())
    }

    @Test
    fun `autoForks is off by default and set by the block`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")
        val extension = project.extensions.getByType(TestImpactExtension::class.java)

        assertEquals(false, extension.autoForks.orNull)
        assertFalse(TestTaskWiring.autoForks(project, extension))
        extension.autoForks.set(true)

        assertTrue(TestTaskWiring.autoForks(project, extension))
    }

    @Test
    fun `order is off by default and set by the block`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")
        val extension = project.extensions.getByType(TestImpactExtension::class.java)

        assertEquals(false, extension.order.orNull)
        assertFalse(TestTaskWiring.order(project, extension))
        extension.order.set(true)

        assertTrue(TestTaskWiring.order(project, extension))
    }

    @Test
    fun `values set on the properties are read back`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")
        val extension = project.extensions.getByType(TestImpactExtension::class.java)

        extension.dynamicPackages.add("com.example.plugins")
        extension.alwaysRun.addAll("*SmokeTest", "com.example.Slow")

        assertEquals(setOf("com.example.plugins"), extension.dynamicPackages.get())
        assertEquals(setOf("*SmokeTest", "com.example.Slow"), extension.alwaysRun.get())
    }
}
