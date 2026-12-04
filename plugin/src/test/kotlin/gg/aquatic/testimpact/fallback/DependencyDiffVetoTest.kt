package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.fallback.DependencyDiff.Hunk
import gg.aquatic.testimpact.fallback.DependencyDiff.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DependencyDiffVetoTest {

    private val tokens = listOf(
        "System.setProperty(\"a\", \"b\")",
        "val s = gradle.sharedServices",
        "val g = gradle.startParameter",
        "val g = project.getGradle()",
        "val r = rootProject.name",
        "allprojects { }",
        "subprojects { }",
        "val a = project?.allprojects",
        "projects*.name",
        "val p = project.parent",
        "object Holder",
        "enum class Mode { A }",
        "@Singleton class X",
        "ext[\"x\"] = 1",
        "extra.set(\"x\", 1)",
        "val d = configurations.getByName(\"x\").dependencies",
        "val d = configurations.allDependencies",
        "project(\":x\").tasks.withType<Test> { }",
        "project(\":x\") { apply(plugin = \"java\") }",
        "val p = findProject(\":x\")",
        "evaluationDependsOn(\":x\")",
        "configure(listOf(a)) { }",
        "val t = tasks.getByPath(\":x:test\")",
        "val t = tasks.findByPath(\":x:test\")",
    )

    private val script = "dependencies {\n    implementation(\"a:b:1\")\n}\n"

    @Test
    fun `every veto token is found`() {
        for (token in tokens) assertNotNull(DependencyDiff.veto(token), token)
    }

    @Test
    fun `a token on the base side or the HEAD side makes the change other`() {
        for (token in tokens) {
            val with = "$token\n$script"
            val withDependency = "$token\ndependencies {\n    implementation(\"a:b:1\")\n    implementation(\"c:d:1\")\n}\n"
            val onBase = DependencyDiff.judge(with.toByteArray(), withDependency.toByteArray(), listOf(Hunk(4, 0, 4, 1)), false)
            assertEquals(Verdict.OTHER, onBase.verdict, token)
            val onHead = DependencyDiff.judge(script.toByteArray(), withDependency.toByteArray(), listOf(Hunk(1, 0, 1, 1), Hunk(3, 0, 4, 1)), false)
            assertEquals(Verdict.OTHER, onHead.verdict, token)
        }
    }

    @Test
    fun `a plain dependency script has no veto`() {
        assertNull(DependencyDiff.veto(script))
    }

    @Test
    fun `a project operand of a dependency declaration is not a veto`() {
        assertNull(DependencyDiff.veto("dependencies {\n    api(project(\":stats\"))\n    testImplementation(testFixtures(project(\":storage\")))\n}\n"))
        assertNull(DependencyDiff.veto("dependencies {\n    implementation project(':core')\n    api(\"a:b:\${WavesVersions.X}\")\n}\n"))
    }

    @Test
    fun `the argument-less project of a test suite dependency names the project itself and is not a veto`() {
        assertNull(DependencyDiff.veto("testing {\n    suites {\n        register<JvmTestSuite>(\"it\") {\n            dependencies { implementation(project()) }\n        }\n    }\n}\n"))
        assertNotNull(DependencyDiff.veto("dependencies { implementation(project()) }\nproject(\":x\").tasks"))
    }

    @Test
    fun `comments and imports do not veto and a coordinate named like a token does not either`() {
        assertNull(DependencyDiff.veto("// the parent module, see rootProject\nimport org.gradle.api.Project\n"))
        assertNull(DependencyDiff.veto("dependencies {\n    implementation(\"org.example:ext:1\")\n}\n"))
    }
}
