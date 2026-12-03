package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.cache.ContentKey
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class KeyInputsTest {

    private val closure = ContentKey.of(MessageDigest.getInstance("SHA-256").digest("closure".toByteArray()))

    private fun inputs(
        pluginVersion: String = "1.0",
        taskPath: String = ":test",
        toolchain: String = "jdk 21",
        osName: String = "Linux",
        osArch: String = "amd64",
        filter: String = "include=",
        jvmArgs: List<String> = listOf("-Xmx1g"),
        environment: Map<String, String> = mapOf("A" to "1"),
        workingDir: String = "",
        libraries: List<String> = listOf("sha1:aa", "sha1:bb"),
        resources: String = "r1",
        gradleVersion: String = "9.2",
        globals: String = "g1",
    ) = KeyInputs(
        pluginVersion, taskPath, toolchain, osName, osArch, filter, jvmArgs, environment, workingDir, libraries, resources,
        gradleVersion, globals,
    )

    @Test
    fun `the key is 64 lowercase hex characters and stable`() {
        val key = inputs().keyFor(closure)

        assertTrue(Regex("[0-9a-f]{64}").matches(key), key)
        assertEquals(key, inputs().keyFor(closure))
    }

    @Test
    fun `every input moves the key`() {
        val base = inputs().keyFor(closure)
        val variants = listOf(
            inputs(pluginVersion = "1.1"),
            inputs(taskPath = ":integrationTest"),
            inputs(toolchain = "jdk 25"),
            inputs(osName = "Windows 11"),
            inputs(osArch = "aarch64"),
            inputs(filter = "include=p.A"),
            inputs(jvmArgs = listOf("-Xmx2g")),
            inputs(jvmArgs = emptyList()),
            inputs(environment = mapOf("A" to "2")),
            inputs(environment = emptyMap()),
            inputs(workingDir = "sub"),
            inputs(libraries = listOf("sha1:aa", "sha1:cc")),
            inputs(libraries = listOf("sha1:bb", "sha1:aa")),
            inputs(resources = "r2"),
            inputs(gradleVersion = "9.3"),
            inputs(globals = "g2"),
        )

        for ((position, variant) in variants.withIndex()) assertNotEquals(base, variant.keyFor(closure), "variant $position")
        assertNotEquals(base, inputs().keyFor(ContentKey.of(MessageDigest.getInstance("SHA-256").digest("other".toByteArray()))))
    }

    @Test
    fun `field boundaries cannot be shifted to make two inputs collide`() {
        assertNotEquals(
            inputs(jvmArgs = listOf("-Da", "b")).keyFor(closure),
            inputs(jvmArgs = listOf("-Da" + "b")).keyFor(closure),
        )
        assertNotEquals(
            inputs(taskPath = ":a", toolchain = "b").keyFor(closure),
            inputs(taskPath = ":ab", toolchain = "").keyFor(closure),
        )
    }

    @Test
    fun `the order of the environment entries does not matter`() {
        assertEquals(
            inputs(environment = linkedMapOf("A" to "1", "B" to "2")).keyFor(closure),
            inputs(environment = linkedMapOf("B" to "2", "A" to "1")).keyFor(closure),
        )
    }

    @Test
    fun `an inherited environment entry is not part of the key and an added or changed one is`() {
        val inherited = mapOf("PATH" to "/bin", "HOME" to "/srv/a")
        val task = inherited + mapOf("FEATURE" to "on", "HOME" to "/srv/b")

        assertEquals(mapOf("FEATURE" to "on", "HOME" to "/srv/b"), KeyInputs.addedEnvironment(task, inherited))
        assertEquals(emptyMap(), KeyInputs.addedEnvironment(inherited, inherited))
        assertEquals(
            inputs(environment = KeyInputs.addedEnvironment(inherited, inherited)).keyFor(closure),
            inputs(environment = KeyInputs.addedEnvironment(inherited + ("PATH" to "/bin"), inherited)).keyFor(closure),
        )
    }

    @Test
    fun `a working directory is relative inside the project and absolute outside`() {
        val project = Paths.get("build-root", "project").toAbsolutePath()

        assertEquals("", KeyInputs.relativeWorkingDir(project, project))
        assertEquals("sub/dir", KeyInputs.relativeWorkingDir(project, project.resolve("sub").resolve("dir")))
        assertEquals("sub", KeyInputs.relativeWorkingDir(project, project.resolve("x").resolve("..").resolve("sub")))
        val outside: Path = project.resolveSibling("elsewhere")
        assertEquals(outside.toString(), KeyInputs.relativeWorkingDir(project, outside))
    }
}
