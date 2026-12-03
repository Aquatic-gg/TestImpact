package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertEquals

class BuildReachTest {

    private val plain = "plugins { java }\ndependencies { implementation(project(\":b\")) }\n"
    private val reader = "tasks.test { systemProperty(\"v\", project(\":b\").version.toString()) }\n"

    private fun logic(texts: Map<String, String>? = emptyMap(), settings: String = "include(\"a\", \"b\")", nested: Map<String, String> = emptyMap()) =
        LogicSources(texts, mapOf("settings.gradle.kts" to settings) + nested)

    private fun beyond(scripts: Map<String, String?>, logic: LogicSources = logic(), rootDir: String = ""): Boolean =
        BuildReach.reachesBeyond(logic, rootDir, scripts.keys.toList()) { scripts[it] }

    private val modules = mapOf("build.gradle.kts" to "plugins { base }\n", "a/build.gradle.kts" to plain, "b/build.gradle.kts" to plain)

    @Test
    fun `a build whose scripts stay in their projects reaches nothing beyond`() {
        assertEquals(false, beyond(modules))
        assertEquals(false, beyond(modules + ("c/build.gradle.kts" to "")))
        assertEquals(false, beyond(modules + ("build.gradle.kts" to "subprojects {\n    apply(plugin = \"java\")\n}\n")))
    }

    @Test
    fun `a reader in the root script, in an ancestor or in any other project reaches beyond`() {
        assertEquals(true, beyond(modules + ("build.gradle.kts" to "val all = subprojects.map { it.version }\n")))
        assertEquals(true, beyond(modules + ("a/build.gradle.kts" to reader)))
        assertEquals(true, beyond(modules + ("b/child/build.gradle.kts" to "val v = parent?.subprojects?.find { true }?.version\n")))
        assertEquals(true, beyond(modules + ("z/build.gradle" to "ext.names = allprojects*.name\n")))
    }

    @Test
    fun `a project script that is outside the repository or cannot be read reaches beyond`() {
        assertEquals(true, BuildReach.reachesBeyond(logic(), "", listOf("a/build.gradle.kts", null)) { plain })
        assertEquals(true, beyond(modules + ("c/build.gradle.kts" to null)))
    }

    @Test
    fun `build logic that could not be read reaches beyond`() {
        assertEquals(true, beyond(modules, logic(texts = null)))
    }

    @Test
    fun `a convention plugin is judged like a script that runs for every project`() {
        val quiet = mapOf(
            "buildSrc/src/main/kotlin/conventions.gradle.kts" to "plugins { java }\ntasks.test { useJUnitPlatform() }\n",
            "build-logic/src/main/kotlin/gg/ConventionPlugin.kt" to
                "package gg\n\nimport org.gradle.api.Plugin\nimport org.gradle.api.Project\n\n" +
                "class ConventionPlugin : Plugin<Project> {\n    override fun apply(target: Project) {\n" +
                "        target.tasks.withType(org.gradle.api.tasks.testing.Test::class.java).configureEach { it.useJUnitPlatform() }\n    }\n}\n",
        )
        assertEquals(false, beyond(modules, logic(quiet)))
        val readers = listOf(
            "val versions = rootProject.subprojects.associate { it.name to it.version }\n",
            "tasks.test { systemProperty(\"v\", project(\":b\").version.toString()) }\n",
            "extra[\"flag\"] = rootProject.extra[\"flag\"]\n",
            "class P : Plugin<Project> {\n    override fun apply(target: Project) {\n        target.gradle.projectsEvaluated { }\n    }\n}\n",
            "target.parent?.tasks?.named(\"jar\")\n",
        )
        for (text in readers) {
            assertEquals(true, beyond(modules, logic(quiet + ("buildSrc/src/main/kotlin/reader.gradle.kts" to text))), text)
        }
    }

    @Test
    fun `a settings script that holds the Gradle object reaches beyond`() {
        assertEquals(true, beyond(modules, logic(settings = "include(\"a\")\ngradle.beforeProject { version = \"1\" }\n")))
        assertEquals(false, beyond(modules, logic(settings = "rootProject.name = \"x\"\ninclude(\"a\")\n")))
    }

    @Test
    fun `the settings script of a nested build is judged by its hooks and its own directory`() {
        val quiet = "rootProject.name = \"buildSrc\"\ndependencyResolutionManagement { }\n"
        assertEquals(false, beyond(modules, logic(nested = mapOf("buildSrc/settings.gradle.kts" to quiet))))
        val parent = "gradle.parent?.allprojects { version = \"1\" }\n"
        assertEquals(true, beyond(modules, logic(nested = mapOf("build-logic/settings.gradle.kts" to parent))))
        val applying = "apply(from = \"shared.gradle.kts\")\n"
        val placed = logic(mapOf("build-logic/shared.gradle.kts" to "version = \"1\"\n"), nested = mapOf("build-logic/settings.gradle.kts" to applying))
        assertEquals(false, beyond(modules, placed))
        assertEquals(true, beyond(modules, logic(nested = mapOf("build-logic/settings.gradle.kts" to applying))))
    }

    @Test
    fun `shared JVM state in any text reaches beyond`() {
        val writers = listOf(
            "System.setProperty(\"shared.mode\", \"x\")\n", "System.getProperties()[\"m\"] = \"x\"\n", "System.properties['m'] = 'x'\n",
            "System.clearProperty(\"m\")\n", "System.setProperties(props)\n",
            "gradle.sharedServices.registerIfAbsent(\"s\", S::class.java) { }\n",
        )
        for (text in writers) {
            assertEquals(true, beyond(modules + ("a/build.gradle.kts" to "$plain$text")), text)
            assertEquals(true, beyond(modules, logic(mapOf("buildSrc/src/main/kotlin/c.gradle.kts" to text))), text)
        }
        assertEquals(false, beyond(modules + ("a/build.gradle.kts" to "$plain\nval mode = System.getProperty(\"m\")\n")))
    }

    @Test
    fun `build logic holding a mutable singleton reaches beyond`() {
        val holder = "package gg\n\nobject Shared {\n    var mode = \"\"\n}\n"
        assertEquals(true, beyond(modules, logic(mapOf("buildSrc/src/main/kotlin/gg/Shared.kt" to holder))))
        val constants = "package gg\n\nobject Versions {\n    const val JAVA = 21\n}\n"
        assertEquals(false, beyond(modules, logic(mapOf("buildSrc/src/main/kotlin/gg/Versions.kt" to constants))))
    }

    @Test
    fun `an applied script must lie in the build logic that was read`() {
        val shared = "gradle/shared.gradle.kts"
        val applying = modules + ("a/build.gradle.kts" to "$plain\napply(from = \"\$rootDir/$shared\")\n")
        assertEquals(false, beyond(applying, logic(mapOf(shared to "tasks.withType<Test> { useJUnitPlatform() }\n"))))
        assertEquals(true, beyond(applying, logic(mapOf(shared to "val v = rootProject.extra[\"v\"]\n"))))
        assertEquals(true, beyond(modules + ("a/build.gradle.kts" to "apply(from = \"local.gradle.kts\")\n")))
        assertEquals(true, beyond(modules + ("a/build.gradle.kts" to "apply(from = scriptPath)\n")))
        assertEquals(true, beyond(modules + ("a/build.gradle.kts" to "apply(from = \"../scripts/x.gradle.kts\")\n")))
        val fromRoot = modules + ("build.gradle.kts" to "apply(from = \"gradle/x.gradle.kts\")\n")
        assertEquals(false, beyond(fromRoot, logic(mapOf("gradle/x.gradle.kts" to "version = \"1\"\n"))))
        assertEquals(true, beyond(fromRoot))
        assertEquals(true, beyond(modules, logic(settings = "apply(from = \"extra-settings.gradle.kts\")\n")))
        assertEquals(true, beyond(modules, logic(mapOf("buildSrc/src/main/kotlin/c.gradle.kts" to "apply(from = \"x.gradle.kts\")\n"))))
    }

    @Test
    fun `the root directory of a nested build places its applied scripts`() {
        val nested = LogicSources(mapOf("tools/gradle/x.gradle.kts" to "version = \"1\"\n"), emptyMap())
        val scripts = mapOf("tools/a/build.gradle.kts" to "apply(from = rootProject.file(\"gradle/x.gradle.kts\"))\n")
        assertEquals(false, beyond(scripts, nested, rootDir = "tools"))
        assertEquals(true, beyond(scripts, nested, rootDir = ""))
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
