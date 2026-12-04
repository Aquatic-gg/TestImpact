package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.internal.classfile.ClassBytes
import gg.aquatic.testimpact.seed.ResourceFacts
import gg.aquatic.testimpact.seed.SeedFacts
import gg.aquatic.testimpact.seed.SeedFixtures
import gg.aquatic.testimpact.seed.SeedFixtures.name
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.seed.SeedKind
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.seed.internal.ResourceTokens
import gg.aquatic.testimpact.seed.internal.SeedFactsReader
import gg.aquatic.testimpact.select.internal.FactsBuilder.graph
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TestSelectorResourceTest {

    private val testRoot = Path.of("test-root")
    private val otherRoot = Path.of("other-root")
    private val input = TestTaskInput(
        ":m:test",
        listOf(testRoot),
        listOf(otherRoot),
        TestFrameworkKind.JUNIT_PLATFORM,
        listOf("org.junit.jupiter.engine.JupiterTestEngine"),
        emptySet(),
    )
    private val scan: (List<Path>) -> ClassGraphResult =
        { roots -> ClassGraphResult.Known(if (roots == listOf(testRoot)) SeedFixtures.classGraph else graph()) }

    private val res = "gg/aquatic/testimpact/seed/fixture/res"
    private val extra = listOf(
        "static.txt",
        "plugin.yml",
        "META-INF/services/x.Y",
        "db/migration/V1__init.sql",
        "other/dir/static.txt",
        "$res/dynamic.txt",
    ).map { ResourceFacts(it, emptyList(), false) }

    private val relativeLoader = name("res.RelativeLoader")
    private val dynamicLoader = name("res.DynamicLoader")

    // The relative loader names the file by its bare name and the dynamic one holds the directory as a prefix: looser
    // forms that keep a resource of the package unattributed.
    private val exactClasses = SeedFixtures.inputs.classes.filter { it.name != relativeLoader && it.name != dynamicLoader }
    private val onRoot = (SeedFixtures.inputs.resources + extra).map { it.copy(onClassRoot = true) }

    private fun select(
        vararg paths: String,
        classes: List<SeedFacts> = exactClasses,
        resources: List<ResourceFacts> = onRoot,
    ): Selection {
        val seeds = SeedSet(listOf(Seed("change.txt", emptyList(), emptyList(), resources = paths.toList())))
        val inputs = SeedInputs(classes, resources)
        return TestSelector.select(input, seeds, scan, SeedRules.NONE) { SeedResult.Known(inputs) }
    }

    private fun unmapped(
        vararg paths: String,
        classes: List<SeedFacts> = exactClasses,
        resources: List<ResourceFacts> = onRoot,
    ): Selection.Unknown {
        val unknown = assertIs<Selection.Unknown>(select(*paths, classes = classes, resources = resources))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, unknown.reason)
        assertContains(unknown.detail, "change.txt")
        return unknown
    }

    private fun unmappedWithLiteral(literal: String) {
        val other = SeedFacts("other.Reader", listOf(literal), dynamic = false, loadsResources = false, provides = emptyList())
        assertContains(unmapped("$res/static.txt", classes = exactClasses + other).detail, "no known reader")
    }

    @Test
    fun `a resource that only a source folder holds runs in full`() {
        val sourceOnly = onRoot.map { if (it.path == "$res/static.txt") it.copy(onClassRoot = false) else it }
        assertContains(unmapped("$res/static.txt", resources = sourceOnly).detail, "no entry")
    }

    @Test
    fun `a bare name loader keeps the resource in a full run`() {
        assertContains(
            unmapped("$res/static.txt", classes = SeedFixtures.inputs.classes).detail,
            "no known reader",
        )
    }

    @Test
    fun `a loader that builds the name under the directory keeps its package in a full run`() {
        val classes = exactClasses + SeedFixtures.inputs.classes.filter { it.name == dynamicLoader }
        assertContains(unmapped("$res/static.txt", classes = classes).detail, "no known reader")
    }

    @Test
    fun `a class reading the resource by a source path runs in full`() = unmappedWithLiteral("src/main/resources/$res/static.txt")

    @Test
    fun `a class reading the resource with a classpath prefix runs in full`() = unmappedWithLiteral("classpath:$res/static.txt")

    @Test
    fun `a class reading the resource without its extension runs in full`() = unmappedWithLiteral("$res/static")

    @Test
    fun `a class listing the directory of the resource runs in full`() {
        unmappedWithLiteral("src/main/resources/$res")
        unmappedWithLiteral("$res/")
    }

    @Test
    fun `a class walking a resource root or a directory above the resource runs in full`() {
        unmappedWithLiteral("src/main/resources")
        unmappedWithLiteral("build/resources/test")
        unmappedWithLiteral("gg/aquatic")
        unmappedWithLiteral("gg.aquatic.testimpact.seed.fixture")
        val walker = SeedFacts("other.Walker", emptyList(), false, false, emptyList(), words = listOf("main", "resources", "src"))
        assertContains(unmapped("$res/static.txt", classes = exactClasses + walker).detail, "no known reader")
    }

    @Test
    fun `a class naming the resource by a pattern or a format runs in full`() {
        unmappedWithLiteral("$res/*.txt")
        unmappedWithLiteral("classpath*:gg/aquatic/**/*.txt")
        unmappedWithLiteral("$res/%s.txt")
        unmappedWithLiteral("%s.txt")
    }

    @Test
    fun `a class naming the resource by a path inside a longer text runs in full`() {
        val text = SeedFacts("other.Text", emptyList(), false, false, emptyList(), mentions = listOf("src/main/resources/$res"))
        assertContains(unmapped("$res/static.txt", classes = exactClasses + text).detail, "no known reader")
    }

    private fun read(name: String, strings: List<String> = emptyList(), values: List<String> = emptyList()): SeedFacts {
        val b = ClassBytes()
        val self = b.classRef(name.replace('.', '/'))
        strings.forEach { b.string(it) }
        values.forEach { b.utf8(it) }
        return SeedFactsReader.read(b.classFile(self))
    }

    @Test
    fun `a class that is no loader naming the resource in a glued text, an annotation value, a pattern or a split root runs in full`() {
        val readers = listOf(
            read("other.Glued", strings = listOf("limits.file=$res/static.txt")),
            read("other.Csv", values = listOf("src/test/resources/$res/static.txt, 3")),
            read("other.Json", strings = listOf("{\"file\":\"classpath:$res/static.txt\",\"n\":1}")),
            read("other.Recipe", strings = listOf("\u0001/static.\u0001")),
            read("other.Glob", strings = listOf("$res/*.{yml,txt}")),
            read("other.Regex", strings = listOf("gg/aquatic/.*/static\\.txt")),
            read("other.Dotted", strings = listOf("gg.aquatic.testimpact.seed.fixture.res.static.txt")),
            read("other.Walker", strings = listOf("src", "main/resources")),
            read("other.Parent", strings = listOf("$res/../res/static.txt")),
            read("other.DefaultValue", values = listOf("\${static.file:classpath:$res/static.txt}")),
            read("other.DefaultConstant", strings = listOf("\${static.file:classpath:$res/static.txt}")),
            read("other.DefaultDirectory", strings = listOf("\${static.dir:$res}")),
            read("other.Between", strings = listOf("%s/fixture/res/%s")),
            read("other.BetweenGlob", strings = listOf("**/res/static*")),
            read("other.Map", strings = listOf("{file=$res/static.txt, n=1}")),
            read("other.Fragment", strings = listOf("classpath:$res/static.txt#/definitions/x")),
            read("other.Served", strings = listOf("http://localhost:8080/$res/static.txt")),
            read("other.ServedDirectory", strings = listOf("http://localhost:8080/$res")),
        )
        for (reader in readers) {
            assertFalse(reader.loadsResources, reader.name)
            assertContains(unmapped("$res/static.txt", classes = exactClasses + reader).detail, "no known reader")
        }
        val unrelated = read(
            "other.Unrelated",
            strings = listOf(
                "limits.file=conf/other.txt", "*.{yml,json}", "conf/.*\\.txt", "\${x.file:classpath:conf/other.txt}", "%s/conf/%s",
                "https://acme.com/res/static.txt", "http://localhost:8080/gg/aquatic",
            ),
            values = listOf("src/test/resources/x.csv, 3", "\${y.file:conf/y.txt}"),
        )
        val known = select("$res/static.txt", classes = exactClasses + unrelated)
        assertIs<Selection.Known>(known, (known as? Selection.Unknown)?.detail)
    }

    @Test
    fun `a resource another descriptor names runs in full`() {
        val application = ResourceFacts("application.yml", emptyList(), true, true, listOf("classpath:$res/static.txt"))
        assertContains(unmapped("$res/static.txt", resources = onRoot + application).detail, "no known reader")
        val unrelated = ResourceFacts("application.yml", listOf("org.other.Thing"), true, true, listOf("conf/other.txt"))
        assertIs<Selection.Known>(select("$res/static.txt", resources = onRoot + unrelated))
        val defaulted = ResourceFacts("application.yml", emptyList(), true, true, ResourceTokens.paths("templates: \${TPL:$res}\n".toByteArray()))
        assertContains(unmapped("$res/static.txt", resources = onRoot + defaulted).detail, "no known reader")
    }

    @Test
    fun `a text resource too large to keep runs every resource change in full`() {
        val fixture = ResourceFacts("fixtures/numbers.csv", emptyList(), false, true, opaque = true)
        assertContains(unmapped("$res/static.txt", resources = onRoot + fixture).detail, "no known reader")
    }

    @Test
    fun `a file named like a class of its package selects the tests that reach the class`() {
        val mapper = ResourceFacts("$res/NoLoader.xml", emptyList(), true, true)
        val validator = SeedFacts("other.Validator", listOf("/$res/NoLoader.xml"), false, false, emptyList())
        val known = assertIs<Selection.Known>(select("$res/NoLoader.xml", classes = exactClasses + validator, resources = onRoot + mapper))
        val selected = assertNotNull(known.tests.singleOrNull { it.className == name("res.NoLoaderCheck") })
        assertContains(selected.path.seedKinds.values, SeedKind.RESOURCE_NAME)
        assertEquals("/$res/NoLoader.xml", selected.path.start)
    }

    @Test
    fun `a resource read by a holder in its package selects the test of the holder`() {
        val known = assertIs<Selection.Known>(select("$res/static.txt"))
        val selected = assertNotNull(known.tests.singleOrNull { it.className == name("res.StaticLoaderCheck") })
        assertEquals(SelectReason.REACHED, selected.reason)
        assertContains(selected.path.seedKinds.values, SeedKind.RESOURCE_NAME)
        assertEquals("/$res/static.txt", selected.path.start)
        assertTrue(known.tests.size < known.candidateCount, "the selection must be narrower than every candidate")
    }

    @Test
    fun `a windows path selects like a slash path`() {
        val known = assertIs<Selection.Known>(select("gg\\aquatic\\testimpact\\seed\\fixture\\res\\static.txt"))
        assertNotNull(known.tests.singleOrNull { it.className == name("res.StaticLoaderCheck") })
    }

    @Test
    fun `a resource without an entry on the roots runs in full`() {
        assertContains(unmapped("$res/missing.txt").detail, "no entry")
    }

    @Test
    fun `a renamed or deleted resource runs in full when one side has no entry`() {
        unmapped("$res/static.txt", "$res/old-name.txt")
    }

    @Test
    fun `a root level resource runs in full even when a class names it`() {
        assertContains(unmapped("static.txt").detail, "package")
        unmapped("plugin.yml")
    }

    @Test
    fun `library conventions outside a package run in full`() {
        unmapped("META-INF/services/x.Y")
        unmapped("db/migration/V1__init.sql")
    }

    @Test
    fun `a directory that is no package of a scanned class runs in full`() {
        unmapped("other/dir/static.txt")
    }

    @Test
    fun `a resource only a computed loader may read runs in full`() {
        assertContains(unmapped("$res/dynamic.txt").detail, "no known reader")
    }

    @Test
    fun `a resource nobody names runs in full although loaders exist`() {
        assertContains(unmapped("$res/orphan.txt").detail, "no known reader")
    }

    @Test
    fun `a failing guard on any resource of the seed runs in full`() {
        unmapped("$res/static.txt", "$res/missing.txt")
    }

    private val packaged = onRoot.filter { it.path != "static.txt" }

    private fun selectOther(
        vararg paths: String,
        resources: List<ResourceFacts> = packaged,
        gone: List<String> = emptyList(),
    ): Selection {
        val seeds = SeedSet(emptyList(), others = listOf(OtherChange("config.txt", paths.toList(), gone)))
        val inputs = SeedInputs(exactClasses, resources)
        return TestSelector.select(input, seeds, scan, SeedRules.NONE) { SeedResult.Known(inputs) }
    }

    @Test
    fun `a file outside the roots that ends with an entry selects like that resource`() {
        val known = assertIs<Selection.Known>(selectOther("config/$res/static.txt"))
        val selected = assertNotNull(known.tests.singleOrNull { it.className == name("res.StaticLoaderCheck") })
        assertEquals("/$res/static.txt", selected.path.start)
        assertEquals("config.txt", selected.path.origin)
        assertTrue(known.tests.size < known.candidateCount)
    }

    @Test
    fun `a windows path of a file outside the roots matches like a slash path`() {
        val known = assertIs<Selection.Known>(selectOther("config\\gg\\aquatic\\testimpact\\seed\\fixture\\res\\static.txt"))
        assertNotNull(known.tests.singleOrNull { it.className == name("res.StaticLoaderCheck") })
    }

    @Test
    fun `a moved file outside the roots whose other side has no entry runs in full`() {
        val unknown = assertIs<Selection.Unknown>(selectOther("new/$res/static.txt", "old/place.txt", gone = listOf("old/place.txt")))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, unknown.reason)
        assertContains(unknown.detail, "no entry")
    }

    @Test
    fun `a renamed copied resource runs in full`() {
        val unknown = assertIs<Selection.Unknown>(
            selectOther("config/$res/gone.txt", "config/$res/static.txt", gone = listOf("config/$res/gone.txt")),
        )
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, unknown.reason)
    }

    @Test
    fun `a deleted file outside the roots that lay in the directory of an entry runs in full`() {
        val unknown = assertIs<Selection.Unknown>(selectOther("config/$res/gone.txt", gone = listOf("config/$res/gone.txt")))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, unknown.reason)
    }

    @Test
    fun `a deleted root level copied file runs in full`() {
        val unknown = assertIs<Selection.Unknown>(selectOther("config/banner.txt", gone = listOf("config/banner.txt")))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, unknown.reason)
        assertContains(unknown.detail, "config.txt")
    }

    @Test
    fun `a deleted copied file that was the only resource of the roots runs in full`() {
        val unknown = assertIs<Selection.Unknown>(
            selectOther("api/config/$res/limits.properties", resources = emptyList(), gone = listOf("api/config/$res/limits.properties")),
        )
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, unknown.reason)
    }

    private fun selectData(path: String, classes: List<SeedFacts> = exactClasses): Selection {
        val change = OtherChange("data.json", listOf(path), emptyList())
        val seeds = SeedSet(emptyList(), others = listOf(change), data = listOf(change))
        val inputs = SeedInputs(classes, packaged)
        return TestSelector.select(input, seeds, scan, SeedRules.NONE) { SeedResult.Known(inputs) }
    }

    @Test
    fun `a data file no string of the task names selects nothing`() {
        assertEquals(emptyList(), assertIs<Selection.Known>(selectData("m/src/test/data/expected.json")).tests)
    }

    @Test
    fun `a data file a class names by its path runs in full`() {
        val reader = read("other.DataReader", strings = listOf("src/test/data/expected.json"))
        val unknown = assertIs<Selection.Unknown>(selectData("m/src/test/data/expected.json", classes = exactClasses + reader))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, unknown.reason)
        assertContains(unknown.detail, "data.json")
    }

    @Test
    fun `a data file a class names by another file name selects nothing`() {
        val reader = read("other.DataReader", strings = listOf("src/test/data/other.json"))
        assertIs<Selection.Known>(selectData("m/src/test/data/expected.json", classes = exactClasses + reader))
    }

    @Test
    fun `a deleted docs file runs in full but an edited one selects nothing`() {
        val deleted = assertIs<Selection.Unknown>(selectOther("docs/guide.md", gone = listOf("docs/guide.md")))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, deleted.reason)
        assertEquals(emptyList(), assertIs<Selection.Known>(selectOther("docs/guide.md")).tests)
    }

    @Test
    fun `a file that only shares a name suffix with an entry is no match`() {
        val known = assertIs<Selection.Known>(selectOther("config/xstatic.txt", "config/xother/static.txt.bak"))
        assertEquals(emptyList(), known.tests)
    }

    @Test
    fun `a file outside the roots without an entry selects nothing`() {
        assertEquals(emptyList(), assertIs<Selection.Known>(selectOther("docs/readme.md")).tests)
    }

    private fun selectOtherByEntries(path: String, entryScan: () -> SeedResult): Pair<Selection, Int> {
        var factScans = 0
        val seeds = SeedSet(emptyList(), others = listOf(OtherChange("config.txt", listOf(path), emptyList())))
        val selection = TestSelector.select(
            input,
            seeds,
            scan,
            SeedRules.NONE,
            { entryScan() },
            { factScans++; SeedResult.Known(SeedInputs(exactClasses, packaged)) },
        )
        return selection to factScans
    }

    @Test
    fun `a file that matches no entry does not read the seed facts`() {
        val (selection, factScans) = selectOtherByEntries("docs/readme.md") { SeedResult.Known(SeedInputs(emptyList(), packaged)) }
        assertEquals(emptyList(), assertIs<Selection.Known>(selection).tests)
        assertEquals(0, factScans)
    }

    @Test
    fun `a file that matches an entry reads the seed facts once`() {
        val (selection, factScans) = selectOtherByEntries("config/$res/static.txt") { SeedResult.Known(SeedInputs(emptyList(), packaged)) }
        assertNotNull(assertIs<Selection.Known>(selection).tests.singleOrNull { it.className == name("res.StaticLoaderCheck") })
        assertEquals(1, factScans)
    }

    private val external = Path.of("ext.jar").toAbsolutePath().normalize()

    private fun selectOtherWithExternal(path: String): Pair<Selection, Int> {
        var factScans = 0
        val withJar = input.copy(otherRoots = listOf(otherRoot, external), externalRoots = setOf(external))
        val seeds = SeedSet(emptyList(), others = listOf(OtherChange("README.md", listOf(path), emptyList())))
        val selection = TestSelector.select(
            withJar,
            seeds,
            scan,
            SeedRules.NONE,
            { roots ->
                val readme = if (external in roots) listOf(ResourceFacts("README.md", emptyList(), false)) else emptyList()
                SeedResult.Known(SeedInputs(emptyList(), packaged + readme))
            },
            { factScans++; SeedResult.Known(SeedInputs(exactClasses, packaged + ResourceFacts("README.md", emptyList(), false))) },
        )
        return selection to factScans
    }

    @Test
    fun `a README entry of an external jar is no match for a changed README`() {
        val (selection, factScans) = selectOtherWithExternal("README.md")
        assertEquals(emptyList(), assertIs<Selection.Known>(selection).tests)
        assertEquals(0, factScans)
    }

    @Test
    fun `a copied resource matching an own root entry still seeds beside an external jar`() {
        val (selection, factScans) = selectOtherWithExternal("config/$res/static.txt")
        assertNotNull(assertIs<Selection.Known>(selection).tests.singleOrNull { it.className == name("res.StaticLoaderCheck") })
        assertEquals(1, factScans)
    }

    @Test
    fun `an entry scan that cannot read a root makes the task unknown`() {
        val (selection, factScans) = selectOtherByEntries("docs/readme.md") {
            SeedResult.Unknown(listOf(ClassProblem("other-root", "broken")))
        }
        assertEquals(SelectionUnknownReason.GRAPH_UNKNOWN, assertIs<Selection.Unknown>(selection).reason)
        assertEquals(0, factScans)
    }

    @Test
    fun `an entry that only a source folder holds is no match`() {
        val sourceOnly = onRoot.map { it.copy(onClassRoot = false) }
        assertEquals(emptyList(), assertIs<Selection.Known>(selectOther("config/$res/static.txt", resources = sourceOnly)).tests)
    }

    @Test
    fun `a file that matches a root level entry runs in full`() {
        val unknown = assertIs<Selection.Unknown>(selectOther("docs/static.txt", resources = onRoot))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, unknown.reason)
        assertContains(unknown.detail, "package")
    }

    @Test
    fun `every entry the path ends with must pass, a shorter one included`() {
        val unknown = assertIs<Selection.Unknown>(selectOther("config/$res/static.txt", resources = onRoot))
        assertContains(unknown.detail, "package")
    }

    @Test
    fun `a file that matches an entry nobody reads runs in full`() {
        val unknown = assertIs<Selection.Unknown>(selectOther("config/$res/orphan.txt"))
        assertContains(unknown.detail, "no known reader")
    }
}
