package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.fallback.DependencyDiff.Hunk
import gg.aquatic.testimpact.fallback.DependencyDiff.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DependencyDiffTest {

    private fun lines(vararg text: String) = text.joinToString("\n") + "\n"

    /** The one hunk between [base] and [head] that `git diff -U0` would print, from their common prefix and suffix. */
    private fun hunk(base: String, head: String): List<Hunk> {
        val old = base.split('\n')
        val new = head.split('\n')
        var prefix = 0
        while (prefix < old.size && prefix < new.size && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < old.size - prefix && suffix < new.size - prefix && old[old.size - 1 - suffix] == new[new.size - 1 - suffix]) suffix++
        val oldCount = old.size - prefix - suffix
        val newCount = new.size - prefix - suffix
        return listOf(Hunk(if (oldCount == 0) prefix else prefix + 1, oldCount, if (newCount == 0) prefix else prefix + 1, newCount))
    }

    private fun verdict(base: String, head: String, groovy: Boolean = false) =
        DependencyDiff.judge(base.toByteArray(), head.toByteArray(), hunk(base, head), groovy).verdict

    private fun kotlinScript(vararg dependencies: String) = lines(
        "plugins {",
        "    kotlin(\"jvm\")",
        "}",
        "",
        "dependencies {",
        "    implementation(project(\":core\"))",
        *dependencies,
        "}",
    )

    @Test
    fun `an added string coordinate with a version constant and a comment is coordinates`() {
        val base = kotlinScript()
        val head = kotlinScript(
            "    // The player arguments run through a command's Brigadier nodes, as the server dispatches them.",
            "    testImplementation(\"com.mojang:brigadier:\${WavesVersions.BRIGADIER}\")",
        )
        assertEquals(Verdict.COORDINATES, verdict(base, head))
    }

    @Test
    fun `project, accessor, platform and test fixtures operands are coordinates`() {
        val base = kotlinScript()
        for (line in listOf(
            "    api(project(\":stats\"))",
            "    implementation(libs.kotlin.coroutines)",
            "    implementation(projects.player.control)",
            "    implementation(platform(\"org.example:bom:1.0\"))",
            "    testImplementation(enforcedPlatform(libs.bom))",
            "    testImplementation(testFixtures(project(\":storage\")))",
            "    compileOnly(\"a:b:1\") // why",
            "    testImplementation(project(\":player-control\"))",
        )) assertEquals(Verdict.COORDINATES, verdict(base, kotlinScript(line)), line)
    }

    @Test
    fun `a removed and an edited coordinate are coordinates`() {
        val base = kotlinScript("    implementation(\"a:b:1\")")
        assertEquals(Verdict.COORDINATES, verdict(base, kotlinScript()))
        assertEquals(Verdict.COORDINATES, verdict(base, kotlinScript("    implementation(\"a:b:2\")")))
    }

    @Test
    fun `several declarations of the real Waves change sets are coordinates`() {
        val base = lines("dependencies {", "    api(project(\":core\"))", "}")
        val head = lines(
            "dependencies {",
            "    api(project(\":core\"))",
            "    // AllMigrationsCharset*Test: every module's migrations on a MySQL and a MariaDB server.",
            "    testImplementation(testFixtures(project(\":storage\")))",
            "    testImplementation(\"org.testcontainers:testcontainers-mysql:\${WavesVersions.TESTCONTAINERS}\")",
            "    implementation(project(\":player-control\"))",
            "    testImplementation(project(\":player-control\"))",
            "}",
        )
        assertEquals(Verdict.COORDINATES, verdict(base, head))
    }

    @Test
    fun `a declaration with a trailing block is other`() {
        val base = kotlinScript()
        val head = kotlinScript("    implementation(\"a:b:1\") {", "        exclude(group = \"x\")", "    }")
        assertEquals(Verdict.OTHER, verdict(base, head))
    }

    @Test
    fun `constraints and a nested declaration are other`() {
        val base = lines("dependencies {", "    constraints {", "        implementation(\"a:b:1\")", "    }", "}")
        val head = lines("dependencies {", "    constraints {", "        implementation(\"a:b:2\")", "    }", "}")
        assertEquals(Verdict.OTHER, verdict(base, head))
    }

    @Test
    fun `a declaration in buildscript is other`() {
        val base = lines("buildscript {", "    dependencies {", "        classpath(\"a:b:1\")", "    }", "}", "dependencies {", "}")
        val head = lines("buildscript {", "    dependencies {", "        classpath(\"a:b:2\")", "    }", "}", "dependencies {", "}")
        assertEquals(Verdict.OTHER, verdict(base, head))
    }

    @Test
    fun `a declaration of a subprojects block is other`() {
        val base = lines("subprojects {", "dependencies {", "    implementation(\"a:b:1\")", "}", "}")
        val head = lines("subprojects {", "dependencies {", "    implementation(\"a:b:2\")", "}", "}")
        assertEquals(Verdict.OTHER, verdict(base, head))
    }

    @Test
    fun `a script that applies another script only in the base is other`() {
        val base = lines("apply(from = \"deps.gradle.kts\")", "dependencies {", "}")
        val head = lines("dependencies {", "}")
        assertEquals(Verdict.OTHER, verdict(base, head))
    }

    @Test
    fun `a changed plugin, property or header line is other`() {
        val base = kotlinScript("    implementation(\"a:b:1\")")
        assertEquals(Verdict.OTHER, verdict(base, base.replace("kotlin(\"jvm\")", "kotlin(\"android\")")))
        assertEquals(Verdict.OTHER, verdict(base, base.replace("dependencies {", "dependencies { // x\n    val y = 1")))
        assertEquals(Verdict.OTHER, verdict(base, base.replace("implementation(\"a:b:1\")", "implementation(\"a:b:1\", \"c:d:1\")")))
        assertEquals(Verdict.OTHER, verdict(base, base.replace("implementation(\"a:b:1\")", "implementation(someVersion)")))
    }

    @Test
    fun `a changed comment opener or closer is other`() {
        val base = kotlinScript("    implementation(\"a:b:1\")")
        val head = base.replace("    implementation(\"a:b:1\")", "    /*\n    implementation(\"a:b:1\")\n    */")
        assertEquals(Verdict.OTHER, verdict(base, head))
    }

    @Test
    fun `a changed line inside a block comment is a comment`() {
        val base = lines("/*", " * old", " */", "dependencies {", "}")
        val head = lines("/*", " * new", " */", "dependencies {", "}")
        assertEquals(Verdict.COORDINATES, verdict(base, head))
    }

    @Test
    fun `a brace inside a string does not open a block`() {
        val base = lines("dependencies {", "    implementation(\"a:b:{1\")", "}")
        val head = lines("dependencies {", "    implementation(\"a:b:{1\")", "    implementation(\"c:d:1\")", "}")
        assertEquals(Verdict.COORDINATES, verdict(base, head))
    }

    @Test
    fun `an unbalanced script is other`() {
        val base = lines("dependencies {", "    implementation(\"a:b:1\")")
        val head = lines("dependencies {", "    implementation(\"a:b:1\")", "    implementation(\"c:d:1\")")
        assertEquals(Verdict.OTHER, verdict(base, head))
    }

    @Test
    fun `groovy declarations without parentheses are coordinates`() {
        val base = lines("dependencies {", "    implementation project(':core')", "}")
        val head = lines(
            "dependencies {",
            "    implementation project(':core')",
            "    testImplementation 'org.junit:junit:4.13'",
            "    api platform(\"org.example:bom:1\")",
            "    runtimeOnly(libs.driver)",
            "}",
        )
        assertEquals(Verdict.COORDINATES, verdict(base, head, groovy = true))
    }

    @Test
    fun `a paren-less declaration is other in a kotlin script`() {
        val base = lines("dependencies {", "}")
        val head = lines("dependencies {", "    implementation project(':core')", "}")
        assertEquals(Verdict.OTHER, verdict(base, head, groovy = false))
    }

    @Test
    fun `a side that is not UTF-8 is other`() {
        val base = kotlinScript()
        val head = kotlinScript("    implementation(\"a:b:1\")").toByteArray()
        head[head.indexOf('p'.code.toByte())] = 0xC3.toByte()
        assertEquals(Verdict.OTHER, DependencyDiff.judge(base.toByteArray(), head, listOf(Hunk(7, 0, 7, 1)), groovy = false).verdict)
    }

    @Test
    fun `an absent side, no hunk and an unparsed hunk list are other`() {
        val text = kotlinScript().toByteArray()
        assertEquals(Verdict.OTHER, DependencyDiff.judge(null, text, listOf(Hunk(1, 0, 1, 1)), false).verdict)
        assertEquals(Verdict.OTHER, DependencyDiff.judge(text, null, listOf(Hunk(1, 1, 1, 0)), false).verdict)
        assertEquals(Verdict.OTHER, DependencyDiff.judge(text, text, emptyList(), false).verdict)
        assertEquals(Verdict.OTHER, DependencyDiff.judge(text, text, null, false).verdict)
    }

    @Test
    fun `a hunk outside the script is other`() {
        val text = kotlinScript().toByteArray()
        assertEquals(Verdict.OTHER, DependencyDiff.judge(text, text, listOf(Hunk(500, 1, 500, 1)), false).verdict)
    }

    @Test
    fun `a script above the size cap is other`() {
        val big = ByteArray(DependencyDiff.MAX_BYTES + 1) { '\n'.code.toByte() }
        assertEquals(Verdict.OTHER, DependencyDiff.judge(big, big, listOf(Hunk(1, 1, 1, 1)), false).verdict)
    }

    @Test
    fun `a line of 100000 characters is other and never overflows the stack`() {
        val base = kotlinScript()
        val accessor = ".a".repeat(50_000)
        assertEquals(Verdict.OTHER, verdict(base, kotlinScript("    implementation(libs$accessor)")))
        val string = "x".repeat(100_000)
        assertEquals(Verdict.OTHER, verdict(base, kotlinScript("    implementation(\"$string\")")))
    }

    @Test
    fun `a string template is a declaration only when it names a value`() {
        val base = kotlinScript()
        for (line in listOf(
            "    implementation(\"a:b:\$version\")",
            "    implementation(\"a:b:\${Versions.X}\")",
        )) assertEquals(Verdict.COORDINATES, verdict(base, kotlinScript(line)), line)
        for (line in listOf(
            "    implementation(\"a:b:\${compute()}\")",
            "    implementation(\"a:b:\${System.getProperty(\\\"x\\\")}\")",
            "    implementation(\"a:b:\${a.b()}\")",
            "    implementation(\"a:b:\${a[0]}\")",
        )) assertEquals(Verdict.OTHER, verdict(base, kotlinScript(line)), line)
    }

    @Test
    fun `a script of 100000 lines is judged without a stack overflow`() {
        val body = (1..100_000).joinToString("\n") { "    implementation(\"group:artifact-$it:1.0\")" }
        val base = "dependencies {\n$body\n}\n"
        val head = base.replace("    implementation(\"group:artifact-50000:1.0\")", "    implementation(\"group:artifact-50000:1.1\")")
        assertEquals(Verdict.COORDINATES, verdict(base, head))
        val broken = head.replace("    implementation(\"group:artifact-70000:1.0\")", "    implementation(\"group:artifact-70000:1.0\") {")
        assertEquals(Verdict.OTHER, verdict(base, broken))
    }

    @Test
    fun `hunks of a zero context diff are parsed`() {
        val diff = lines(
            "diff --git a/x/build.gradle.kts b/x/build.gradle.kts",
            "--- a/x/build.gradle.kts",
            "+++ b/x/build.gradle.kts",
            "@@ -12,0 +13,2 @@ dependencies {",
            "+    // c",
            "+    api(project(\":stats\"))",
            "@@ -20 +22 @@",
            "-a",
            "+b",
        )
        assertEquals(listOf(Hunk(12, 0, 13, 2), Hunk(20, 1, 22, 1)), DependencyDiff.parseHunks(diff))
        assertNull(DependencyDiff.parseHunks("@@ -x +1 @@"))
        assertNull(DependencyDiff.parseHunks("@@@ -1 -1 +1 @@@"))
    }
}
