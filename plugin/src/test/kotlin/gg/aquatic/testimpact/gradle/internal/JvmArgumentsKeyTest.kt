package gg.aquatic.testimpact.gradle.internal

import org.gradle.api.tasks.testing.Test as GradleTest
import org.gradle.process.CommandLineArgumentProvider
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class JvmArgumentsKeyTest {

    @TempDir
    lateinit var temp: Path

    private fun testTask(): GradleTest {
        val project = ProjectBuilder.builder().withProjectDir(temp.resolve("p").also(Files::createDirectories).toFile()).build()
        return project.tasks.register("test", GradleTest::class.java).get()
    }

    @Test
    fun `the arguments of a provider are part of the key`() {
        val test = testTask()
        test.jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dtables.dir=src/test/tables") })

        assertContains(TestTaskWiring.jvmArguments(test), "-Dtables.dir=src/test/tables")
    }

    @Test
    fun `a provider that throws does not fail the key and no stored result matches it`() {
        val test = testTask()
        test.jvmArgumentProviders.add(CommandLineArgumentProvider { throw IllegalStateException("not yet") })

        val first = TestTaskWiring.jvmArguments(test)
        val second = TestTaskWiring.jvmArguments(test)

        assertTrue(first.isNotEmpty())
        assertNotEquals(first, second)
    }
}
