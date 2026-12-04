package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertEquals

class BuildReachTest {

    private fun logic(texts: Map<String, String>? = emptyMap()) = LogicSources(texts)

    @Test
    fun `an applied script must lie in the build logic that was read`() {
        val shared = "gradle/shared.gradle.kts"
        val read = logic(mapOf(shared to "tasks.withType<Test> { useJUnitPlatform() }\n"))
        assertEquals(false, BuildReach.appliesUnknown(read, "", "a", "apply(from = \"\$rootDir/$shared\")\n"))
        assertEquals(true, BuildReach.appliesUnknown(logic(), "", "a", "apply(from = \"\$rootDir/$shared\")\n"))
        assertEquals(true, BuildReach.appliesUnknown(read, "", "a", "apply(from = \"local.gradle.kts\")\n"))
        assertEquals(true, BuildReach.appliesUnknown(read, "", "a", "apply(from = scriptPath)\n"))
        assertEquals(true, BuildReach.appliesUnknown(read, "", "a", "apply(from = \"../../scripts/x.gradle.kts\")\n"))
        assertEquals(false, BuildReach.appliesUnknown(read, "", "a", "plugins { java }\n"))
    }

    @Test
    fun `a text that may run for any project places only scripts applied from the root`() {
        val read = logic(mapOf("gradle/x.gradle.kts" to "version = \"1\"\n"))
        assertEquals(true, BuildReach.appliesUnknown(read, "", null, "apply(from = \"x.gradle.kts\")\n"))
        assertEquals(false, BuildReach.appliesUnknown(read, "", null, "apply(from = rootProject.file(\"gradle/x.gradle.kts\"))\n"))
    }

    @Test
    fun `the root directory of a nested build places its applied scripts`() {
        val nested = logic(mapOf("tools/gradle/x.gradle.kts" to "version = \"1\"\n"))
        val text = "apply(from = rootProject.file(\"gradle/x.gradle.kts\"))\n"
        assertEquals(false, BuildReach.appliesUnknown(nested, "tools", "tools/a", text))
        assertEquals(true, BuildReach.appliesUnknown(nested, "", "tools/a", text))
    }

    @Test
    fun `build logic that could not be read covers no applied script`() {
        assertEquals(true, BuildReach.appliesUnknown(logic(null), "", "a", "apply(from = \"\$rootDir/gradle/x.gradle.kts\")\n"))
    }

    @Test
    fun `a data file is named by a literal of the build logic for any project above it`() {
        val generator = mapOf(
            "buildSrc/src/main/kotlin/gen.gradle.kts" to
                "sourceSets[\"main\"]\ntasks.register(\"gen\") { inputs.dir(layout.projectDirectory.dir(\"src\").dir(\"main\").dir(\"schema\")) }\n",
        )
        assertEquals(true, BuildReach.namedByLogic(logic(generator), "modules/a/src/main/schema/user.json"))
        assertEquals(false, BuildReach.namedByLogic(logic(generator), "modules/a/src/main/fixtures/user.json"))
        val relative = mapOf("build-logic/src/main/kotlin/gen.gradle.kts" to "inputs.file(\"src/main/fixtures/user.json\")\n")
        assertEquals(true, BuildReach.namedByLogic(logic(relative), "modules/a/src/main/fixtures/user.json"))
        assertEquals(true, BuildReach.namedByLogic(logic(relative), "src/main/fixtures/user.json"))
        assertEquals(false, BuildReach.namedByLogic(logic(), "modules/a/src/main/schema/user.json"))
        assertEquals(true, BuildReach.namedByLogic(logic(texts = null), "modules/a/src/main/fixtures/user.json"))
    }
}
