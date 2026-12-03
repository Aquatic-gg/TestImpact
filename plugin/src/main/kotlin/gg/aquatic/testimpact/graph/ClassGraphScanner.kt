package gg.aquatic.testimpact.graph

import gg.aquatic.testimpact.graph.internal.ClassEntryName
import gg.aquatic.testimpact.graph.internal.classfile.MalformedClassException
import java.io.IOException
import java.io.InputStream
import java.io.UncheckedIOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Reads class directories and jars into a [DependencyGraph]. Class files and archives are untrusted: a class that
 * cannot be read but has a name derived from its entry path becomes an [UnreadableClass] and the result stays
 * [ClassGraphResult.Known]; every other failure (archive, walk, link, budget) becomes a
 * [ClassProblem] and the result is [ClassGraphResult.Unknown], never a partial graph. A root that is a link is
 * resolved, a link inside a walked directory is not followed and becomes a problem when it names a class or a
 * directory; this covers symbolic links and other reparse points such as Windows junctions, whose target is never
 * walked. Entries are processed in sorted order, multi-release
 * entries and `module-info.class` are ignored, and the result does not depend on the order of the roots.
 */
internal object ClassGraphScanner {
    const val DEFAULT_MAX_CLASS_BYTES: Int = 64 * 1024 * 1024

    private const val CLASS_SUFFIX = ".class"
    private const val MODULE_INFO = "module-info.class"
    private const val VERSIONS_PREFIX = "META-INF/versions/"

    /**
     * A root that does not exist contributes nothing; a class larger than [maxClassBytes] is unreadable. The size
     * cap is checked before [reading] sees the bytes, and a [MalformedClassException] thrown by [reading] makes
     * that class unreadable. Each root has its own budget of [maxRootBytes] read in total; a root over it is one
     * problem and the result is Unknown.
     */
    fun scan(
        roots: List<Path>,
        maxClassBytes: Int = DEFAULT_MAX_CLASS_BYTES,
        reading: ClassReading = ClassReading.Direct,
        maxRootBytes: Long = ScanBudget.DEFAULT_MAX_ROOT_BYTES,
    ): ClassGraphResult {
        val facts = ArrayList<ClassFacts>()
        val problems = ArrayList<ClassProblem>()
        val unreadable = ArrayList<UnreadableClass>()
        val keys = ContentKeys()
        for (root in roots) {
            val budget = ScanBudget(maxRootBytes)
            when {
                Files.notExists(root) -> Unit
                Files.isDirectory(root) ->
                    scanDirectory(root, maxClassBytes, reading, budget, facts, unreadable, problems, keys)

                else -> scanJar(root, maxClassBytes, reading, budget, facts, unreadable, problems, keys)
            }
            budget.problem(root)?.let(problems::add)
        }
        if (problems.isNotEmpty()) {
            return ClassGraphResult.Unknown(problems.sortedWith(compareBy({ it.location }, { it.message })))
        }
        return ClassGraphResult.Known(
            DependencyGraph.of(facts),
            unreadable.sortedWith(UnreadableClass.ORDER),
            keys.result(),
        )
    }

    private fun scanDirectory(
        root: Path,
        cap: Int,
        reading: ClassReading,
        budget: ScanBudget,
        facts: MutableList<ClassFacts>,
        unreadable: MutableList<UnreadableClass>,
        problems: MutableList<ClassProblem>,
        keys: ContentKeys,
    ) {
        val files = ArrayList<WalkedFile>()
        try {
            val real = root.toRealPath()
            val linkProblem = "link inside a class directory is not followed"
            Files.walkFileTree(real, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (dir == real) return FileVisitResult.CONTINUE
                    val own = Files.readAttributes(dir, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    if (own.isSymbolicLink || own.isOther) {
                        problems.add(ClassProblem(dir.toString(), linkProblem))
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val name = relative(real, file)
                    when {
                        attrs.isSymbolicLink || attrs.isOther ->
                            if (isClassEntry(name) || Files.isDirectory(file)) {
                                problems.add(ClassProblem(file.toString(), linkProblem))
                            }

                        attrs.isRegularFile && isClassEntry(name) -> files.add(WalkedFile(file, name, attrs))
                    }
                    return FileVisitResult.CONTINUE
                }
            })
        } catch (e: IOException) {
            problems.add(ClassProblem(root.toString(), "cannot walk directory: ${describe(e)}"))
            return
        } catch (e: UncheckedIOException) {
            problems.add(ClassProblem(root.toString(), "cannot walk directory: ${describe(e)}"))
            return
        }
        for (walked in files.sortedBy { it.name }) {
            if (budget.exceeded) break
            val path = walked.path
            val stat = if (reading.wantsStat) EntryStat.ofFile(walked.name, path, walked.attrs) else null
            readClass(root, walked.name, path.toString(), cap, reading, budget, facts, unreadable, problems, keys, stat) {
                Files.newInputStream(path)
            }
        }
    }

    private fun scanJar(
        root: Path,
        cap: Int,
        reading: ClassReading,
        budget: ScanBudget,
        facts: MutableList<ClassFacts>,
        unreadable: MutableList<UnreadableClass>,
        problems: MutableList<ClassProblem>,
        keys: ContentKeys,
    ) {
        val jarStat = if (reading.wantsStat) EntryStat.ofJar(root) else null
        try {
            ZipFile(root.toFile()).use { zip ->
                val entries = zip.entries().asSequence()
                    .filter { !it.isDirectory && isClassEntry(it.name) }
                    .sortedBy { it.name }
                    .toList()
                val duplicated = entries.groupingBy { it.name }.eachCount().filter { it.value > 1 }.keys
                for (entry in entries) {
                    if (budget.exceeded) break
                    val stat = if (entry.name in duplicated) null else jarStat?.forJarEntry(entry)
                    val location = "$root!/${entry.name}"
                    readClass(root, entry.name, location, cap, reading, budget, facts, unreadable, problems, keys, stat) {
                        zip.getInputStream(entry)
                    }
                }
            }
        } catch (e: ZipException) {
            problems.add(ClassProblem(root.toString(), "corrupt archive: ${describe(e)}"))
        } catch (e: IOException) {
            problems.add(ClassProblem(root.toString(), "cannot read archive: ${describe(e)}"))
        } catch (e: RuntimeException) {
            problems.add(ClassProblem(root.toString(), "cannot read archive: ${describe(e)}"))
        }
    }

    private fun readClass(
        root: Path,
        entryName: String,
        location: String,
        cap: Int,
        reading: ClassReading,
        budget: ScanBudget,
        facts: MutableList<ClassFacts>,
        unreadable: MutableList<UnreadableClass>,
        problems: MutableList<ClassProblem>,
        keys: ContentKeys,
        stat: EntryStat?,
        open: () -> InputStream,
    ) {
        val className = ClassEntryName.of(entryName)
        fun fail(message: String) {
            if (className != null) unreadable.add(UnreadableClass(className, location, message))
            else problems.add(ClassProblem(location, message))
        }
        try {
            if (stat != null && stat.size <= cap) {
                val hit = reading.cached(root, stat, cap)
                if (hit != null) {
                    budget.charge(stat.size.toInt())
                    if (!budget.exceeded) {
                        facts.add(hit)
                        reading.contentKey()?.let { keys.record(hit.name, it) }
                    }
                    return
                }
            }
            val bytes = open().use { it.readNBytes(cap + 1) }
            budget.charge(bytes.size)
            if (budget.exceeded) return
            if (bytes.size > cap) {
                fail("class file larger than $cap bytes")
                return
            }
            val read = reading.read(root, bytes, stat)
            facts.add(read)
            keys.record(read.name, reading.contentKey() ?: keys.digestOf(bytes))
        } catch (e: MalformedClassException) {
            fail("malformed class: ${describe(e)}")
        } catch (e: IOException) {
            fail("cannot read: ${describe(e)}")
        } catch (e: RuntimeException) {
            fail("unexpected failure: ${describe(e)}")
        }
    }

    private class WalkedFile(val path: Path, val name: String, val attrs: BasicFileAttributes)

    private fun isClassEntry(path: String): Boolean =
        path.endsWith(CLASS_SUFFIX) && path != MODULE_INFO && !path.startsWith(VERSIONS_PREFIX)

    private fun relative(root: Path, file: Path): String = root.relativize(file).joinToString("/") { it.toString() }

    private fun describe(e: Exception): String = e.message ?: e.javaClass.simpleName
}
