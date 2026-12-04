package gg.aquatic.testimpact.select.gradle

import gg.aquatic.testimpact.select.Forced
import gg.aquatic.testimpact.select.Seed
import gg.aquatic.testimpact.select.SeedSet
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.SelectionUnknownReason
import gg.aquatic.testimpact.select.TestFrameworkKind
import gg.aquatic.testimpact.select.TestSelector
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.tasks.testing.Test
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TestTaskCaptureTest {

    @TempDir
    lateinit var dir: Path

    private fun project(): Project {
        val project = ProjectBuilder.builder().withProjectDir(dir.resolve("project").toFile().also { it.mkdirs() }).build()
        project.pluginManager.apply("java")
        return project
    }

    private fun testTask(project: Project): Test = project.tasks.named("test", Test::class.java).get()

    private fun capture(project: Project, test: Test) =
        TestTaskCapture.of(test, project.providers, project.objects, dir.resolve("gradle-home").toFile())

    @kotlin.test.Test
    fun `junit 4 is the default framework`() {
        val project = project()
        assertEquals(TestFrameworkKind.JUNIT4, capture(project, testTask(project)).framework.get())
    }

    @kotlin.test.Test
    fun `the framework is read late`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        test.useJUnitPlatform()
        assertEquals(TestFrameworkKind.JUNIT_PLATFORM, capture.framework.get())
    }

    @kotlin.test.Test
    fun `classpath and test class directories reassigned after the capture are read`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        val tests = Files.createDirectories(dir.resolve("classes/test"))
        val main = Files.createDirectories(dir.resolve("classes/main"))
        test.testClassesDirs = project.files(tests.toFile())
        test.classpath = project.files(tests.toFile())
        test.classpath += project.files(main.toFile())
        test.useJUnitPlatform()

        val input = capture.resolve()

        assertEquals(listOf(tests.toAbsolutePath().normalize()), input.testRoots)
        assertTrue(main.toAbsolutePath().normalize() in input.otherRoots)
    }

    @kotlin.test.Test
    fun `testng is recognised`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        test.useTestNG()
        assertEquals(TestFrameworkKind.TESTNG, capture.framework.get())
    }

    @kotlin.test.Test
    fun `the capture holds no project or task`() {
        val forbidden = listOf(Project::class.java, Task::class.java)
        val fields = TestTaskCapture::class.java.declaredFields
        assertTrue(fields.isNotEmpty())
        for (field in fields) {
            assertFalse(forbidden.any { it.isAssignableFrom(field.type) }, "field ${field.name} holds ${field.type}")
        }
    }

    @kotlin.test.Test
    fun `a project jar added inside the repository changes the classpath fingerprint`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        val before = assertNotNull(capture.fingerprints())
        test.classpath += project.files(dir.resolve("project/c/build/libs/c.jar").toFile())
        val withJar = assertNotNull(capture.fingerprints())
        assertNotEquals(before.classpath, withJar.classpath)
        assertEquals(before.config, withJar.config)
    }

    @kotlin.test.Test
    fun `a declared input inside the repository changes the classpath fingerprint`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        val before = assertNotNull(capture.fingerprints())
        test.inputs.files(project.files(dir.resolve("project/c/build/libs/c.jar").toFile()))
        assertNotEquals(before.classpath, assertNotNull(capture.fingerprints()).classpath)
    }

    @kotlin.test.Test
    fun `the order of the classpath entries changes the classpath fingerprint`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        val first = project.files(dir.resolve("project/c/build/libs/c.jar").toFile())
        val second = project.files(dir.resolve("lib-1.0.jar").toFile())
        val original = test.classpath
        test.classpath = original + first + second
        val forward = assertNotNull(capture.fingerprints())
        test.classpath = original + second + first
        assertNotEquals(forward.classpath, assertNotNull(capture.fingerprints()).classpath)
    }

    @kotlin.test.Test
    fun `a test class added below the test class directory keeps the classpath fingerprint`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        val classes = test.testClassesDirs.files.first().toPath()
        Files.createDirectories(classes.resolve("x"))
        Files.createFile(classes.resolve("x/FooTest.class"))
        val before = assertNotNull(capture.fingerprints())
        Files.createFile(classes.resolve("x/BarTest.class"))
        Files.createFile(classes.resolve("x/FooTest\$bar\$1.class"))
        assertTrue(classes.resolve("x/BarTest.class").toFile() in test.inputs.files.files, "the task inputs list the class file")
        assertEquals(before.classpath, assertNotNull(capture.fingerprints()).classpath)
    }

    @kotlin.test.Test
    fun `a file added below a classpath directory declared as input keeps the classpath fingerprint`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        val extra = Files.createDirectories(dir.resolve("project/extra/classes"))
        test.classpath += project.files(extra.toFile())
        test.inputs.files(project.fileTree(extra.toFile()))
        val before = assertNotNull(capture.fingerprints())
        Files.createFile(extra.resolve("Generated.class"))
        assertEquals(before.classpath, assertNotNull(capture.fingerprints()).classpath)
    }

    @kotlin.test.Test
    fun `a checkout in another directory with its own gradle home and local maven repository keeps the classpath fingerprint`() {
        fun fingerprint(checkout: String): String {
            val root = dir.resolve(checkout)
            val project = ProjectBuilder.builder().withProjectDir(root.resolve("project").toFile().also { it.mkdirs() }).build()
            project.pluginManager.apply("java")
            val test = testTask(project)
            val gradleHome = root.resolve("gradle-home").toFile()
            val mavenLocal = root.resolve("m2/repository").toFile()
            test.classpath += project.files(
                project.file("c/build/libs/c.jar"),
                File(gradleHome, "caches/modules-2/files-2.1/g/lib/1.0/abc/lib-1.0.jar"),
                File(mavenLocal, "g/snap/1.0-SNAPSHOT/snap-1.0-SNAPSHOT.jar"),
            )
            test.inputs.files(project.file("src/test/data"), File(gradleHome, "caches/data-1.0.jar"))
            val capture = TestTaskCapture.of(test, project.providers, project.objects, gradleHome, project.provider { mavenLocal })
            return assertNotNull(capture.fingerprints()).classpath
        }
        assertEquals(fingerprint("one"), fingerprint("two"))
    }

    @kotlin.test.Test
    fun `a classpath file outside the repository changes the classpath fingerprint`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        val before = assertNotNull(capture.fingerprints())

        val foreign = Files.createFile(dir.resolve("b-lib-1.0.jar"))
        test.classpath += project.files(foreign.toFile())
        val withForeign = assertNotNull(capture.fingerprints())
        assertNotEquals(before.classpath, withForeign.classpath)
        assertEquals(before.config, withForeign.config)

        test.classpath = test.classpath.minus(project.files(foreign.toFile())) + project.files(dir.resolve("b-lib-1.1.jar").toFile())
        assertNotEquals(withForeign.classpath, assertNotNull(capture.fingerprints()).classpath)
    }

    @kotlin.test.Test
    fun `a declared input outside the repository changes the classpath fingerprint`() {
        val project = project()
        val test = testTask(project)
        val capture = capture(project, test)
        val before = assertNotNull(capture.fingerprints())
        test.inputs.files(project.files(dir.resolve("b-config-1.0.jar").toFile()))
        assertNotEquals(before.classpath, assertNotNull(capture.fingerprints()).classpath)
    }

    @kotlin.test.Test
    fun `the fingerprints are those of the model`() {
        val project = project()
        val capture = capture(project, testTask(project))
        val model = assertNotNull(capture.model())
        val fingerprints = assertNotNull(capture.fingerprints())
        assertEquals(model.classpathFingerprint, fingerprints.classpath)
        assertEquals(model.configFingerprint, fingerprints.config)
    }

    @kotlin.test.Test
    fun `excluded roots include the gradle user home`() {
        val project = project()
        val capture = capture(project, testTask(project))
        assertTrue(dir.resolve("gradle-home").toFile() in capture.excludedRoots.get())
    }

    @kotlin.test.Test
    fun `resolve reads engines and global registrations`() {
        val project = project()
        val test = testTask(project)
        val tests = Files.createDirectories(dir.resolve("classes/test"))
        val main = Files.createDirectories(dir.resolve("classes/main"))
        val services = Files.createDirectories(main.resolve("META-INF/services"))
        Files.writeString(services.resolve("org.junit.platform.engine.TestEngine"), "x.FakeEngine\n")
        Files.writeString(services.resolve("org.junit.platform.launcher.TestExecutionListener"), "x.Listener\n")
        test.testClassesDirs = project.files(tests.toFile())
        test.classpath = project.files(tests.toFile(), main.toFile(), File(dir.toFile(), "absent.jar"))
        test.useJUnitPlatform()

        val input = capture(project, test).resolve()

        assertEquals(":test", input.taskPath)
        assertEquals(TestFrameworkKind.JUNIT_PLATFORM, input.framework)
        assertEquals(listOf(tests.toAbsolutePath().normalize()), input.testRoots)
        assertTrue(main.toAbsolutePath().normalize() in input.otherRoots)
        assertEquals(listOf("x.FakeEngine"), input.engines)
        assertEquals(setOf("x.Listener"), input.globalClasses)
    }

    @kotlin.test.Test
    fun `an unreadable classpath archive makes the capture overload unknown`() {
        val project = project()
        val test = testTask(project)
        val tests = Files.createDirectories(dir.resolve("classes/test"))
        val corrupt = dir.resolve("corrupt.jar")
        Files.writeString(corrupt, "not a zip")
        test.testClassesDirs = project.files(tests.toFile())
        test.classpath = project.files(tests.toFile(), corrupt.toFile())
        test.useJUnitPlatform()
        val seeds = SeedSet(listOf(Seed("change.kt", listOf("m.Core"), emptyList())))

        val result = TestSelector.select(capture(project, test), seeds)

        val unknown = assertIs<Selection.Unknown>(result)
        assertEquals(SelectionUnknownReason.ANALYSIS_ERROR, unknown.reason)
        assertEquals(":test", unknown.taskPath)
    }

    @kotlin.test.Test
    fun `forced seeds are unknown without reading the classpath`() {
        val project = project()
        val test = testTask(project)
        test.classpath = project.files(dir.resolve("corrupt.jar").toFile())
        val forced = SeedSet(emptyList(), Forced(SelectionUnknownReason.CHANGES_UNKNOWN, "no git"))

        val unknown = assertIs<Selection.Unknown>(TestSelector.select(capture(project, test), forced))

        assertEquals(SelectionUnknownReason.CHANGES_UNKNOWN, unknown.reason)
    }
}
