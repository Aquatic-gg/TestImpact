package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassGraphScanner
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedScanner
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** The compiled smoke fixture classes, copied into a throwaway universe, and the change shapes the tests build. */
internal object SmokeFixtures {
    const val PACKAGE = "gg.aquatic.testimpact.smoke.fixture"
    private const val ROOT = "gg/aquatic/testimpact/smoke/fixture"

    private val classRoot: Path by lazy {
        val marker = "$ROOT/app/Main.class"
        val url = assertNotNull(SmokeFixtures::class.java.classLoader.getResource(marker), "missing $marker")
        var root = Paths.get(url.toURI())
        repeat(marker.split('/').size) { root = root.parent }
        root
    }

    fun name(path: String): String = "$PACKAGE.$path"

    /** Every compiled fixture class name, binary form. */
    val classNames: List<String> by lazy {
        val base = classRoot.resolve(ROOT)
        Files.walk(base).use { files ->
            files.filter { it.toString().endsWith(".class") }
                .map { base.relativize(it).toString().replace('\\', '/').removeSuffix(".class").replace('/', '.') }
                .map(::name).sorted().toList()
        }
    }

    /** The fixture classes in [directory], with a `plugin.yml` naming [main] when given and any extra [files]. */
    fun universe(directory: Path, main: String? = null, files: Map<String, String> = emptyMap()): List<Path> {
        val base = classRoot.resolve(ROOT)
        Files.walk(base).use { sources ->
            for (source in sources) {
                if (!source.toString().endsWith(".class")) continue
                val target = directory.resolve(classRoot.relativize(source).toString())
                target.parent.createDirectories()
                Files.copy(source, target)
            }
        }
        if (main != null) directory.resolve("plugin.yml").writeText("name: Fixture\nmain: $main\n")
        for ((path, text) in files) {
            val target = directory.resolve(path)
            target.parent.createDirectories()
            target.writeText(text)
        }
        return listOf(directory)
    }

    fun graph(universe: List<Path>): DependencyGraph =
        assertIs<ClassGraphResult.Known>(ClassGraphScanner.scan(universe)).graph

    fun inputs(universe: List<Path>): SeedInputs =
        assertIs<SeedResult.Known>(SeedScanner.scan(universe, emptyList())).inputs

    fun known(vararg files: ChangedFile): ChangeDetection = ChangeDetection.Known("main", "a", "b", files.toList())

    /** A modified production source declaring [className] below `plugin/src/main/java`. */
    fun main(className: String): ChangedFile = source("plugin/src/main/java", className)

    fun source(directory: String, className: String): ChangedFile {
        val snapshot = FileSnapshot(
            "$directory/${className.replace('.', '/')}.java",
            FileKind.SOURCE,
            classes = listOf(className),
        )
        return ChangedFile(ChangeStatus.MODIFIED, snapshot, snapshot)
    }

    fun other(path: String, kind: FileKind, resourcePath: String? = null): ChangedFile {
        val snapshot = FileSnapshot(path, kind, resourcePath = resourcePath)
        return ChangedFile(ChangeStatus.MODIFIED, snapshot, snapshot)
    }

    fun request(
        universe: List<Path>,
        detection: ChangeDetection,
        patterns: Collection<String> = emptyList(),
        red: RedState = RedState.NONE,
        dataNamed: (String) -> Boolean = { true },
    ) = SmokeRequest(universe, patterns, detection, red, dataNamed = dataNamed)

    /** What a class reaches going forward through the class graph: the oracle for which changes can matter. */
    fun forward(graph: DependencyGraph, root: String): Set<String> {
        val seen = LinkedHashSet<String>()
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty()) {
            val name = queue.removeFirst()
            if (!seen.add(name)) continue
            graph.ownedBy(graph.owner(name)).forEach(queue::add)
            graph.dependencies(name).forEach { queue.add(it.to) }
        }
        return seen
    }
}
