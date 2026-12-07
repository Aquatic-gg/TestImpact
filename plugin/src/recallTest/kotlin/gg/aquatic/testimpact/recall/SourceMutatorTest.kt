package gg.aquatic.testimpact.recall

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceMutatorTest {
    private val javaPath = "app/src/main/java/A.java"
    private val kotlinPath = "core/src/main/kotlin/B.kt"

    private val java = """
        // recall-scenario: demo
        public class A {
            public boolean ok(int x) {
                if (x > 0 && check(x)) {
                    return true;
                }
                return false;
            }
            String name() {
                return "n" + 1;
            }
            void run() {
                log.info("if (x)");
                helper.call(1, 2);
            }
            static final int MAX = 5;
            static final String TAG = "t";
        }
    """.trimIndent() + "\n"

    private val kotlin = """
        // recall-scenario: ktdemo
        const val LIMIT = 10
        interface Base { fun hook(): Boolean }
        class Impl : Base {
            override fun hook(): Boolean {
                if (LIMIT > 5) return true
                return false
            }
            fun size(): Int = compute(3)
            fun label(): String? = null
            fun other(): Unit {
                println("x")
            }
        }
    """.trimIndent() + "\n"

    private fun mutant(kind: MutantKind, path: String, line: Int) = Mutant(kind, path, line)

    private fun applied(content: String, kind: MutantKind, path: String, line: Int): String =
        assertNotNull(SourceMutator.apply(content, mutant(kind, path, line)), "$kind at $path:$line").lines()[line - 1]

    @Test
    fun `java mutants are enumerated with the scenario tag`() {
        val found = SourceMutator.enumerate(javaPath, java)
        val expected = setOf(
            mutant(MutantKind.NEGATE_CONDITION, javaPath, 4),
            mutant(MutantKind.RETURN_DEFAULT, javaPath, 5),
            mutant(MutantKind.RETURN_DEFAULT, javaPath, 10),
            mutant(MutantKind.REMOVE_CALL, javaPath, 13),
            mutant(MutantKind.REMOVE_CALL, javaPath, 14),
            mutant(MutantKind.CHANGE_CONSTANT, javaPath, 16),
            mutant(MutantKind.CHANGE_CONSTANT, javaPath, 17),
        ).map { it.copy(scenario = "demo") }.toSet()
        assertEquals(expected, found.toSet())
    }

    @Test
    fun `java mutations rewrite exactly the matched text`() {
        assertEquals("        if (!(x > 0 && check(x))) {", applied(java, MutantKind.NEGATE_CONDITION, javaPath, 4).trimEnd())
        assertEquals("            return false;", applied(java, MutantKind.RETURN_DEFAULT, javaPath, 5))
        assertEquals("""        return "";""", applied(java, MutantKind.RETURN_DEFAULT, javaPath, 10).trim().let { "        $it" })
        assertEquals("""        ; // recall-mutant: removed call""", applied(java, MutantKind.REMOVE_CALL, javaPath, 14).let { "        ${it.trim()}" })
        assertEquals("    static final int MAX = 6;", applied(java, MutantKind.CHANGE_CONSTANT, javaPath, 16))
        assertEquals("""    static final String TAG = "t#";""", applied(java, MutantKind.CHANGE_CONSTANT, javaPath, 17))
    }

    @Test
    fun `kotlin override lines are inherited changes and never plain negations`() {
        val kinds = SourceMutator.enumerate(kotlinPath, kotlin).associate { it.line to it.kind }
        assertEquals(MutantKind.CHANGE_CONSTANT, kinds[2])
        assertEquals(MutantKind.CHANGE_INHERITED, kinds[6])
        assertEquals(MutantKind.RETURN_DEFAULT, kinds[9])
        assertEquals(MutantKind.REMOVE_CALL, kinds[12])
        assertNull(kinds[7], "return false is already the default")
        assertNull(kinds[10], "a null default of a nullable type is already null")
        assertEquals("        if (!(LIMIT > 5)) return true", applied(kotlin, MutantKind.CHANGE_INHERITED, kotlinPath, 6))
        assertEquals("    fun size(): Int = 0", applied(kotlin, MutantKind.RETURN_DEFAULT, kotlinPath, 9))
        assertEquals("const val LIMIT = 11", applied(kotlin, MutantKind.CHANGE_CONSTANT, kotlinPath, 2))
    }

    @Test
    fun `nested parentheses and strings holding if are handled`() {
        val source = "class C {\n    boolean f() {\n        if (a(b(c)) && d) { return true; }\n        s(\"if (x)\");\n        return x;\n    }\n}\n"
        val path = "m/src/main/java/C.java"
        assertEquals("        if (!(a(b(c)) && d)) { return true; }", applied(source, MutantKind.NEGATE_CONDITION, path, 3))
        assertNull(SourceMutator.apply(source, mutant(MutantKind.NEGATE_CONDITION, path, 4)))
    }

    @Test
    fun `unsupported return types and non call lines offer nothing`() {
        val source = "class C {\n    List<String> items() {\n        return list;\n    }\n    void f() {\n        x = g(1);\n        return;\n    }\n}\n"
        assertEquals(emptyList(), SourceMutator.enumerate("m/src/main/java/C.java", source))
    }

    @Test
    fun `a call continuing an expression is not removed`() {
        val source = "class C {\n    fun f() {\n        call(\n            a(1),\n            b(2)\n        )\n    }\n}\n"
        val removed = SourceMutator.enumerate("m/src/main/kotlin/C.kt", source).filter { it.kind == MutantKind.REMOVE_CALL }
        assertEquals(emptyList(), removed)
    }

    @Test
    fun `line endings survive and only the mutated line changes`() {
        val crlf = java.replace("\n", "\r\n")
        val mutated = assertNotNull(SourceMutator.apply(crlf, mutant(MutantKind.CHANGE_CONSTANT, javaPath, 16)))
        val before = crlf.split("\r\n")
        val after = mutated.split("\r\n")
        assertEquals(before.size, after.size)
        assertEquals(listOf(15), before.indices.filter { before[it] != after[it] })
        assertTrue('\n' !in mutated.replace("\r\n", ""), "no bare line feed introduced")
    }

    @Test
    fun `backslash paths give the same ids as slash paths`() {
        val slash = SourceMutator.enumerate(javaPath, java).map { it.id }
        val backslash = SourceMutator.enumerate(javaPath.replace('/', '\\'), java).map { it.id }
        assertEquals(slash, backslash)
    }

    @Test
    fun `resources offer their first value only`() {
        val properties = "# comment\n\nkey=value\nother=2\n"
        val path = "core/src/main/resources/messages.properties"
        assertEquals(listOf(3), SourceMutator.enumerate(path, properties).map { it.line })
        assertEquals("key=value#", applied(properties, MutantKind.CHANGE_RESOURCE, path, 3))
        assertNull(SourceMutator.apply(properties, mutant(MutantKind.CHANGE_RESOURCE, path, 4)))

        val yaml = "root:\n  name: \"x\"\n"
        assertEquals("  name: \"x#\"", applied(yaml, MutantKind.CHANGE_RESOURCE, "m/src/main/resources/a.yml", 2))

        val json = "{\n  \"a\": \"b\",\n  \"c\": 1\n}\n"
        assertEquals("  \"a\": \"b#\",", applied(json, MutantKind.CHANGE_RESOURCE, "m/src/main/resources/a.json", 2))

        assertEquals("hello#", applied("\nhello\n", MutantKind.CHANGE_RESOURCE, "m/src/main/resources/a.txt", 2))
    }

    @Test
    fun `a marked resource outside the source tree is mutated and an unmarked one is not`() {
        val marked = "# recall-scenario: copied\nmax=8\n"
        val path = "api/config/api/limits.properties"
        assertEquals(listOf(2), SourceMutator.enumerate(path, marked).map { it.line })
        assertEquals("max=8#", applied(marked, MutantKind.CHANGE_RESOURCE, path, 2))
        assertEquals(emptyList(), SourceMutator.enumerate(path, "max=8\n"))
        assertEquals(emptyList(), SourceMutator.enumerate("api/config/data.bin", marked))
    }

    @Test
    fun `a marked script line changes its last quoted value or integer`() {
        val path = "core/build.gradle.kts"
        val script = "plugins { }\ntasks.test { systemProperty(\"k\", \"hello\") } // recall-mutant: why\nval limit = 4 // recall-mutant\nval x = \"y\"\n"
        assertEquals(listOf(2, 3), SourceMutator.enumerate(path, script).map { it.line })
        assertEquals(setOf(MutantKind.CHANGE_BUILD_SCRIPT), SourceMutator.enumerate(path, script).map { it.kind }.toSet())
        assertEquals(
            "tasks.test { systemProperty(\"k\", \"hello#\") } // recall-mutant: why",
            applied(script, MutantKind.CHANGE_BUILD_SCRIPT, path, 2),
        )
        assertEquals("val limit = 5 // recall-mutant", applied(script, MutantKind.CHANGE_BUILD_SCRIPT, path, 3))
        assertNull(SourceMutator.apply(script, mutant(MutantKind.CHANGE_BUILD_SCRIPT, path, 4)))
        assertNull(SourceMutator.apply(script, mutant(MutantKind.CHANGE_RESOURCE, path, 2)))
    }

    @Test
    fun `a marked dependency line becomes a comment and is no value mutant`() {
        val path = "app/build.gradle.kts"
        val script = "dependencies {\n    testRuntimeOnly(project(\":core\")) // recall-mutant-dependency\n}\n"
        val mutants = SourceMutator.enumerate(path, script)
        assertEquals(listOf(MutantKind.CHANGE_BUILD_DEPENDENCY), mutants.map { it.kind })
        assertEquals(listOf(2), mutants.map { it.line })
        assertEquals("    // recall-mutant-dependency: removed", applied(script, MutantKind.CHANGE_BUILD_DEPENDENCY, path, 2))
        assertNull(SourceMutator.apply(script, mutant(MutantKind.CHANGE_BUILD_SCRIPT, path, 2)))
        assertNull(SourceMutator.apply(script, mutant(MutantKind.CHANGE_BUILD_DEPENDENCY, path, 1)))
    }

    @Test
    fun `a script without the marker is not mutated and a plain gradle file is not a script`() {
        assertEquals(emptyList(), SourceMutator.enumerate("core/build.gradle.kts", "val x = \"y\"\n"))
        assertEquals(emptyList(), SourceMutator.enumerate("core/build.gradle", "val x = \"y\" // recall-mutant\n"))
    }

    @Test
    fun `a marked line of a convention plugin or an applied script is its own kind`() {
        val script = "tasks.withType(Test).configureEach {\n    systemProperty \"corpus.flag\", \"on\" // recall-mutant: why\n}\n"
        val paths = listOf(
            "build-logic/src/main/groovy/corpus.flagged.gradle",
            "build-logic/conventions/src/main/groovy/corpus.nested.gradle",
            "gradle/corpus-extra.gradle",
        )
        for (path in paths) {
            assertEquals(listOf(MutantKind.CHANGE_CONVENTION_PLUGIN), SourceMutator.enumerate(path, script).map { it.kind }, path)
            assertEquals(
                "    systemProperty \"corpus.flag\", \"on#\" // recall-mutant: why",
                applied(script, MutantKind.CHANGE_CONVENTION_PLUGIN, path, 2),
            )
            assertNull(SourceMutator.apply(script, mutant(MutantKind.CHANGE_BUILD_SCRIPT, path, 2)))
        }
        assertEquals(emptyList(), SourceMutator.enumerate("build-logic/build.gradle", "plugins { }\n"))
        assertEquals(emptyList(), SourceMutator.enumerate("docs/other.gradle", script))
    }

    @Test
    fun `a data file beside the sources is its own kind and a resource keeps its kind`() {
        val path = "core/src/test/data/expected.json"
        val json = "{\n  \"status\": \"ok\"\n}\n"
        assertEquals(listOf(MutantKind.CHANGE_DATA_FILE), SourceMutator.enumerate(path, json).map { it.kind })
        assertEquals("  \"status\": \"ok#\"", applied(json, MutantKind.CHANGE_DATA_FILE, path, 2))
        assertNull(SourceMutator.apply(json, mutant(MutantKind.CHANGE_RESOURCE, path, 2)))

        val notes = "api/src/main/docs/notes.md"
        assertEquals(listOf(MutantKind.CHANGE_DATA_FILE), SourceMutator.enumerate(notes, "Notes\n").map { it.kind })
        assertEquals(listOf(MutantKind.CHANGE_RESOURCE), SourceMutator.enumerate("m/src/main/resources/a.txt", "x\n").map { it.kind })
        assertEquals(emptyList(), SourceMutator.enumerate("docs/notes.md", "Notes\n"))
        assertEquals(emptyList(), SourceMutator.enumerate("m/src/test/data/a.properties", "k=v\n"))
    }

    @Test
    fun `an api dump and a jmh budget file are data file mutants and a stray api file is not`() {
        val dump = "api/api/api.api"
        assertEquals(listOf(MutantKind.CHANGE_DATA_FILE), SourceMutator.enumerate(dump, "public final class api/Greeter {\n}\n").map { it.kind })
        assertEquals(listOf(MutantKind.CHANGE_DATA_FILE), SourceMutator.enumerate("lib/api/jvm/lib.api", "x\n").map { it.kind })
        assertEquals(listOf(MutantKind.CHANGE_DATA_FILE), SourceMutator.enumerate("core/src/jmh/budgets.json", "{\n  \"a\": \"1\"\n}\n").map { it.kind })
        assertEquals(emptyList(), SourceMutator.enumerate("api.api", "x\n"))
        assertEquals(emptyList(), SourceMutator.enumerate("core/docs/x.api", "x\n"))
        assertEquals(emptyList(), SourceMutator.enumerate("core/src/main/api/x.api", "x\n"))
    }

    @Test
    fun `a marked class declaration is deleted and an unmarked one is not`() {
        val path = "core/src/main/kotlin/named/Doomed.kt"
        val source = "package named\n\nclass Doomed // recall-mutant-delete-class\n\nclass Neighbour\n"
        assertEquals(listOf(MutantKind.DELETE_CLASS), SourceMutator.enumerate(path, source).map { it.kind })
        assertEquals("// recall-mutant-delete-class: removed", applied(source, MutantKind.DELETE_CLASS, path, 3))
        assertNull(SourceMutator.apply(source, mutant(MutantKind.DELETE_CLASS, path, 5)))
        val two = "class A; class B // recall-mutant-delete-class\n"
        assertEquals(emptyList(), SourceMutator.enumerate(path, two))
    }

    @Test
    fun `files outside main sources and resources are not mutated`() {
        assertEquals(emptyList(), SourceMutator.enumerate("m/src/test/java/A.java", java))
        assertEquals(emptyList(), SourceMutator.enumerate("m/src/test/resources/a.properties", "k=v\n"))
        assertEquals(emptyList(), SourceMutator.enumerate("m/src/main/resources/a.bin", "k=v\n"))
        assertTrue(SourceMutator.enumerate("m/src/testFixtures/java/F.java", java).isNotEmpty())
    }
}
