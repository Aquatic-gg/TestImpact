package gg.aquatic.testimpact.fallback

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively

class LogicEscapeTest {

    private val path = "build-logic/src/main/kotlin/conv.gradle.kts"
    private val clean = "plugins { java }\ntasks.withType<Test>().configureEach { systemProperty(\"a\", \"b\") }\n"

    private fun logic(vararg extra: Pair<String, String>) = LogicSources(mapOf(path to clean) + extra, listOf("build-logic"))

    private fun escapes(before: String?, after: String?, logic: LogicSources = logic()) = LogicEscape.escapes(path, before, after, logic)

    @Test
    fun `a clean edit does not escape`() {
        assertNull(escapes(clean, clean.replace("\"b\"", "\"c\"")))
    }

    @Test
    fun `an import of the gradle api is not a token`() {
        val text = "import org.gradle.api.tasks.testing.Test\nimport org.gradle.api.Project\n$clean"
        assertNull(escapes(text, text))
    }

    @Test
    fun `each token escapes, on either side`() {
        val tokens = listOf(
            "rootProject.name", "project.parent", "allprojects { }", "subprojects { }", "project(\":a\")", "project ':a'", "findProject(\":a\")",
            "gradle.rootProject", "getGradle()", "settings.x", "System.getProperty(\"x\")", "gradle.sharedServices", "registerIfAbsent(\"a\")",
            "apply(from = \"x.gradle\")", "apply from: 'x.gradle'", "Class.forName(\"x\")", "ext.x = 1", "extra[\"x\"]", "list*.name", "rootDir",
        )
        for (token in tokens) {
            val tainted = "$clean$token\n"
            assertNotNull(escapes(tainted, clean), "after: $token")
            assertNotNull(escapes(clean, tainted), "before: $token")
        }
    }

    @Test
    fun `a changed plugin application escapes`() {
        assertEquals("the script changes its plugin applications", escapes(clean, clean.replace("java", "java\n    `maven-publish`")))
        assertNotNull(escapes("apply(plugin = \"java\")\n", "apply(plugin = \"base\")\n"))
        assertNotNull(escapes("apply plugin: 'java'\n", "apply plugin: 'base'\n"))
        assertNotNull(escapes("pluginManager.apply(\"java\")\n", ""))
    }

    @Test
    fun `an unchanged plugin application does not escape`() {
        assertNull(escapes("plugins {\n    java\n}\n// a\n", "plugins {\n    java // b\n}\n"))
    }

    @Test
    fun `a call to a helper whose text holds a token escapes`() {
        val helper = "build-logic/src/main/kotlin/gg/Helper.kt" to "package gg\n\nfun reachAll(p: Any) = p.rootProject\n"
        val text = "$clean\nreachAll(this)\n"

        assertContains(assertNotNull(escapes(text, text, logic(helper))), "reachAll")
        assertNull(escapes(clean, clean, logic(helper)))
    }

    @Test
    fun `getter forms and the task path lookups escape`() {
        val tokens = listOf(
            "getRootProject()", "getAllprojects()", "getSubprojects()", "getParent()", "getChildProjects()", "childProjects",
            "tasks.getByPath(\":b:test\")", "tasks.findByPath(\":b:test\")", "getExtraProperties()", "getRootDir()", "getProject(\":b\")",
            "getAllTasks(true)", "evaluationDependsOn(\":b\")", "getSharedServices()",
        )
        for (token in tokens) assertNotNull(escapes(clean, "$clean$token\n"), token)
    }

    @Test
    fun `an extension function helper is found under its own name`() {
        val helper = "build-logic/src/main/kotlin/gg/Helper.kt" to
            "package gg\n\nimport org.gradle.api.Project\n\nfun Project.alignTests() = rootProject.subprojects { }\n"
        val text = "$clean\nalignTests()\n"

        assertContains(assertNotNull(escapes(text, text, logic(helper))), "alignTests")
        val property = "build-logic/src/main/kotlin/gg/Props.kt" to "package gg\n\nval Project.everything get() = rootProject\n"
        assertContains(assertNotNull(escapes(clean, "$clean\neverything\n", logic(property))), "everything")
    }

    @Test
    fun `typed java and groovy methods are found under their names`() {
        val java = "build-logic/src/main/java/gg/Align.java" to
            "package gg;\n\npublic class Align {\n    public static void run(Object p) {\n        p.getRootProject();\n    }\n}\n"
        val groovy = "build-logic/src/main/groovy/gg/Wide.groovy" to
            "package gg\n\nclass Wide {\n    static String spread(Object p) {\n        p.allprojects { }\n    }\n}\n"

        assertNotNull(escapes(clean, "$clean\nAlign.run(this)\n", logic(java)))
        assertContains(assertNotNull(escapes(clean, "$clean\nspread(this)\n", logic(groovy))), "spread")
        assertNull(escapes(clean, "$clean\nrun(this)\n", logic("build-logic/src/main/java/gg/Quiet.java" to "package gg;\n\npublic class Quiet {\n    void other() { }\n}\n")))
    }

    @Test
    fun `a helper that reaches a tainted helper through any depth escapes, and a cycle ends`() {
        val outer = "build-logic/src/main/kotlin/gg/Outer.kt" to "package gg\n\nfun outer() = middle()\n"
        val middle = "build-logic/src/main/kotlin/gg/Middle.kt" to "package gg\n\nfun middle() = inner()\n"
        val inner = "build-logic/src/main/kotlin/gg/Inner.kt" to "package gg\n\nfun inner() = rootProject\n"
        val text = "$clean\nouter()\n"

        assertContains(assertNotNull(escapes(text, text, logic(outer, middle, inner))), "outer")

        val ping = "build-logic/src/main/kotlin/gg/Ping.kt" to "package gg\n\nfun ping() = pong()\n"
        val pong = "build-logic/src/main/kotlin/gg/Pong.kt" to "package gg\n\nfun pong() = ping()\n"
        val cyclic = "$clean\nping()\n"
        assertNull(escapes(cyclic, cyclic, logic(ping, pong)))
        val reaching = "build-logic/src/main/kotlin/gg/Pong.kt" to "package gg\n\nfun pong() = ping() + inner()\n"
        assertContains(assertNotNull(escapes(cyclic, cyclic, logic(ping, reaching, inner))), "ping")
    }

    @Test
    fun `an extension a reaching logic class registers flags the script that writes into it`() {
        val plugin = "build-logic/src/main/kotlin/gg/AlignPlugin.kt" to
            "package gg\n\nclass AlignPlugin : Plugin<Project> {\n    override fun apply(project: Project) {\n" +
            "        val ext = project.extensions.create(\"align\", AlignExtension::class.java)\n" +
            "        project.afterEvaluate { ext.targets.get().forEach { project.rootProject.project(it) } }\n    }\n}\n"
        val extension = "build-logic/src/main/kotlin/gg/AlignExtension.kt" to
            "package gg\n\nabstract class AlignExtension {\n    abstract val targets: ListProperty<String>\n}\n"
        val text = "$clean\nalign { targets.add(\":c\") }\n"

        assertEquals(
            "the script uses `align` registered by build-logic/src/main/kotlin/gg/AlignPlugin.kt, which uses `rootProject`",
            escapes(text, text, logic(plugin, extension)),
        )
        val typed = "$clean\nthe<AlignExtension>().targets.add(\":c\")\n"
        assertContains(assertNotNull(escapes(typed, typed, logic(plugin, extension))), "AlignExtension")
        val bare = "$clean\nconfigure<AlignExtension> { }\n"
        assertNotNull(escapes(bare, bare, logic(plugin, extension)))
        val quiet = "build-logic/src/main/kotlin/gg/AlignPlugin.kt" to
            "package gg\n\nclass AlignPlugin : Plugin<Project> {\n    override fun apply(project: Project) {\n" +
            "        project.extensions.create(\"align\", AlignExtension::class.java)\n    }\n}\n"
        assertNull(escapes(text, text, logic(quiet, extension)))
    }

    @Test
    fun `extension registrations are read in their other forms, and a computed name escapes`() {
        val forms = listOf(
            "extensions.create<AlignExtension>(\"align\")", "getExtensions().add(AlignExtension::class.java, \"align\", ext)",
            "extensions.register 'align', AlignExtension",
        )
        for (form in forms) {
            val plugin = "build-logic/src/main/groovy/gg/AlignPlugin.groovy" to "package gg\n\nclass AlignPlugin {\n    void wire() {\n        $form\n        rootProject\n    }\n}\n"
            assertContains(assertNotNull(escapes(clean, "$clean\nalign { }\n", logic(plugin)), form), "`align`", message = form)
        }
        for (argument in listOf("name", "prefix + \"align\"", "\"\${prefix}align\"")) {
            val wire = "build-logic/src/main/kotlin/gg/Wire.kt" to "package gg\n\nfun wire() { extensions.create($argument, X::class.java); rootProject }\n"
            assertContains(assertNotNull(escapes(clean, clean, logic(wire)), argument), "computed name", message = argument)
        }
        val quiet = "build-logic/src/main/kotlin/gg/Wire.kt" to "package gg\n\nfun wire() { extensions.create(name, X::class.java) }\n"
        assertNull(escapes(clean, clean, logic(quiet)))
    }

    @Test
    fun `an extension registered by another convention script that reaches across projects flags the script`() {
        val other = "build-logic/src/main/kotlin/align.gradle.kts" to
            "val ext = extensions.create(\"align\", AlignExtension::class.java)\nafterEvaluate { ext.targets.get().forEach { rootProject.project(it) } }\n"
        val text = "$clean\nalign { targets.add(\":c\") }\n"

        assertContains(assertNotNull(escapes(text, text, logic(other))), "registered by build-logic/src/main/kotlin/align.gradle.kts")
        val declaring = "build-logic/src/main/kotlin/wide.gradle.kts" to "val everything = rootProject\n"
        assertNull(escapes("$clean\neverything\n", "$clean\neverything\n", logic(declaring)))
    }

    @Test
    fun `an import alias or a static import names the helper`() {
        val helper = "build-logic/src/main/kotlin/gg/Helper.kt" to "package gg\n\nfun alignTests(p: Any) = p.rootProject\n"
        val aliased = "import gg.alignTests as align\n$clean\nalign(this)\n"
        assertContains(assertNotNull(escapes(aliased, aliased, logic(helper))), "alignTests")

        val conf = "build-logic/src/main/java/gg/Conf.java" to
            "package gg;\n\npublic class Conf {\n    public static void alignAll(Object p) {\n        ((Project) p).getRootProject();\n    }\n}\n"
        val imported = "import gg.Conf.alignAll\n$clean\nalignAll(project)\n"
        assertContains(assertNotNull(escapes(imported, imported, logic(conf))), "gg/Conf.java")
        val groovyAlias = "import static gg.Conf.alignAll as line\n$clean\nline(project)\n"
        assertContains(assertNotNull(escapes(groovyAlias, groovyAlias, logic(conf))), "gg/Conf.java")

        val outer = "build-logic/src/main/kotlin/gg/Outer.kt" to "package gg\n\nimport gg.alignTests as hidden\n\nfun outer(p: Any) = hidden(p)\n"
        val text = "$clean\nouter(this)\n"
        assertContains(assertNotNull(escapes(text, text, logic(helper, outer))), "outer")
    }

    @Test
    fun `typed methods with type parameters, nested generics or an annotation are found under their names`() {
        val bodies = listOf(
            "    public static <T> T pick(T p) {\n",
            "    public static <T extends Comparable<T>> List<T> pick(Object p) {\n",
            "    public static Map<String, List<String>> pick(Object p) {\n",
            "    @Deprecated public static void pick(Object p) {\n",
            "    @SuppressWarnings(\"unchecked\") static <T> Map<String, T> pick(Object p) {\n",
        )
        for (body in bodies) {
            val java = "build-logic/src/main/java/gg/Tools.java" to "package gg;\n\npublic class Tools {\n$body        p.getRootProject();\n    }\n}\n"
            val text = "$clean\npick(this)\n"
            assertContains(assertNotNull(escapes(text, text, logic(java)), body), "`pick`", message = body)
        }
        val groovy = "build-logic/src/main/groovy/gg/Tools.groovy" to "package gg\n\nclass Tools {\n    static <T> T pick(T p) {\n        p.allprojects { }\n    }\n}\n"
        assertContains(assertNotNull(escapes(clean, "$clean\npick(this)\n", logic(groovy))), "`pick`")
    }

    @Test
    fun `groovy def methods are found under their names, generic or not`() {
        val bodies = listOf(
            "    def <T> T pick(Closure<T> c) {\n",
            "    def pick(c) {\n",
            "    static def <T> T pick(Closure<T> c) {\n",
            "    public static def pick(c) {\n",
            "    def T[] pick(c) {\n",
            "    def <T> T[] pick(c) {\n",
            "    def String[] pick(c) {\n",
            "    public static def String[] pick(c) {\n",
        )
        for (body in bodies) {
            val groovy = "build-logic/src/main/groovy/gg/Tools.groovy" to "package gg\n\nclass Tools {\n$body        c.allprojects { }\n    }\n}\n"
            val text = "$clean\npick(this)\n"
            assertContains(assertNotNull(escapes(text, text, logic(groovy)), body), "`pick`", message = body)
        }
    }

    @Test
    fun `typed methods are found under their names at any generic depth`() {
        fun nested(depth: Int): String = (1..depth).fold("V") { inner, level -> "M$level<K, $inner>" }
        val bodies = listOf(
            "    public static <T extends Map<K, List<V>>> void pick(Object p) {\n",
            "    Map<String, List<Map<A,B>>> pick(Object p) {\n",
        ) + (3..5).flatMap { depth ->
            listOf(
                "    public static <T extends ${nested(depth)}> void pick(Object p) {\n",
                "    @Deprecated <T extends ${nested(depth)}> final ${nested(depth)} pick(Object p) {\n",
                "    public ${nested(depth)}[] pick(Object p) {\n",
            )
        }
        for (body in bodies) {
            val java = "build-logic/src/main/java/gg/Tools.java" to "package gg;\n\npublic class Tools {\n$body        p.getRootProject();\n    }\n}\n"
            val text = "$clean\npick(this)\n"
            assertContains(assertNotNull(escapes(text, text, logic(java)), body), "`pick`", message = body)
        }
    }

    @Test
    fun `a line just under the cap goes through the typed method scan in time`() {
        for (piece in listOf("@A ", "static ", "<a>", "<<a>>", "> ", "<", "<a ")) {
            val line = piece.repeat((1995 - " pick(".length) / piece.length) + " pick("
            val helper = "build-logic/src/main/java/gg/Tools.java" to "package gg;\n\n$line\n    p.getRootProject();\n"
            val text = "$clean\npick(this)\n"
            val inLogic = logic(helper)
            assertTimeoutPreemptively(Duration.ofSeconds(10)) {
                // Called directly, not through LogicScript.of, so a stack overflow fails the test instead of being caught.
                escapes(text, text, inLogic)
            }
        }
        val statics = "build-logic/src/main/java/gg/Tools.java" to "package gg;\n\n${"static ".repeat(280)} pick(\n    p.getRootProject();\n"
        assertContains(assertNotNull(escapes("$clean\npick(this)\n", "$clean\npick(this)\n", logic(statics))), "`pick`")
    }

    @Test
    fun `cross-project tokens match in any case`() {
        for (token in listOf("merge { allProjects() }", "getAllProjects()", "subProjects { }", "RootProject", "project.getRootproject()")) {
            assertNotNull(escapes(clean, "$clean$token\n"), token)
        }
    }

    @Test
    fun `too many logic sources to follow escape`() {
        val many = (1..2001).associate { "build-logic/src/main/kotlin/gg/F$it.kt" to "package gg\n\nfun f$it() = 1\n" }
        assertNotNull(escapes(clean, clean, LogicSources(many + (path to clean), listOf("build-logic"))))
    }

    @Test
    fun `a multi line apply that changes its plugin escapes`() {
        assertNotNull(escapes("apply(\n    plugin = \"java\"\n)\n", "apply(\n    plugin = \"base\"\n)\n"))
        assertNotNull(escapes("apply plugin: 'java',\n      to: 1\n", "apply plugin: 'java',\n      to: 2\n"))
        assertNull(escapes("apply(\n    plugin = \"java\"\n)\n// a\n", "apply(\n    plugin = \"java\"\n)\n// b\n"))
    }

    @Test
    fun `a plugin applied by a value that can change on its own escapes`() {
        val computed = "val id = \"java\"\napply(plugin = id)\n"
        assertEquals("the script applies a plugin by a value it computes", escapes(computed, computed))
        assertNotNull(escapes("apply(plugin = \"ja\" + \"va\")\n", "apply(plugin = \"ja\" + \"va\")\n"))
        assertNotNull(escapes("apply plugin: id\n", "apply plugin: id\n"))
        assertNull(escapes("apply(plugin = \"java\")\napply plugin: 'base'\napply(JavaPlugin::class.java)\n", "apply(plugin = \"java\")\napply plugin: 'base'\napply(JavaPlugin::class.java)\n"))
    }

    @Test
    fun `a call to a clean helper does not escape`() {
        val helper = "build-logic/src/main/kotlin/gg/Helper.kt" to "package gg\n\nfun harmless() = 1\n"
        val text = "$clean\nharmless()\n"

        assertNull(escapes(text, text, logic(helper)))
    }

    @Test
    fun `a very long line of untrusted text escapes in time and never throws`() {
        val lines = listOf("@A ", "static ", "<a>").map { piece -> piece.repeat(100_000 / piece.length + 1) + " m(\n" }
        for (line in lines) {
            val helper = "build-logic/src/main/kotlin/gg/Helper.kt" to "package gg\n\n$line"
            val inLogic = logic(helper)
            assertTimeoutPreemptively(Duration.ofSeconds(10)) {
                assertNotNull(escapes(clean, clean, inLogic), "helper")
                assertNotNull(escapes(line, clean, logic()), "script")
                assertNotNull(LogicScript.of(path, clean, clean, inLogic).unresolved, "through the script")
            }
        }
    }

    @Test
    fun `a scan that overflows the stack leaves the script unresolved`() {
        val script = LogicScript.of(path, clean, clean, logic()) { _, _, _, _ -> throw StackOverflowError() }
        assertNotNull(script.unresolved)
        assertContains(script.unresolved.orEmpty(), "StackOverflowError")
        val failing = LogicScript.of(path, clean, clean, logic()) { _, _, _, _ -> error("boom") }
        assertNotNull(failing.unresolved)
    }

    @Test
    fun `unreadable logic or a side that cannot be read escapes`() {
        assertNotNull(escapes(clean, clean, LogicSources(null)))
        assertNotNull(escapes(null, clean))
        assertNotNull(escapes(clean, null))
    }
}
