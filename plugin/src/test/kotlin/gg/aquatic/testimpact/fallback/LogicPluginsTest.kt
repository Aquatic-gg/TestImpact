package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogicPluginsTest {

    private val roots = listOf("build-logic", "tools/conventions")

    private fun ids(path: String, before: String? = "", after: String? = "") = LogicPlugins.idsOf(path, before, after, roots)

    @Test
    fun `a kotlin script without a package is named by its file`() {
        assertEquals(setOf("conv"), ids("build-logic/src/main/kotlin/conv.gradle.kts"))
    }

    @Test
    fun `a kotlin script with a package is named by the package and the file, and the directory is ignored`() {
        val text = "package gg.build\n\nplugins { java }\n"
        assertEquals(setOf("gg.build.conv"), ids("build-logic/src/main/kotlin/other/dir/conv.gradle.kts", text, text))
    }

    @Test
    fun `a script in an included build is narrowable`() {
        assertEquals(setOf("conv"), ids("tools/conventions/src/main/kotlin/conv.gradle.kts"))
    }

    @Test
    fun `a script of a nested logic project is narrowable`() {
        assertEquals(setOf("conv"), ids("build-logic/convention/src/main/kotlin/conv.gradle.kts"))
        assertEquals(setOf("conv"), ids("build-logic/plugins/jvm/src/main/kotlin/conv.gradle.kts"))
        val text = "package gg.x\n"
        assertEquals(setOf("gg.x.conv"), ids("build-logic/convention/src/main/kotlin/gg/x/conv.gradle.kts", text, text))
    }

    @Test
    fun `a nested groovy script is narrowable only directly in the groovy sources`() {
        assertEquals(setOf("conv"), ids("build-logic/conventions/src/main/groovy/conv.gradle"))
        assertNull(ids("build-logic/conventions/src/main/groovy/gg/conv.gradle"))
    }

    @Test
    fun `a directory named src before the sources keeps the script unresolved`() {
        assertNull(ids("build-logic/src/test/resources/p/src/main/kotlin/conv.gradle.kts"))
        assertNull(ids("build-logic/src/x/src/main/kotlin/conv.gradle.kts"))
    }

    @Test
    fun `a nested settings plugin and a path under no root are not narrowable`() {
        assertNull(ids("build-logic/convention/src/main/kotlin/conv.settings.gradle.kts"))
        assertNull(ids("other/convention/src/main/kotlin/conv.gradle.kts"))
    }

    @Test
    fun `a groovy script is named by its file`() {
        assertEquals(setOf("conv"), ids("build-logic/src/main/groovy/conv.gradle"))
    }

    @Test
    fun `a groovy script below a directory is not narrowable`() {
        assertNull(ids("build-logic/src/main/groovy/gg/conv.gradle"))
    }

    @Test
    fun `settings and init plugins are not narrowable`() {
        assertNull(ids("build-logic/src/main/kotlin/conv.settings.gradle.kts"))
        assertNull(ids("build-logic/src/main/kotlin/conv.init.gradle.kts"))
        assertNull(ids("build-logic/src/main/groovy/conv.settings.gradle"))
        assertNull(ids("build-logic/src/main/kotlin/settings.gradle.kts"))
    }

    @Test
    fun `other files of a logic build are not narrowable`() {
        assertNull(ids("build-logic/src/main/kotlin/Helper.kt"))
        assertNull(ids("build-logic/build.gradle"))
        assertNull(ids("build-logic/build.gradle.kts"))
        assertNull(ids("build-logic/src/test/kotlin/conv.gradle.kts"))
        assertNull(ids("other/src/main/kotlin/conv.gradle.kts"))
        assertNull(ids("build-logic/src/main/resources/conv.gradle"))
    }

    @Test
    fun `a package change gives the id of both sides`() {
        assertEquals(
            setOf("gg.a.conv", "gg.b.conv"),
            ids("build-logic/src/main/kotlin/conv.gradle.kts", "package gg.a\n", "package gg.b\n"),
        )
        assertEquals(
            setOf("conv", "gg.b.conv"),
            ids("build-logic/src/main/kotlin/conv.gradle.kts", "plugins { java }\n", "package gg.b\n"),
        )
    }

    @Test
    fun `a side that cannot be read gives no ids`() {
        assertNull(ids("build-logic/src/main/kotlin/conv.gradle.kts", null, ""))
        assertNull(ids("build-logic/src/main/groovy/conv.gradle", "", null))
    }

    @Test
    fun `a package that is not a plain name gives no ids`() {
        assertNull(ids("build-logic/src/main/kotlin/conv.gradle.kts", "package `a b`\n", ""))
    }
}
