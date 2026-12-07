package gg.aquatic.testimpact.fallback

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScriptDataNamingTest {

    @TempDir
    lateinit var top: Path

    private fun write(script: String, text: String) {
        val file = top.resolve(script)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun naming(
        own: List<String?> = listOf("app/build.gradle.kts"),
        rootDir: String? = "",
        read: (String) -> String? = { Files.readString(top.resolve(it)) },
        logic: LogicSources = LogicSources(emptyMap()),
        logicNames: Boolean = false,
    ) = ScriptDataNaming(top, rootDir, own, read, { logic }, { _, _ -> logicNames })

    @Test
    fun `a literal of a script above the file names it`() {
        write("build.gradle.kts", "val dump = \"app/api/app.api\"\n")
        write("app/build.gradle.kts", "plugins { java }\n")

        assertTrue(naming().names("app/api/app.api"))
    }

    @Test
    fun `a literal of the smoke project script names the file`() {
        write("app/build.gradle.kts", "val dump = \"api/app.api\"\n")

        assertTrue(naming().names("app/api/app.api"))
    }

    @Test
    fun `a script that cannot be read names everything`() {
        write("app/build.gradle.kts", "plugins { java }\n")

        assertTrue(naming(read = { null }).names("app/api/app.api"))
    }

    @Test
    fun `a project outside the repository names everything`() {
        assertTrue(naming(own = listOf(null)).names("app/api/app.api"))
    }

    @Test
    fun `build logic that names the file or cannot be read names it`() {
        write("app/build.gradle.kts", "plugins { java }\n")

        assertTrue(naming(logicNames = true).names("app/api/app.api"))
        assertTrue(naming(rootDir = null).names("app/api/app.api"))
    }

    @Test
    fun `an unrelated literal names nothing`() {
        write("build.gradle.kts", "group = \"gg.aquatic\"\n")
        write("app/build.gradle.kts", "val other = \"docs/readme.md\"\n")

        assertFalse(naming().names("app/api/app.api"))
    }
}
