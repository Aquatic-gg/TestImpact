package gg.aquatic.testimpact.graph

import gg.aquatic.testimpact.graph.internal.classfile.ClassBytes
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.io.TempDir

class ClassGraphScannerTest {
    @TempDir
    lateinit var temp: Path

    private fun classFile(name: String, superName: String = "java/lang/Object", vararg refs: String): ByteArray {
        val bytes = ClassBytes()
        val self = bytes.classRef(name)
        val parent = bytes.classRef(superName)
        refs.forEach { bytes.classRef(it) }
        return bytes.classFile(self, parent)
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

    private fun known(result: ClassGraphResult): DependencyGraph {
        val known = assertIs<ClassGraphResult.Known>(result)
        assertEquals(emptyList(), known.unreadable)
        return known.graph
    }

    private fun withUnreadable(result: ClassGraphResult): ClassGraphResult.Known = assertIs<ClassGraphResult.Known>(result)

    private fun unknown(result: ClassGraphResult): List<ClassProblem> = assertIs<ClassGraphResult.Unknown>(result).problems

    private val sample = mapOf(
        "p/A.class" to classFile("p/A", "p/B", "p/C"),
        "p/B.class" to classFile("p/B"),
        "p/sub/C.class" to classFile("p/C"),
    )

    @Test
    fun directoryAndJarGiveTheSameGraph() {
        val dir = writeDirectory(temp.resolve("classes"), sample)
        val jar = writeJar(temp.resolve("lib.jar"), sample)

        val fromDirectory = known(ClassGraphScanner.scan(listOf(dir)))
        val fromJar = known(ClassGraphScanner.scan(listOf(jar)))

        assertEquals(listOf("p.A", "p.B", "p.C"), fromDirectory.classes)
        assertEquals(fromDirectory.classes, fromJar.classes)
        for (name in fromDirectory.classes) {
            assertEquals(fromDirectory.facts(name), fromJar.facts(name))
            assertEquals(fromDirectory.dependencies(name), fromJar.dependencies(name))
        }
        assertEquals(listOf("p.B" to EdgeKind.SUPERTYPE, "p.C" to EdgeKind.REFERENCE), fromJar.dependencies("p.A").map { it.to to it.kind })
    }

    @Test
    fun multiReleaseEntriesAndModuleInfoAreIgnored() {
        val jar = writeJar(
            temp.resolve("mr.jar"),
            sample + mapOf(
                "META-INF/versions/9/p/A.class" to byteArrayOf(1, 2, 3),
                "module-info.class" to byteArrayOf(9),
                "readme.txt" to byteArrayOf(0),
            ),
        )

        assertEquals(listOf("p.A", "p.B", "p.C"), known(ClassGraphScanner.scan(listOf(jar))).classes)
    }

    @Test
    fun directoryIgnoresTheSameEntries() {
        val dir = writeDirectory(
            temp.resolve("mr"),
            sample + mapOf("META-INF/versions/9/p/A.class" to byteArrayOf(1), "module-info.class" to byteArrayOf(9)),
        )

        assertEquals(listOf("p.A", "p.B", "p.C"), known(ClassGraphScanner.scan(listOf(dir))).classes)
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
    fun symlinkedRootIsWalkedThroughItsTarget() {
        val dir = writeDirectory(temp.resolve("real"), sample)
        val root = temp.resolve("linked")
        link(root, dir)

        assertEquals(listOf("p.A", "p.B", "p.C"), known(ClassGraphScanner.scan(listOf(root))).classes)
    }

    @Test
    fun symlinkedClassFileMakesTheResultUnknown() {
        val outside = writeDirectory(temp.resolve("outside"), mapOf("Out.class" to classFile("Out")))
        val dir = writeDirectory(temp.resolve("withLink"), sample)
        link(dir.resolve("p/Linked.class"), outside.resolve("Out.class"))

        val problems = unknown(ClassGraphScanner.scan(listOf(dir)))

        assertEquals(1, problems.size)
        assertTrue(problems[0].location.replace('\\', '/').endsWith("p/Linked.class"), problems[0].location)
    }

    @Test
    fun symlinkedDirectoryMakesTheResultUnknown() {
        val outside = writeDirectory(temp.resolve("outsideDir"), mapOf("q/Out.class" to classFile("q/Out")))
        val dir = writeDirectory(temp.resolve("withDirLink"), sample)
        link(dir.resolve("q"), outside.resolve("q"))

        val problems = unknown(ClassGraphScanner.scan(listOf(dir)))

        assertEquals(1, problems.size)
        assertTrue(problems[0].location.replace('\\', '/').endsWith("/q"), problems[0].location)
    }

    @Test
    fun junctionToAnotherDirectoryMakesTheResultUnknownWithoutWalkingIt() {
        Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"), "junctions exist on Windows only")
        val outside = writeDirectory(temp.resolve("outsideJunction"), mapOf("q/Out.class" to classFile("q/Out")))
        val dir = writeDirectory(temp.resolve("withJunction"), sample)
        val junction = dir.resolve("q")
        val created = try {
            ProcessBuilder("cmd", "/c", "mklink", "/J", junction.toString(), outside.resolve("q").toString())
                .redirectErrorStream(true).start().let { it.inputStream.readAllBytes(); it.waitFor() == 0 }
        } catch (e: IOException) {
            false
        }
        Assumptions.assumeTrue(created, "the junction could not be created")

        val problems = unknown(ClassGraphScanner.scan(listOf(dir)))

        assertEquals(1, problems.size)
        assertTrue(problems[0].location.replace('\\', '/').endsWith("/q"), problems[0].location)
    }

    @Test
    fun missingRootContributesNothing() {
        val graph = known(ClassGraphScanner.scan(listOf(temp.resolve("absent"))))

        assertEquals(emptyList(), graph.classes)
    }

    @Test
    fun truncatedClassIsUnreadableAndNamedFromItsPath() {
        val dir = writeDirectory(temp.resolve("broken"), sample + ("p/Bad.class" to classFile("p/Bad").copyOf(20)))

        val result = withUnreadable(ClassGraphScanner.scan(listOf(dir)))

        val bad = result.unreadable.single()
        assertEquals("p.Bad", bad.name)
        assertTrue(bad.location.replace('\\', '/').endsWith("p/Bad.class"), bad.location)
        assertEquals(listOf("p.A", "p.B", "p.C"), result.graph.classes)
    }

    @Test
    fun brokenJarEntryIsNamedWithJarAndEntry() {
        val jar = writeJar(temp.resolve("bad.jar"), sample + ("p/Bad.class" to byteArrayOf(0, 1, 2)))

        val result = withUnreadable(ClassGraphScanner.scan(listOf(jar)))

        assertEquals(listOf("$jar!/p/Bad.class"), result.unreadable.map { it.location })
        assertEquals(listOf("p.Bad"), result.unreadable.map { it.name })
        assertEquals(listOf("p.A", "p.B", "p.C"), result.graph.classes)
    }

    @Test
    fun nestedBadClassNameComesFromThePathWithDollars() {
        val dir = writeDirectory(temp.resolve("nested"), sample + ("p/Outer\$Inner.class" to byteArrayOf(9)))

        assertEquals(listOf("p.Outer\$Inner"), withUnreadable(ClassGraphScanner.scan(listOf(dir))).unreadable.map { it.name })
    }

    @Test
    fun aBadModuleInfoIsNeverReadAndNeverNamedAsAClass() {
        val dir = writeDirectory(temp.resolve("module"), sample + ("module-info.class" to byteArrayOf(1)))
        val jar = writeJar(temp.resolve("module.jar"), sample + ("META-INF/versions/9/module-info.class" to byteArrayOf(1)))

        assertEquals(3, known(ClassGraphScanner.scan(listOf(dir))).classes.size)
        assertEquals(3, known(ClassGraphScanner.scan(listOf(jar))).classes.size)
    }

    @Test
    fun corruptJarMakesTheResultUnknown() {
        val jar = temp.resolve("corrupt.jar")
        jar.writeBytes(ByteArray(64) { it.toByte() })

        val problems = unknown(ClassGraphScanner.scan(listOf(jar)))

        assertEquals(listOf(jar.toString()), problems.map { it.location })
    }

    @Test
    fun classAboveTheCapIsUnreadable() {
        val dir = writeDirectory(temp.resolve("big"), sample)

        val result = withUnreadable(ClassGraphScanner.scan(listOf(dir), maxClassBytes = 10))

        assertEquals(listOf("p.A", "p.B", "p.sub.C"), result.unreadable.map { it.name })
        assertTrue(result.unreadable.all { "larger than 10 bytes" in it.message })
        assertEquals(emptyList(), result.graph.classes)
    }

    @Test
    fun capIsMeasuredOnTheBytesReadNotTheDeclaredSize() {
        val bytes = classFile("p/A")
        val jar = writeJar(temp.resolve("cap.jar"), mapOf("p/A.class" to bytes))

        known(ClassGraphScanner.scan(listOf(jar), maxClassBytes = bytes.size))
        assertEquals(listOf("p.A"), withUnreadable(ClassGraphScanner.scan(listOf(jar), maxClassBytes = bytes.size - 1)).unreadable.map { it.name })
    }

    private val sampleBytes = sample.values.sumOf { it.size }.toLong()

    @Test
    fun directoryOverTheTotalBudgetIsOneProblemNamingTheRoot() {
        val dir = writeDirectory(temp.resolve("budget"), sample)

        val problems = unknown(ClassGraphScanner.scan(listOf(dir), maxRootBytes = sampleBytes - 1))

        assertEquals(1, problems.size)
        assertEquals(dir.toString(), problems.single().location)
        assertTrue("total read budget" in problems.single().message)
    }

    @Test
    fun jarOverTheTotalBudgetIsOneProblemNamingTheRoot() {
        val jar = writeJar(temp.resolve("budget.jar"), sample)

        val problems = unknown(ClassGraphScanner.scan(listOf(jar), maxRootBytes = sampleBytes - 1))

        assertEquals(1, problems.size)
        assertEquals(jar.toString(), problems.single().location)
    }

    @Test
    fun rootsExactlyAtTheBudgetAreKnown() {
        val dir = writeDirectory(temp.resolve("exact"), sample)
        val jar = writeJar(temp.resolve("exact.jar"), sample)

        assertEquals(3, known(ClassGraphScanner.scan(listOf(dir), maxRootBytes = sampleBytes)).classes.size)
        assertEquals(3, known(ClassGraphScanner.scan(listOf(jar), maxRootBytes = sampleBytes)).classes.size)
    }

    @Test
    fun theBudgetIsPerRootNotAcrossRoots() {
        val first = writeDirectory(temp.resolve("first"), mapOf("p/A.class" to classFile("p/A")))
        val second = writeJar(temp.resolve("second.jar"), mapOf("q/B.class" to classFile("q/B")))
        val each = classFile("p/A").size.toLong()

        val graph = known(ClassGraphScanner.scan(listOf(first, second), maxRootBytes = each + 1))

        assertEquals(listOf("p.A", "q.B"), graph.classes)
    }

    @Test
    fun oneRootOverTheBudgetMakesTheResultUnknownInAnyOrder() {
        val small = writeDirectory(temp.resolve("small"), mapOf("p/A.class" to classFile("p/A")))
        val big = writeJar(temp.resolve("big.jar"), sample)
        val limit = classFile("p/A").size.toLong()

        for (roots in listOf(listOf(small, big), listOf(big, small))) {
            val problems = unknown(ClassGraphScanner.scan(roots, maxRootBytes = limit))

            assertEquals(listOf(big.toString()), problems.map { it.location })
        }
    }

    private class StatReading(private val serve: Boolean) : ClassReading {
        val stats = ArrayList<EntryStat?>()
        var reads = 0
        var cachedCalls = 0
        private var served: ClassFacts? = null

        override val wantsStat: Boolean get() = true

        override fun read(root: Path, bytes: ByteArray, entry: EntryStat?): ClassFacts {
            reads++
            stats.add(entry)
            return ClassReading.Direct.read(root, bytes, entry).also { served = it }
        }

        override fun cached(root: Path, entry: EntryStat, cap: Int): ClassFacts? {
            cachedCalls++
            return if (serve) served else null
        }
    }

    @Test
    fun directoryEntriesGetAStatPassedToTheRead() {
        val dir = writeDirectory(temp.resolve("stat"), mapOf("p/A.class" to classFile("p/A")))
        val miss = StatReading(serve = false)

        known(ClassGraphScanner.scan(listOf(dir), reading = miss))

        assertEquals(1, miss.reads)
        assertEquals("p/A.class", miss.stats.single()?.name)
        assertEquals(classFile("p/A").size.toLong(), miss.stats.single()?.size)
    }

    @Test
    fun jarEntriesGetAStatWithTheirChecksum() {
        val jar = writeJar(temp.resolve("stat.jar"), mapOf("p/A.class" to classFile("p/A")))
        val reading = StatReading(serve = false)

        known(ClassGraphScanner.scan(listOf(jar), reading = reading))

        val stat = reading.stats.single()
        assertEquals("p/A.class", stat?.name)
        assertEquals(Files.size(jar), stat?.containerSize)
        assertTrue((stat?.crc ?: -1) >= 0)
    }

    @Test
    fun aHitIsChargedItsStatSizeAgainstTheBudget() {
        val bytes = classFile("p/A")
        val dir = writeDirectory(temp.resolve("hit"), mapOf("p/A.class" to bytes))
        val warm = StatReading(serve = true)
        warm.read(dir, bytes, null)
        val fits = ClassGraphScanner.scan(listOf(dir), reading = warm, maxRootBytes = bytes.size.toLong())
        val over = ClassGraphScanner.scan(listOf(dir), reading = warm, maxRootBytes = bytes.size - 1L)

        assertEquals(1, known(fits).classes.size)
        assertTrue("total read budget" in unknown(over).single().message)
        assertEquals(1, warm.reads)
    }

    @Test
    fun aHitIsNotAskedForAnEntryOverTheCap() {
        val bytes = classFile("p/A")
        val dir = writeDirectory(temp.resolve("cap"), mapOf("p/A.class" to bytes))
        val reading = StatReading(serve = true)

        withUnreadable(ClassGraphScanner.scan(listOf(dir), maxClassBytes = bytes.size - 1, reading = reading))

        assertEquals(0, reading.cachedCalls)
    }

    @Test
    fun unreadableClassesAreSorted() {
        val dir = writeDirectory(
            temp.resolve("many"),
            mapOf("z/Z.class" to byteArrayOf(1), "a/A.class" to byteArrayOf(2), "m/M.class" to byteArrayOf(3)),
        )

        val names = withUnreadable(ClassGraphScanner.scan(listOf(dir))).unreadable.map { it.name }

        assertEquals(listOf("a.A", "m.M", "z.Z"), names)
    }

    @Test
    fun problemsAreSorted() {
        val jars = listOf("z.jar", "a.jar", "m.jar").map { temp.resolve(it).also { jar -> jar.writeBytes(ByteArray(64) { b -> b.toByte() }) } }

        val locations = unknown(ClassGraphScanner.scan(jars)).map { it.location }

        assertEquals(locations.sorted(), locations)
        assertEquals(3, locations.size)
    }

    @Test
    fun manyBadClassesStayKnown() {
        val bad = (0 until 500).associate { "p/Bad$it.class" to byteArrayOf(1) }
        val dir = writeDirectory(temp.resolve("lots"), sample + bad)

        val result = withUnreadable(ClassGraphScanner.scan(listOf(dir)))

        assertEquals(500, result.unreadable.size)
        assertEquals(result.unreadable.map { it.name }.sorted(), result.unreadable.map { it.name })
        assertEquals(3, result.graph.classes.size)
    }

    @Test
    fun rootOrderDoesNotMatterAndScansAreRepeatable() {
        val first = writeDirectory(temp.resolve("one"), mapOf("p/A.class" to classFile("p/A", "p/B")))
        val second = writeJar(temp.resolve("two.jar"), mapOf("p/B.class" to classFile("p/B"), "p/A.class" to classFile("p/A", "p/B")))

        val forward = known(ClassGraphScanner.scan(listOf(first, second)))
        val backward = known(ClassGraphScanner.scan(listOf(second, first)))
        val again = known(ClassGraphScanner.scan(listOf(first, second)))

        for (graph in listOf(backward, again)) {
            assertEquals(forward.classes, graph.classes)
            for (name in forward.classes) {
                assertEquals(forward.facts(name), graph.facts(name))
                assertEquals(forward.dependencies(name), graph.dependencies(name))
                assertEquals(forward.dependents(name), graph.dependents(name))
            }
        }
        assertEquals(listOf("p.A", "p.B"), forward.classes)
    }
}
