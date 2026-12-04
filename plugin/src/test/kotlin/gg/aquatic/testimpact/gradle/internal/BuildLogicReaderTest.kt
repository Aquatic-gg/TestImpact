package gg.aquatic.testimpact.gradle.internal

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BuildLogicReaderTest {

    @TempDir
    lateinit var top: Path

    private fun file(path: String, content: String) {
        val target = top.resolve(path)
        Files.createDirectories(target.parent)
        Files.writeString(target, content)
    }

    @Test
    fun `the scripts and sources of the logic directories are read by their repo-relative path`() {
        file("settings.gradle.kts", "include(\"a\")\n")
        file("buildSrc/build.gradle.kts", "plugins { `kotlin-dsl` }\n")
        file("buildSrc/src/main/kotlin/conventions.gradle.kts", "plugins { java }\n")
        file("buildSrc/src/main/kotlin/gg/build/Plugin.kt", "package gg.build\n")
        file("build-logic/core/src/main/java/gg/P.java", "package gg;\n")
        file("build-logic/core/src/main/groovy/gg/Q.groovy", "package gg\n")
        file("gradle/shared.gradle", "version = '1'\n")
        file("a/build.gradle.kts", "plugins { java }\n")

        val logic = BuildLogicReader.read(top, "")

        assertEquals(
            setOf(
                "buildSrc/build.gradle.kts", "buildSrc/src/main/kotlin/conventions.gradle.kts", "buildSrc/src/main/kotlin/gg/build/Plugin.kt",
                "build-logic/core/src/main/java/gg/P.java", "build-logic/core/src/main/groovy/gg/Q.groovy", "gradle/shared.gradle",
            ),
            logic.texts?.keys,
        )
        assertEquals("plugins { java }\n", logic.texts?.get("buildSrc/src/main/kotlin/conventions.gradle.kts"))
    }

    @Test
    fun `output directories, other file types and nested settings are left out of the texts`() {
        file("settings.gradle.kts", "")
        file("buildSrc/build/generated/Accessors.kt", "val x = rootProject.allprojects\n")
        file("buildSrc/.gradle/cache.kts", "x")
        file("buildSrc/settings.gradle.kts", "rootProject.name = \"buildSrc\"\n")
        file("gradle/libs.versions.toml", "[versions]\n")
        file("gradle/wrapper/gradle-wrapper.properties", "distributionUrl=x\n")
        file("buildSrc/src/main/kotlin/x.gradle.kts", "version = \"1\"\n")

        val logic = BuildLogicReader.read(top, "")

        assertEquals(setOf("buildSrc/src/main/kotlin/x.gradle.kts"), logic.texts?.keys)
    }

    @Test
    fun `a nested build that includes a build outside the directories read leaves the logic unread`() {
        file("settings.gradle.kts", "")
        file("build-logic/settings.gradle.kts", "includeBuild(\"../buildSrc\")\n")
        file("build-logic/src/main/kotlin/x.gradle.kts", "version = \"1\"\n")
        assertNotNull(BuildLogicReader.read(top, "").texts)

        file("build-logic/settings.gradle.kts", "includeBuild(\"../tools/other\")\n")
        assertNull(BuildLogicReader.read(top, "").texts)

        file("build-logic/settings.gradle.kts", "includeBuild(otherDir)\n")
        assertNull(BuildLogicReader.read(top, "").texts)
    }

    @Test
    fun `a build the settings include by a constant path inside the repository is read`() {
        file("settings.gradle.kts", "pluginManagement {\n    includeBuild(\"tools/conventions\")\n}\nincludeBuild(\"../elsewhere\")\n")
        file("tools/conventions/src/main/kotlin/c.gradle.kts", "version = \"1\"\n")

        assertEquals(setOf("tools/conventions/src/main/kotlin/c.gradle.kts"), BuildLogicReader.read(top, "").texts?.keys)
    }

    @Test
    fun `an included build whose path is computed leaves the logic unread`() {
        file("settings.gradle.kts", "includeBuild(file(logicDir))\n")
        file("buildSrc/src/main/kotlin/x.gradle.kts", "version = \"1\"\n")

        assertNull(BuildLogicReader.read(top, "").texts)
    }

    @Test
    fun `a build below the top level reads its own logic directories`() {
        file("tools/settings.gradle", "include 'a'\n")
        file("tools/buildSrc/src/main/groovy/c.gradle", "version = '1'\n")
        file("buildSrc/src/main/kotlin/top.gradle.kts", "version = \"1\"\n")

        assertEquals(setOf("tools/buildSrc/src/main/groovy/c.gradle"), BuildLogicReader.read(top, "tools").texts?.keys)
    }

    @Test
    fun `the roots are the existing logic builds and the included builds, not the gradle directory`() {
        file("settings.gradle.kts", "includeBuild(\"tools/conventions\")\n")
        file("buildSrc/src/main/kotlin/a.gradle.kts", "")
        file("build-logic/src/main/groovy/b.gradle", "")
        file("tools/conventions/src/main/kotlin/c.gradle.kts", "")
        file("gradle/shared.gradle", "")

        assertEquals(listOf("buildSrc", "build-logic", "tools/conventions"), BuildLogicReader.read(top, "").roots)
    }

    @Test
    fun `a build without logic directories has no texts to judge`() {
        file("settings.gradle.kts", "include(\"a\")\n")

        assertEquals(emptyMap(), BuildLogicReader.read(top, "").texts)
    }

    @Test
    fun `a source that is too large or no valid text leaves the logic unread`() {
        file("settings.gradle.kts", "")
        file("buildSrc/src/main/kotlin/x.gradle.kts", "version = \"1\"\n")
        assertNotNull(BuildLogicReader.read(top, "").texts)

        file("buildSrc/src/main/kotlin/big.kt", "x".repeat(512 * 1024 + 1))
        assertNull(BuildLogicReader.read(top, "").texts)

        Files.delete(top.resolve("buildSrc/src/main/kotlin/big.kt"))
        Files.write(top.resolve("buildSrc/src/main/kotlin/bad.kt"), byteArrayOf(0xC3.toByte(), 0x28))
        assertNull(BuildLogicReader.read(top, "").texts)
    }
}
