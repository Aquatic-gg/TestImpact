package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppliedScriptsTest {

    private fun only(text: String): AppliedScripts.Target? {
        val targets = AppliedScripts.of(text)
        assertEquals(1, targets.size, text)
        return targets.single()
    }

    private fun assertTarget(text: String, path: String, fromRoot: Boolean) {
        val target = only(text)
        assertEquals(path to fromRoot, target?.let { it.path to it.fromRoot }, text)
    }

    @Test
    fun `a constant path is placed below the applying project`() {
        assertTarget("apply(from = \"gradle/shared.gradle.kts\")", "gradle/shared.gradle.kts", false)
        assertTarget("apply from: 'gradle/shared.gradle'", "gradle/shared.gradle", false)
        assertTarget("apply(from = file(\"x.gradle.kts\"))", "x.gradle.kts", false)
        assertTarget("apply from: project.file('x.gradle')", "x.gradle", false)
        assertTarget("apply {\n    from(\"x.gradle.kts\")\n}", "x.gradle.kts", false)
        assertTarget("apply(from = \"\$projectDir/x.gradle.kts\")", "x.gradle.kts", false)
    }

    @Test
    fun `a path that starts at the root is placed below the root`() {
        assertTarget("apply(from = \"\$rootDir/gradle/x.gradle.kts\")", "gradle/x.gradle.kts", true)
        assertTarget("apply from: \"\${rootDir}/gradle/x.gradle\"", "gradle/x.gradle", true)
        assertTarget("apply(from = rootProject.file(\"gradle/x.gradle.kts\"))", "gradle/x.gradle.kts", true)
        assertTarget("apply from: file(\"\${rootProject.projectDir}/x.gradle\")", "x.gradle", true)
        assertTarget("apply from: \"\$rootProject.rootDir/x.gradle\"", "x.gradle", true)
    }

    @Test
    fun `a target that is not a constant path is unknown`() {
        val unknown = listOf(
            "apply(from = scriptPath)", "apply from: \"https://example.org/x.gradle\"", "apply(from = \"\$extraDir/x.gradle\")",
            "apply from: \"\${scripts}/x.gradle\"", "apply(from = \"/opt/x.gradle\")", "apply(from = \"C:\\\\x.gradle\")",
            "apply(from = file(dir + \"/x.gradle\"))", "apply(from = uri(\"x.gradle\"))", "apply from: new File(rootDir, 'x.gradle')",
        )
        for (text in unknown) assertNull(only(text), text)
    }

    @Test
    fun `an apply without a script names no target`() {
        val none = listOf(
            "apply(plugin = \"java\")", "apply plugin: 'java'", "plugins {\n    id(\"x\") apply false\n}\nval from = 1",
            "from(\"src/main/templates\")", "tasks.processResources { from(\"x\") }",
        )
        for (text in none) assertEquals(emptyList(), AppliedScripts.of(text), text)
    }

    @Test
    fun `every apply of a script gives one target`() {
        val targets = AppliedScripts.of("apply(from = \"a.gradle.kts\")\napply(from = other)\napply(from = \"b.gradle.kts\")")
        assertEquals(listOf("a.gradle.kts", null, "b.gradle.kts"), targets.map { it?.path })
    }

    @Test
    fun `a target resolves against the project or the root and never leaves the repository`() {
        val relative = AppliedScripts.Target("gradle/x.gradle", fromRoot = false)
        val rooted = AppliedScripts.Target("gradle/x.gradle", fromRoot = true)
        assertEquals("a/gradle/x.gradle", AppliedScripts.resolve(relative, "a", ""))
        assertEquals("gradle/x.gradle", AppliedScripts.resolve(relative, "", ""))
        assertEquals("gradle/x.gradle", AppliedScripts.resolve(rooted, "a", ""))
        assertEquals("tools/gradle/x.gradle", AppliedScripts.resolve(rooted, "tools/a", "tools"))
        assertNull(AppliedScripts.resolve(relative, null, ""))
        assertEquals("gradle/x.gradle", AppliedScripts.resolve(rooted, null, ""))
        assertEquals("x.gradle", AppliedScripts.resolve(AppliedScripts.Target("../x.gradle", fromRoot = false), "a", ""))
        assertEquals("a/x.gradle", AppliedScripts.resolve(AppliedScripts.Target("./x.gradle", fromRoot = false), "a", ""))
        assertNull(AppliedScripts.resolve(AppliedScripts.Target("../x.gradle", fromRoot = false), "", ""))
        assertNull(AppliedScripts.resolve(AppliedScripts.Target("../../x.gradle", fromRoot = true), "a", "tools"))
    }
}
