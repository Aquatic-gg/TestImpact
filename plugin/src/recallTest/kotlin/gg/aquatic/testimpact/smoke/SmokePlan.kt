package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.recall.MutantSampler
import gg.aquatic.testimpact.recall.SourceMutator
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * The mutants of the smoke corpus: one hand-picked change per construct the reach must follow (the corpus offers no generic
 * mutation site for a lambda body or an annotation value), plus a seeded sample of what [SourceMutator] finds anywhere.
 */
internal object SmokePlan {
    private const val GENERIC_PER_KIND = 2
    private val SKIPPED_DIRECTORIES = setOf("build", ".gradle", ".git", ".kotlin")

    private class Swap(val path: String, val find: String, val replace: String, val categories: Set<SmokeCategory>, val variant: String = "plain") {
        fun toMutant(): SmokeMutant = SmokeMutant(
            id = "$path: $find -> ${replace.replace("\n", "\\n")}",
            path = path,
            categories = categories + categoriesOf(path),
            variant = variant,
            edit = { content -> if (content.split(find).size == 2) content.replace(find, replace) else null },
        )
    }

    private const val BASE = "lib/src/main/java/lib/BasePlugin.java"
    private const val MAIN = "server/src/main/kotlin/server/Main.kt"
    private const val DEAD = "server/src/main/kotlin/server/Dead.kt"
    private const val NESTED_ENTRY = "nestedplugin/src/impl/java/impl/Entry.java"
    private const val NESTED_DEAD = "nestedplugin/src/impl/java/impl/Dead.java"
    private const val NESTED_MANIFEST = "nestedplugin/src/main/resources/META-INF/waves/loader-manifest.txt"

    private val SWAPS = listOf(
        Swap(BASE, "return \"base\";", "return \"base2\";", setOf(SmokeCategory.INHERITANCE)),
        Swap(MAIN, "= \"server\"", "= \"server2\"", setOf(SmokeCategory.INHERITANCE)),
        Swap("lib/src/main/java/lib/Constants.java", "STEP = 3;", "STEP = 4;", setOf(SmokeCategory.CONSTANT_INLINE)),
        Swap("constlib/src/main/kotlin/constlib/Limits.kt", "MAX = 5", "MAX = 6", setOf(SmokeCategory.CONSTANT_INLINE)),
        Swap(
            "constlib/src/main/kotlin/constlib/Limits.kt", "const val MAX = 5", "const val MAX = 5\n    const val SPARE = 1",
            setOf(SmokeCategory.CONSTANT_INLINE),
        ),
        Swap(MAIN, "{ it * Limits.MAX + Constants.STEP }", "{ it * Limits.MAX - Constants.STEP }", setOf(SmokeCategory.LAMBDA)),
        Swap(MAIN, "\"anon\"", "\"anon2\"", setOf(SmokeCategory.INNER_NESTED)),
        Swap(MAIN, "\"inner:\"", "\"inner2:\"", setOf(SmokeCategory.INNER_NESTED)),
        Swap(MAIN, "= \"nested\"", "= \"nested2\"", setOf(SmokeCategory.INNER_NESTED)),
        Swap("server/src/main/kotlin/server/Util.kt", "\"n=\"", "\"m=\"", setOf(SmokeCategory.FILE_FACADE)),
        Swap("lib/src/main/java/lib/Greeting.java", "\"hello \"", "\"hi \"", setOf(SmokeCategory.DEFAULT_METHOD)),
        Swap("server/src/main/kotlin/server/Annotated.kt", "@Marker(\"smoke\")", "@Marker(\"smoke2\")", setOf(SmokeCategory.ANNOTATION)),
        Swap("lib/src/main/java/lib/Marker.java", "RetentionPolicy.RUNTIME", "RetentionPolicy.CLASS", setOf(SmokeCategory.ANNOTATION)),
        Swap("shared/src/main/java/shared/Shared.java", "\"[\" + text + \"]\"", "\"(\" + text + \")\"", emptySet()),
        Swap("server/src/main/resources/plugin.yml", "name: SmokeServer", "name: SmokeServer2", setOf(SmokeCategory.RESOURCE)),
        Swap("server/src/main/resources/plugin.yml", "modules: server.mod.Extra", "modules: server.mod.Extra, server.mod.Extra", setOf(SmokeCategory.RESOURCE)),
        Swap("server/src/main/kotlin/server/mod/Extra.kt", "\"extra:\"", "\"extra2:\"", setOf(SmokeCategory.RESOURCE)),
        Swap("lib/build.gradle.kts", "description = \"smoke lib\"", "description = \"smoke lib2\"", emptySet()),
        Swap("server/build.gradle.kts", "description = \"smoke server\"", "description = \"smoke server2\"", emptySet()),
        Swap("shared/build.gradle.kts", "description = \"smoke shared\"", "description = \"smoke shared2\"", emptySet()),
        Swap("testonly/src/main/java/testonly/Helper.java", "Collections.sort(copy);", "Collections.sort(copy, Collections.reverseOrder());", emptySet()),
        Swap("testonly/src/main/java/testonly/Helper.java", "return copy;", "return null;", emptySet()),
        Swap("lib/src/test/java/lib/StepCheck.java", "\"step\"", "\"step2\"", emptySet()),
        Swap("harness/src/smokeTest/kotlin/harness/SmokeTest.kt", "|nested|annotated", "|nested2|annotated", emptySet()),
        Swap("harness/src/main/kotlin/harness/Expectations.kt", "\"extra:[mod]\"", "\"extra2:[mod]\"", emptySet()),
        Swap(DEAD, "\"dead\"", "\"dead2\"", emptySet()),
        Swap("docs/guide.md", "no build reads this file", "no build reads this file at all", emptySet()),
        Swap("dyn/src/main/java/dyn/Hidden.java", "\"hidden\"", "\"hidden2\"", emptySet(), variant = "dyn"),
        Swap(NESTED_ENTRY, "\"entry:\"", "\"entry2:\"", emptySet(), variant = "nested"),
        Swap(NESTED_ENTRY, "\"lambda\"", "\"lambda2\"", setOf(SmokeCategory.LAMBDA), variant = "nested"),
        Swap("nestedplugin/src/impl/java/impl/Used.java", "\"used\"", "\"used2\"", emptySet(), variant = "nested"),
        Swap(NESTED_DEAD, "\"dead\"", "\"dead2\"", emptySet(), variant = "nested"),
        Swap("nestedplugin/src/main/java/nested/Loader.java", "\"nested:\"", "\"nested2:\"", emptySet(), variant = "nested"),
        Swap(NESTED_MANIFEST, "entrypoint impl.Entry", "entrypoint impl.Dead", setOf(SmokeCategory.RESOURCE), variant = "nested"),
        Swap("nestedplugin/src/impl/java/impl/sub/Near.java", "\"near\"", "\"near2\"", setOf(SmokeCategory.DYNAMIC_SCOPE), variant = "nested"),
        Swap("nestedplugin/src/impl/java/other/Far.java", "\"far\"", "\"far2\"", setOf(SmokeCategory.DYNAMIC_SCOPE), variant = "nested"),
        Swap(NESTED_MANIFEST, "waves-loader-manifest 1", "waves-loader-manifest one", setOf(SmokeCategory.DYNAMIC_SCOPE), variant = "nested"),
        Swap("nestedplugin/src/main/resources/plugin.yml", "name: SmokeNested", "name: SmokeNested2", setOf(SmokeCategory.RESOURCE), variant = "nested"),
    )

    /** The hand written swaps inside the nested implementation jar or its loader; the recall test asserts that all are planned. */
    val NESTED_SWAPS: Int = SWAPS.count { it.variant == "nested" }

    fun categoriesOf(path: String): Set<SmokeCategory> = buildSet {
        if (path.startsWith("lib/") || path.startsWith("constlib/") || path.startsWith("testonly/")) add(SmokeCategory.MULTI_MODULE)
        if (path.startsWith("shared/")) add(SmokeCategory.INCLUDED_BUILD)
        if ("/src/main/resources/" in "/$path") add(SmokeCategory.RESOURCE)
        if (path.endsWith(".gradle.kts")) add(SmokeCategory.BUILD_SCRIPT)
        if ("/src/test/" in "/$path") add(SmokeCategory.TEST_ONLY)
        if (path == DEAD || path == NESTED_DEAD) add(SmokeCategory.DEAD_CLASS)
        if (path.startsWith("nestedplugin/")) add(SmokeCategory.NESTED_JAR)
        if (path.startsWith("docs/")) add(SmokeCategory.DOCS)
        if (path.startsWith("dyn/")) add(SmokeCategory.DYNAMIC)
        // The helper library is harness code: the smoke JVM calls it, no server does.
        if (path.startsWith("harness/") || path.startsWith("testonly/")) add(SmokeCategory.HARNESS)
    }

    /** A file that is no class, so a change of it needs a run whatever the classes say: a build script, a build property or a classpath resource. */
    fun isNonClassInput(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name.endsWith(".gradle.kts") || name.endsWith(".gradle") || name.endsWith(".properties") || name.endsWith(".toml") ||
            SmokeCategory.RESOURCE in categoriesOf(path)
    }

    fun build(root: Path, seed: Long): List<SmokeMutant> {
        val hand = SWAPS.map { it.toMutant() }
        val candidates = Files.walk(root).use { stream ->
            stream.filter { Files.isRegularFile(it) && SKIPPED_DIRECTORIES.none { skipped -> root.relativize(it).any { part -> part.toString() == skipped } } }
                .toList()
        }.flatMap { file ->
            val relative = root.relativize(file).joinToString("/")
            SourceMutator.enumerate(relative, String(Files.readAllBytes(file), StandardCharsets.UTF_8))
        }
        val generic = MutantSampler.sample(candidates, seed, GENERIC_PER_KIND).map { mutant ->
            SmokeMutant(
                id = mutant.id,
                path = mutant.path,
                categories = categoriesOf(mutant.path),
                variant = when {
                    mutant.path.startsWith("dyn/") -> "dyn"
                    mutant.path.startsWith("nestedplugin/") -> "nested"
                    else -> "plain"
                },
                edit = { content -> SourceMutator.apply(content, mutant) },
            )
        }
        return (hand + generic).distinctBy { it.id }
    }
}
