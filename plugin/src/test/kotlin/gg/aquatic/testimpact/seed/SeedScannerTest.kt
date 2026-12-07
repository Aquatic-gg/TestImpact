package gg.aquatic.testimpact.seed

import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.internal.classfile.ClassBytes
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.io.TempDir

class SeedScannerTest {
    @TempDir
    lateinit var temp: Path

    private fun classFile(name: String, literal: String? = null): ByteArray {
        val bytes = ClassBytes()
        val self = bytes.classRef(name)
        val parent = bytes.classRef("java/lang/Object")
        if (literal != null) bytes.string(literal)
        return bytes.classFile(self, parent)
    }

    private fun moduleInfo(service: String, impl: String): ByteArray {
        val b = ClassBytes()
        val self = b.classRef("module-info")
        val moduleName = b.raw(1, 19, 0, b.utf8("app"))
        val api = b.classRef(service)
        val provider = b.classRef(impl)
        val body = ByteArrayOutputStream()
        val out = DataOutputStream(body)
        out.writeShort(moduleName)
        repeat(6) { out.writeShort(0) }
        out.writeShort(1)
        out.writeShort(api)
        out.writeShort(1)
        out.writeShort(provider)
        val attribute = b.attribute("Module", body.toByteArray())
        return b.classFile(self, access = 0x8000, attributes = listOf(attribute))
    }

    private fun writeDirectory(dir: Path, entries: Map<String, ByteArray>): Path {
        for ((name, content) in entries) {
            val file = dir.resolve(name)
            file.parent.createDirectories()
            file.writeBytes(content)
        }
        return dir
    }

    private fun writeJar(file: Path, entries: Map<String, ByteArray>): Path {
        ZipOutputStream(Files.newOutputStream(file)).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun known(result: SeedResult): SeedInputs {
        val known = assertIs<SeedResult.Known>(result)
        assertEquals(emptyList(), known.unreadable)
        return known.inputs
    }

    private fun withUnreadable(result: SeedResult): SeedResult.Known = assertIs<SeedResult.Known>(result)

    private fun unknown(result: SeedResult): List<ClassProblem> = assertIs<SeedResult.Unknown>(result).problems

    private val sample = mapOf(
        "p/A.class" to classFile("p/A", "p.B"),
        "p/B.class" to classFile("p/B"),
        "META-INF/services/p.Api" to "p.B\n# note\n".toByteArray(),
        "plugin.yml" to "main: p.A\n".toByteArray(),
        "assets/logo.png" to byteArrayOf(1, 2, 3),
    )

    @Test
    fun `services file and descriptor are read and binary assets only by path`() {
        val inputs = known(SeedScanner.scan(listOf(writeDirectory(temp.resolve("out"), sample)), emptyList()))

        assertEquals(listOf("p.A", "p.B"), inputs.classes.map { it.name })
        assertEquals(listOf("p.B"), inputs.classes[0].literals)
        assertEquals(
            listOf(
                ResourceFacts("META-INF/services/p.Api", listOf("p.B"), true),
                ResourceFacts("assets/logo.png", emptyList(), false),
                ResourceFacts("plugin.yml", listOf("p.A"), true),
            ),
            inputs.resources,
        )
    }

    private fun nestedPlugin(): Path = writeJar(
        temp.resolve("plugin.jar"),
        mapOf(
            "p/A.class" to classFile("p/A"),
            "META-INF/waves/implementation.jar" to ByteArray(9 * 1024 * 1024) { 1 },
            "META-INF/other.jar" to ByteArray(9 * 1024 * 1024) { 1 },
        ),
    )

    @Test
    fun `an oversize implementation jar is unknown without the flag`() {
        val problems = unknown(SeedScanner.scan(listOf(nestedPlugin()), emptyList()))

        assertEquals(2, problems.size)
        assertTrue(problems.all { it.message.startsWith("descriptor larger than") })
    }

    @Test
    fun `the implementation jar is a path only with the flag and other jars of META-INF keep the descriptor rule`() {
        val jar = writeJar(
            temp.resolve("plugin.jar"),
            mapOf("p/A.class" to classFile("p/A"), "META-INF/waves/implementation.jar" to ByteArray(9 * 1024 * 1024) { 1 }),
        )
        val inputs = known(SeedScanner.scan(listOf(jar), emptyList(), nestedJars = true))

        assertEquals(listOf(ResourceFacts("META-INF/waves/implementation.jar", emptyList(), false)), inputs.resources)

        val problems = unknown(SeedScanner.scan(listOf(nestedPlugin()), emptyList(), nestedJars = true))
        assertEquals(1, problems.size)
        assertTrue(problems.single().location.contains("other.jar"))
    }

    @Test
    fun `the flag leaves the entry of a resource root alone`() {
        val root = writeDirectory(temp.resolve("res"), mapOf("META-INF/waves/implementation.jar" to ByteArray(9 * 1024 * 1024) { 1 }))

        assertEquals(1, unknown(SeedScanner.scan(emptyList(), listOf(root), nestedJars = true)).size)
    }

    @Test
    fun `a text file that is no descriptor is read for its paths and names, a binary file is not and a text over the cap is opaque`() {
        val text = "<xs:include schemaLocation=\"common.xsd\"/>\n<!-- see com/acme/limits.yml -->\n"
        val dir = writeDirectory(
            temp.resolve("texts"),
            mapOf(
                "schema/main.xsd" to text.toByteArray(),
                "db/init.sql" to "-- run classpath:db/data/seed.sql\u001b\n".toByteArray(),
                "logo.png" to byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 0, 0, 'a'.code.toByte(), '/'.code.toByte()),
            ),
        )

        val resources = known(SeedScanner.scan(emptyList(), listOf(dir))).resources.associateBy { it.path }

        val schema = resources.getValue("schema/main.xsd")
        assertTrue("common.xsd" in schema.paths && "com/acme/limits.yml" in schema.paths, schema.paths.toString())
        assertEquals(emptyList(), schema.tokens)
        assertFalse(schema.descriptor)
        val script = resources.getValue("db/init.sql").paths
        assertTrue("classpath:db/data/seed.sql" in script, script.toString())
        assertEquals(ResourceFacts("logo.png", emptyList(), false, onClassRoot = false), resources.getValue("logo.png"))

        val big = writeDirectory(
            temp.resolve("big"),
            mapOf("long.txt.gz" to "head/first.yml ".toByteArray() + "x".repeat(40).toByteArray() + " tail/late.yml".toByteArray()),
        )
        val long = known(SeedScanner.scan(emptyList(), listOf(big), maxResourceBytes = 40)).resources.single()
        assertEquals(ResourceFacts("long.txt.gz", emptyList(), false, onClassRoot = false, opaque = true), long, "a part may name anything")
    }

    private fun numbersCsv(rows: Int): ByteArray {
        val out = ByteArrayOutputStream()
        for (i in 0 until rows) out.write("$i,$i.25,0.$i,${i * 7}.5e3\n".toByteArray())
        return out.toByteArray()
    }

    @Test
    fun `a root of large numeric text fixtures stays known, keeps a bounded number of strings and reads in bounded time`() {
        val dir = writeDirectory(
            temp.resolve("fixtures"),
            mapOf(
                "data/numbers.csv" to numbersCsv(150_000),
                "data/more.csv" to numbersCsv(160_000),
                "data/huge.csv" to numbersCsv(400_000),
                "db/init.sql" to "-- run classpath:db/data/seed.sql\n".toByteArray(),
            ),
        )
        val (result, took) = measureTimedValue { SeedScanner.scan(emptyList(), listOf(dir), maxRootBytes = 1024) }
        val resources = known(result).resources.associateBy { it.path }

        assertTrue(took < 30.seconds, "scan of ${Files.size(dir.resolve("data/huge.csv"))} bytes and more: $took")
        for (csv in listOf("data/numbers.csv", "data/more.csv", "data/huge.csv")) {
            assertEquals(ResourceFacts(csv, emptyList(), false, onClassRoot = false, opaque = true), resources.getValue(csv))
        }
        val script = resources.getValue("db/init.sql")
        assertTrue(!script.opaque && "classpath:db/data/seed.sql" in script.paths, script.toString())
        assertTrue(resources.values.sumOf { it.paths.size } <= SeedScanner.DEFAULT_MAX_TEXT_STRINGS)
    }

    @Test
    fun `texts have a budget of their own per root whose overflow leaves the result known`() {
        val dir = writeDirectory(
            temp.resolve("texts"),
            (1..3).associate { "t$it.sql" to ("-- see core/a$it.yml " + "x".repeat(80) + "\n").toByteArray() },
        )
        val size = Files.size(dir.resolve("t1.sql"))

        val all = known(SeedScanner.scan(emptyList(), listOf(dir), maxRootBytes = 1)).resources
        assertEquals(listOf(false, false, false), all.map { it.opaque }, "texts are not charged to the root budget")
        assertEquals((1..3).map { listOf("a$it.yml", "core/a$it.yml") }, all.map { it.paths })

        val bytes = known(SeedScanner.scan(emptyList(), listOf(dir), maxTextBytes = size * 2 + size / 2)).resources
        assertEquals(1, bytes.count { it.opaque }, bytes.toString())
        assertTrue(bytes.filter { it.opaque }.all { it.paths.isEmpty() })

        val strings = known(SeedScanner.scan(emptyList(), listOf(dir), maxTextStrings = 4)).resources
        assertEquals(1, strings.count { it.opaque }, strings.toString())
    }

    @Test
    fun `descriptors share the strings budget of the texts by distinct string and keep their tokens on an overflow`() {
        val keys = "menu.title=a\nmenu.exit=b\n".toByteArray()
        val bundles = mapOf("i18n/messages_en.properties" to keys, "i18n/messages_de.properties" to keys)
        val same = known(SeedScanner.scan(emptyList(), listOf(writeDirectory(temp.resolve("bundles"), bundles)), maxTextStrings = 3)).resources
        assertEquals(listOf(false, false), same.map { it.opaque }, "the same keys in every locale cost once")

        val app = "a: com.acme.A\nb: com.acme.B\nfile: conf/x.yml\n".toByteArray()
        val dir = writeDirectory(temp.resolve("more"), bundles + ("conf/app.yml" to app))
        val over = known(SeedScanner.scan(emptyList(), listOf(dir), maxTextStrings = 3)).resources
        assertEquals(listOf("conf/app.yml"), over.filter { it.opaque }.map { it.path }, over.toString())
        assertEquals(
            ResourceFacts("conf/app.yml", listOf("com.acme.A", "com.acme.B", "x.yml"), true, onClassRoot = false, opaque = true),
            over.single { it.opaque },
        )
    }

    @Test
    fun `copies of one vocabulary share their strings and the kept occurrences of a root are capped`() {
        val vocabulary = numbersCsv(10)
        val one = known(SeedScanner.scan(emptyList(), listOf(writeDirectory(temp.resolve("one"), mapOf("a.csv" to vocabulary))))).resources.single()
        val perFile = one.paths.size
        assertTrue(perFile > 0 && !one.opaque, one.toString())

        val dir = writeDirectory(temp.resolve("copies"), (1..6).associate { "data/copy$it.csv" to vocabulary })
        val result = known(SeedScanner.scan(emptyList(), listOf(dir), maxTextReferences = perFile * 3 + perFile / 2)).resources
        val kept = result.filter { !it.opaque }
        assertEquals(3, kept.size, result.toString())
        assertTrue(result.filter { it.opaque }.all { it.paths.isEmpty() && it.tokens.isEmpty() })

        val first = kept.first().paths.associateBy { it }
        for (facts in kept.drop(1)) {
            assertEquals(first.keys, facts.paths.toSet())
            assertTrue(facts.paths.all { it === first.getValue(it) }, "one instance per distinct string")
        }
    }

    private fun usedHeapAfterGc(): Long {
        val runtime = Runtime.getRuntime()
        repeat(3) {
            System.gc()
            Thread.sleep(50)
        }
        return runtime.totalMemory() - runtime.freeMemory()
    }

    @Test
    fun `a descriptor of 500 000 distinct numbers keeps its tokens for the class edges and costs no readings`() {
        val json = StringBuilder("{\"type\":\"com.acme.geo.Feature\",\"coordinates\":[")
        for (i in 0 until 500_000) json.append(i).append(".5,")
        json.append("0]}")
        val dir = writeDirectory(
            temp.resolve("geo"),
            mapOf("geo/shapes.json" to json.toString().toByteArray(), "geo/limits.yml" to "max: 3\n".toByteArray()),
        )
        val inputs = known(SeedScanner.scan(emptyList(), listOf(dir)))
        val shapes = inputs.resources.single { it.path == "geo/shapes.json" }
        assertTrue(shapes.opaque && shapes.paths.isEmpty(), "over the strings budget of the root")
        assertEquals(500_001, shapes.tokens.size)
        assertFalse(inputs.resources.single { it.path == "geo/limits.yml" }.opaque)

        val reader = SeedFacts("com.acme.geo.Reader", listOf("geo/limits.yml"), false, false, emptyList())
        val feature = SeedFacts("com.acme.geo.Feature", emptyList(), false, false, emptyList())
        val graph = SeedGraph.of(listOf(reader, feature), inputs.resources, SeedRules.NONE)
        assertTrue(graph.dependents("com.acme.geo.Feature").any { it.from == "/geo/shapes.json" && it.kind == SeedKind.DESCRIPTOR })
        val before = usedHeapAfterGc()
        assertFalse(graph.isAttributed("/geo/limits.yml"), "an opaque descriptor may name any resource")
        val retained = usedHeapAfterGc() - before
        assertTrue(retained < 32L * 1024 * 1024, "retained by the question: ${retained / 1024} KiB")
        assertEquals(2, graph.classes.size)
    }

    @Test
    fun `UTF-16 texts and descriptors are decoded, a text descriptor with a NUL outside UTF-16 is opaque`() {
        val xml = "<bean class=\"com.acme.core.Limits\"><file>classpath:com/acme/core/limits.yml</file></bean>\n"
        val dir = writeDirectory(
            temp.resolve("utf16"),
            mapOf(
                "beans.xml" to byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + xml.toByteArray(Charsets.UTF_16LE),
                "beans-be.xml" to xml.toByteArray(Charsets.UTF_16BE),
                "notes.txt" to byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "see conf/a.yml\r\n".toByteArray(Charsets.UTF_16BE),
                "db/init.sql" to "-- run classpath:db/data/seed.sql\n".toByteArray(Charsets.UTF_16LE),
                "broken.json" to "{\"f\":\"conf/b.yml\"}".toByteArray() + byteArrayOf(0, 0, 0),
                "export.txt" to "conf/c.yml".toByteArray(Charsets.UTF_32LE),
                "META-INF/resources/logo.png" to byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 0, 0, 'a'.code.toByte(), '/'.code.toByte()),
            ),
        )
        val resources = known(SeedScanner.scan(emptyList(), listOf(dir))).resources.associateBy { it.path }

        for (beans in listOf("beans.xml", "beans-be.xml")) {
            val facts = resources.getValue(beans)
            assertFalse(facts.opaque, beans)
            assertTrue("com.acme.core.Limits" in facts.tokens, "$beans ${facts.tokens}")
            assertTrue("classpath:com/acme/core/limits.yml" in facts.paths, "$beans ${facts.paths}")
        }
        assertTrue("conf/a.yml" in resources.getValue("notes.txt").paths, resources.getValue("notes.txt").toString())
        val script = resources.getValue("db/init.sql")
        assertTrue(!script.opaque && "classpath:db/data/seed.sql" in script.paths, script.toString())
        for (unreadable in listOf("broken.json", "export.txt")) {
            val facts = resources.getValue(unreadable)
            assertTrue(facts.opaque && facts.paths.isEmpty(), facts.toString())
        }
        assertFalse(resources.getValue("META-INF/resources/logo.png").opaque, "a binary file under META-INF stays as it was")
    }

    @Test
    fun `directory and jar give the same inputs`() {
        val fromDirectory = known(SeedScanner.scan(listOf(writeDirectory(temp.resolve("out"), sample)), emptyList()))
        val fromJar = known(SeedScanner.scan(listOf(writeJar(temp.resolve("lib.jar"), sample)), emptyList()))

        assertEquals(fromDirectory, fromJar)
    }

    @Test
    fun `resource roots add resources and ignore class files`() {
        val classes = writeDirectory(temp.resolve("classes"), mapOf("p/A.class" to classFile("p/A")))
        val resources = writeDirectory(
            temp.resolve("res"),
            mapOf("app.properties" to "k=p.A".toByteArray(), "stray/X.class" to classFile("stray/X")),
        )

        val inputs = known(SeedScanner.scan(listOf(classes), listOf(resources)))

        assertEquals(listOf("p.A"), inputs.classes.map { it.name })
        assertEquals(listOf(ResourceFacts("app.properties", listOf("p.A"), true, onClassRoot = false)), inputs.resources)
    }

    @Test
    fun `a resource found in a class root and a resource root counts as on the class root`() {
        val classes = writeDirectory(temp.resolve("classes"), mapOf("p/A.class" to classFile("p/A"), "a.properties" to ByteArray(0)))
        val resources = writeDirectory(temp.resolve("res"), mapOf("a.properties" to ByteArray(0), "b.properties" to ByteArray(0)))

        val inputs = known(SeedScanner.scan(listOf(classes), listOf(resources)))

        assertEquals(
            listOf("a.properties" to true, "b.properties" to false),
            inputs.resources.map { it.path to it.onClassRoot },
        )
    }

    private val classOnly = mapOf("p/A.class" to classFile("p/A"), "p/B.class" to classFile("p/B"))
    private val classBytes = classOnly.values.sumOf { it.size }.toLong()
    private val descriptors = mapOf("a.properties" to "k=p.A".toByteArray(), "b.properties" to "k=p.B".toByteArray())
    private val descriptorBytes = descriptors.values.sumOf { it.size }.toLong()

    @Test
    fun `class root over the total budget is one problem naming the root`() {
        val dir = writeDirectory(temp.resolve("classes"), classOnly)
        val jar = writeJar(temp.resolve("classes.jar"), classOnly)

        for (root in listOf(dir, jar)) {
            val problems = unknown(SeedScanner.scan(listOf(root), emptyList(), maxRootBytes = classBytes - 1))

            assertEquals(listOf(root.toString()), problems.map { it.location })
            assertTrue("total read budget" in problems.single().message)
        }
    }

    @Test
    fun `descriptor only resource root over the total budget is unknown`() {
        val dir = writeDirectory(temp.resolve("res"), descriptors)

        val problems = unknown(SeedScanner.scan(emptyList(), listOf(dir), maxRootBytes = descriptorBytes - 1))

        assertEquals(listOf(dir.toString()), problems.map { it.location })
    }

    @Test
    fun `roots exactly at the budget are known`() {
        val classes = writeDirectory(temp.resolve("classes"), classOnly)
        val resources = writeDirectory(temp.resolve("res"), descriptors)

        val inputs = known(SeedScanner.scan(listOf(classes), listOf(resources), maxRootBytes = maxOf(classBytes, descriptorBytes)))

        assertEquals(2, inputs.classes.size)
        assertEquals(2, inputs.resources.size)
    }

    @Test
    fun `the budget is per root and a root over it is unknown in any order`() {
        val first = writeDirectory(temp.resolve("first"), mapOf("p/A.class" to classFile("p/A")))
        val second = writeJar(temp.resolve("second.jar"), mapOf("q/B.class" to classFile("q/B")))
        val big = writeDirectory(temp.resolve("big"), classOnly)
        val each = classFile("p/A").size.toLong()

        assertEquals(2, known(SeedScanner.scan(listOf(first, second), emptyList(), maxRootBytes = each + 1)).classes.size)
        for (roots in listOf(listOf(first, big), listOf(big, first))) {
            val problems = unknown(SeedScanner.scan(roots, emptyList(), maxRootBytes = each + 1))

            assertEquals(listOf(big.toString()), problems.map { it.location })
        }
    }

    @Test
    fun `missing root contributes nothing`() {
        val inputs = known(SeedScanner.scan(listOf(temp.resolve("nope")), listOf(temp.resolve("none.jar"))))

        assertEquals(SeedInputs(emptyList(), emptyList()), inputs)
    }

    @Test
    fun `versioned module-info is read and other versioned entries are skipped`() {
        val jar = writeJar(
            temp.resolve("mr.jar"),
            mapOf(
                "p/A.class" to classFile("p/A"),
                "META-INF/versions/9/module-info.class" to moduleInfo("p/Api", "p/Impl"),
                "META-INF/versions/9/p/A.class" to byteArrayOf(1, 2, 3),
                "META-INF/versions/9/data.txt" to "p.A".toByteArray(),
            ),
        )

        val inputs = known(SeedScanner.scan(listOf(jar), emptyList()))

        assertEquals(listOf("module-info", "p.A"), inputs.classes.map { it.name })
        assertEquals(listOf(ServiceProvision("p.Api", listOf("p.Impl"))), inputs.classes[0].provides)
        assertEquals(emptyList(), inputs.resources)
    }

    private fun link(link: Path, target: Path) {
        val created = try {
            Files.createSymbolicLink(link, target)
            true
        } catch (e: UnsupportedOperationException) {
            false
        } catch (e: IOException) {
            false
        }
        Assumptions.assumeTrue(created, "the platform cannot create symbolic links here")
    }

    @Test
    fun `inner links to a class, a descriptor or a directory make the result unknown`() {
        val outside = writeDirectory(
            temp.resolve("outside"),
            mapOf("Out.class" to classFile("Out"), "d.yml" to "a.b".toByteArray(), "sub/f.txt" to "x".toByteArray()),
        )
        for ((name, target) in mapOf("L.class" to "Out.class", "l.yml" to "d.yml", "dirLink" to "sub")) {
            val dir = writeDirectory(temp.resolve("with-$name"), mapOf("p/A.class" to classFile("p/A")))
            link(dir.resolve(name), outside.resolve(target))

            val problems = unknown(SeedScanner.scan(listOf(dir), emptyList()))

            assertEquals(1, problems.size, name)
            assertTrue(problems[0].location.endsWith(name), problems[0].location)
        }
    }

    @Test
    fun `a link to a binary asset is not read and not a problem`() {
        val outside = writeDirectory(temp.resolve("outside"), mapOf("logo.png" to byteArrayOf(1)))
        val dir = writeDirectory(temp.resolve("withAsset"), mapOf("p/A.class" to classFile("p/A")))
        link(dir.resolve("logo.png"), outside.resolve("logo.png"))

        assertEquals(listOf("p.A"), known(SeedScanner.scan(listOf(dir), emptyList())).classes.map { it.name })
    }

    private fun junction(link: Path, target: Path) {
        Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"), "junctions exist on Windows only")
        val created = try {
            ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                .redirectErrorStream(true).start().let { it.inputStream.readAllBytes(); it.waitFor() == 0 }
        } catch (e: IOException) {
            false
        }
        Assumptions.assumeTrue(created, "the junction could not be created")
    }

    @Test
    fun `an inner junction to a directory makes the result unknown without walking it`() {
        val outside = writeDirectory(temp.resolve("outsideJunction"), mapOf("q/Out.class" to classFile("q/Out")))
        val dir = writeDirectory(temp.resolve("withJunction"), mapOf("p/A.class" to classFile("p/A")))
        junction(dir.resolve("q"), outside.resolve("q"))

        val problems = unknown(SeedScanner.scan(listOf(dir), emptyList()))

        assertEquals(1, problems.size)
        assertTrue(problems[0].location.replace('\\', '/').endsWith("/q"), problems[0].location)
    }

    @Test
    fun `a junction as the root is resolved`() {
        val real = writeDirectory(temp.resolve("realRoot"), mapOf("p/A.class" to classFile("p/A")))
        val root = temp.resolve("rootJunction")
        junction(root, real)

        assertEquals(listOf("p.A"), known(SeedScanner.scan(listOf(root), emptyList())).classes.map { it.name })
    }

    @Test
    fun `the same resource in several roots is merged whatever the root order`() {
        val one = writeJar(temp.resolve("one.jar"), mapOf("META-INF/MANIFEST.MF" to "a.One".toByteArray(), "x.bin" to byteArrayOf(1)))
        val two = writeDirectory(temp.resolve("two"), mapOf("META-INF/MANIFEST.MF" to "b.Two a.One".toByteArray(), "x.bin" to byteArrayOf(2)))

        val forward = SeedScanner.scan(listOf(one, two), emptyList())

        assertEquals(forward, SeedScanner.scan(listOf(two, one), emptyList()))
        assertEquals(
            listOf(
                ResourceFacts("META-INF/MANIFEST.MF", listOf("a.One", "b.Two"), true),
                ResourceFacts("x.bin", emptyList(), false),
            ),
            known(forward).resources,
        )
    }

    @Test
    fun `merging the scans of single roots equals scanning them together`() {
        val one = writeJar(temp.resolve("one.jar"), mapOf("META-INF/MANIFEST.MF" to "a.One".toByteArray(), "x.bin" to byteArrayOf(1)))
        val two = writeDirectory(temp.resolve("two"), mapOf("META-INF/MANIFEST.MF" to "b.Two a.One".toByteArray(), "y.bin" to byteArrayOf(2)))
        val bad = temp.resolve("bad.jar").also { it.writeText("not a zip archive") }

        val together = SeedScanner.scan(listOf(one), listOf(two))
        val merged = SeedScanner.merge(
            listOf(SeedScanner.scan(listOf(one), emptyList()), SeedScanner.scan(emptyList(), listOf(two))),
        )
        assertEquals(together, merged)

        val failing = SeedScanner.scan(listOf(one, bad), emptyList())
        assertEquals(failing, SeedScanner.merge(listOf(SeedScanner.scan(listOf(one), emptyList()), SeedScanner.scan(listOf(bad), emptyList()))))
    }

    @Test
    fun `a corrupt jar makes the result unknown`() {
        val corrupt = temp.resolve("bad.jar")
        corrupt.writeText("not a zip archive")
        assertEquals(1, unknown(SeedScanner.scan(listOf(corrupt), emptyList())).size)
    }

    @Test
    fun `a malformed class is unreadable and named from its entry`() {
        val bad = writeJar(temp.resolve("bad-class.jar"), mapOf("p/A.class" to classFile("p/A").copyOf(20), "p/B.class" to classFile("p/B")))

        val result = withUnreadable(SeedScanner.scan(listOf(bad), emptyList()))

        val unreadable = result.unreadable.single()
        assertEquals("p.A", unreadable.name)
        assertTrue(unreadable.location.endsWith("bad-class.jar!/p/A.class"), unreadable.location)
        assertTrue(unreadable.message.startsWith("malformed class"), unreadable.message)
        assertEquals(listOf("p.B"), result.inputs.classes.map { it.name })
    }

    @Test
    fun `a bad module-info stays unknown because it has no class name`() {
        val dir = writeDirectory(temp.resolve("module"), mapOf("module-info.class" to byteArrayOf(1, 2, 3), "p/A.class" to classFile("p/A")))

        assertEquals(1, unknown(SeedScanner.scan(listOf(dir), emptyList())).size)
    }

    @Test
    fun `merge unions the unreadable classes sorted`() {
        val one = writeDirectory(temp.resolve("m1"), mapOf("z/Z.class" to byteArrayOf(1), "p/A.class" to classFile("p/A")))
        val two = writeJar(temp.resolve("m2.jar"), mapOf("a/A.class" to byteArrayOf(1)))

        val merged = SeedScanner.merge(listOf(SeedScanner.scan(listOf(one), emptyList()), SeedScanner.scan(listOf(two), emptyList())))

        assertEquals(listOf("a.A", "z.Z"), withUnreadable(merged).unreadable.map { it.name })
        assertEquals(SeedScanner.scan(listOf(one, two), emptyList()), merged)
    }

    @Test
    fun `descriptor above the cap is a problem and a binary asset above it is ignored`() {
        val dir = writeDirectory(
            temp.resolve("caps"),
            mapOf("big.yml" to ByteArray(11), "big.bin" to ByteArray(11), "p/A.class" to classFile("p/A")),
        )

        val problems = unknown(SeedScanner.scan(listOf(dir), emptyList(), maxResourceBytes = 10))

        assertEquals(1, problems.size)
        assertTrue(problems[0].location.endsWith("big.yml"), problems[0].location)

        val ok = writeDirectory(temp.resolve("ok"), mapOf("big.bin" to ByteArray(11), "ten.yml" to ByteArray(10)))
        assertEquals(2, known(SeedScanner.scan(emptyList(), listOf(ok), maxResourceBytes = 10)).resources.size)
    }

    @Test
    fun `class above the cap is unreadable`() {
        val dir = writeDirectory(temp.resolve("big"), mapOf("p/A.class" to classFile("p/A")))

        val result = withUnreadable(SeedScanner.scan(listOf(dir), emptyList(), maxClassBytes = 10))

        assertEquals(listOf("p.A"), result.unreadable.map { it.name })
        assertTrue("larger than 10 bytes" in result.unreadable.single().message)
    }

    @Test
    fun `problems are sorted`() {
        val first = temp.resolve("b.jar").also { it.writeText("not a zip archive") }
        val second = temp.resolve("a.jar").also { it.writeText("not a zip archive") }

        val problems = unknown(SeedScanner.scan(listOf(first, second), emptyList()))

        assertEquals(problems.sortedBy { it.location }, problems)
        assertEquals(2, problems.size)
    }

    @Test
    fun `unreadable classes are sorted`() {
        val first = writeJar(temp.resolve("b.jar"), mapOf("z/Z.class" to byteArrayOf(1)))
        val second = writeJar(temp.resolve("a.jar"), mapOf("y/Y.class" to byteArrayOf(1)))

        val result = withUnreadable(SeedScanner.scan(listOf(first, second), emptyList()))

        assertEquals(listOf("y.Y", "z.Z"), result.unreadable.map { it.name })
    }

    @Test
    fun `root order does not change the inputs and scans are repeatable`() {
        val one = writeDirectory(temp.resolve("one"), mapOf("p/A.class" to classFile("p/A"), "a.yml" to "p.A".toByteArray()))
        val two = writeJar(temp.resolve("two.jar"), mapOf("q/B.class" to classFile("q/B"), "b.txt" to "q.B".toByteArray()))
        val three = writeDirectory(temp.resolve("three"), mapOf("c.json" to "p.A".toByteArray()))

        val forward = SeedScanner.scan(listOf(one, two), listOf(three))

        assertEquals(forward, SeedScanner.scan(listOf(two, one), listOf(three)))
        assertEquals(forward, SeedScanner.scan(listOf(one, two), listOf(three)))
        assertEquals(listOf("a.yml", "b.txt", "c.json"), known(forward).resources.map { it.path })
    }

    @Test
    fun `entries only lists the resource paths of the class roots and reads no file`() {
        val one = writeDirectory(temp.resolve("one"), mapOf("p/A.class" to classFile("p/A"), "a.yml" to "p.A".toByteArray()))
        val two = writeJar(temp.resolve("two.jar"), mapOf("q/B.class" to ByteArray(3), "b.txt" to "q.B".toByteArray()))

        val inputs = known(SeedScanner.scan(listOf(one, two), listOf(temp.resolve("none")), entriesOnly = true))

        assertEquals(emptyList(), inputs.classes)
        assertEquals(listOf("a.yml", "b.txt"), inputs.resources.map { it.path })
        assertTrue(inputs.resources.all { it.onClassRoot && !it.descriptor && it.tokens.isEmpty() })
    }
}
