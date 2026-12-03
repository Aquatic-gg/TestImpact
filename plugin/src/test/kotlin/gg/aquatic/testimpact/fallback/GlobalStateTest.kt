package gg.aquatic.testimpact.fallback

import kotlin.test.Test
import kotlin.test.assertEquals

class GlobalStateTest {

    private fun assertHolds(path: String, texts: List<String>) {
        for (text in texts) assertEquals(true, GlobalState.holds(path, text), text)
    }

    private fun assertFree(path: String, texts: List<String>) {
        for (text in texts) assertEquals(false, GlobalState.holds(path, text), text)
    }

    @Test
    fun `a mutable top-level property or singleton property of a Kotlin source holds state`() {
        assertHolds(
            "buildSrc/src/main/kotlin/gg/Shared.kt",
            listOf(
                "package gg\n\nvar mode = \"\"\n",
                "package gg\n\nlateinit var mode: String\n",
                "package gg\n\nval seen = mutableSetOf<String>()\n",
                "package gg\n\nobject Shared {\n    var mode = \"\"\n}\n",
                "package gg\n\n@Suppress(\"unused\")\ninternal object Shared : Any() {\n    val modes = HashMap<String, String>()\n}\n",
                "package gg\n\nclass P {\n    companion object {\n        var count = 0\n    }\n}\n",
                "package gg\n\nenum class Mode { A, B;\n    var current = \"\"\n}\n",
                "package gg\n\nobject Outer {\n    object Inner {\n        var x = 1\n    }\n}\n",
                "package gg\n\nval cache by lazy { mutableMapOf<String, Any>() }\n",
            ),
        )
    }

    @Test
    fun `constants, extensions, getters, locals and instance state of a Kotlin source hold none`() {
        assertFree(
            "build-logic/src/main/kotlin/gg/Conventions.kt",
            listOf(
                "package gg\n\nconst val JAVA = 21\n",
                "package gg\n\nprivate const val NAME = \"x\"\n",
                "package gg\n\nval Project.libs: LibrariesForLibs\n    get() = extensions.getByType()\n",
                "package gg\n\nval Project.isCi get() = providers.environmentVariable(\"CI\").isPresent\n",
                "package gg\n\nval name: String\n    get() = \"x\"\n",
                "package gg\n\nval VERSION = \"1.0\"\nval RETRIES = 3\nval ENABLED = true\n",
                "package gg\n\nprivate val log = Logging.getLogger(\"conventions\")\n",
                "package gg\n\nobject Versions {\n    const val JAVA = 21\n    val KOTLIN = \"2.1\"\n}\n",
                "package gg\n\nclass P(val name: String, var mode: String) : Plugin<Project> {\n" +
                    "    var count = 0\n    override fun apply(target: Project) {\n        var local = 1\n        val other = mutableListOf<String>()\n    }\n}\n",
                "package gg\n\nfun configure(p: Project) {\n    val listener = object : Runnable {\n        var runs = 0\n        override fun run() { runs++ }\n    }\n}\n",
                "package gg\n\nobject Tasks {\n    fun register(p: Project) {\n        var x = 0\n        p.tasks.register(\"t\") { val y = 1 }\n    }\n}\n",
                "package gg\n\n// var mode = \"\"\nobject Doc {\n    /* var x = 1 */\n}\n",
                "package gg\n\nfun text() = \"object Foo { var x = 1 }\"\n",
            ),
        )
    }

    @Test
    fun `a script plugin holds state only in a singleton`() {
        assertFree("buildSrc/src/main/kotlin/conventions.gradle.kts", listOf("var mode = \"\"\nval seen = mutableSetOf<String>()\n"))
        assertHolds("buildSrc/src/main/kotlin/conventions.gradle.kts", listOf("object Shared {\n    var mode = \"\"\n}\n"))
    }

    @Test
    fun `a static field of a Java or Groovy source holds state unless it is a final literal`() {
        assertHolds(
            "buildSrc/src/main/java/gg/Shared.java",
            listOf(
                "class Shared {\n    static String mode;\n}\n",
                "class Shared {\n    public static String mode = \"\";\n}\n",
                "class Shared {\n    private static final Map<String, String> MODES = new HashMap<>();\n}\n",
            ),
        )
        assertHolds("buildSrc/src/main/groovy/gg/Shared.groovy", listOf("class Shared {\n    static def modes = [:]\n}\n"))
        assertFree(
            "buildSrc/src/main/java/gg/Plugin.java",
            listOf(
                "import static java.util.Objects.requireNonNull;\n\nclass P {\n    static final String NAME = \"x\";\n    static final int N = 3;\n}\n",
                "class P {\n    private static final Logger LOG = Logging.getLogger(P.class);\n}\n",
                "class P {\n    static void helper(Project p) { }\n    static <T> T id(T t) { return t; }\n    static class Inner\n    {\n    }\n    static {\n    }\n}\n",
                "class P {\n    private String mode = \"\";\n}\n",
            ),
        )
    }

    @Test
    fun `other files hold none`() {
        assertFree("gradle/libs.versions.toml", listOf("var = 1\nstatic x = 2\n"))
    }
}
