package gg.aquatic.testimpact.select.gradle.internal

import java.nio.file.Files
import java.nio.file.Path

/**
 * Splits a test runtime classpath into the task's own test classes and everything else worth scanning. Only jars below
 * an excluded root (Gradle user home, Maven local repository) are dropped: those are resolved external libraries.
 * Directories and every other jar, including project jars and file dependencies, stay in the graph.
 */
internal object ClasspathPartition {

    fun split(
        testClassesDirs: Collection<Path>,
        classpath: Collection<Path>,
        excludedRoots: Collection<Path>,
    ): ClasspathSplit {
        val testRoots = testClassesDirs.map(::normalise).filter { Files.isDirectory(it) }.distinct()
        val tests = testRoots.toSet()
        val excluded = excludedRoots.map(::normalise)
        val others = classpath.map(::normalise)
            .filter { it !in tests }
            .filter { Files.isDirectory(it) || excluded.none(it::startsWith) }
            .distinct()
        return ClasspathSplit(testRoots, others)
    }

    /**
     * The project roots among [roots] that hold shared test support: the output of a `testFixtures` source set (a path
     * segment `testFixtures`, or a jar named `*-test-fixtures.jar`) or of a module named `testkit` / `test-kit` (or
     * ending with `-testkit` / `-test-kit`). The module is the directory above `build`. An external root never is one.
     */
    fun fixtureRoots(roots: Collection<Path>, externalRoots: Collection<Path>): Set<Path> {
        val external = externalRoots.map(::normalise).toSet()
        return roots.map(::normalise).filter { it !in external && isFixture(it) }.toCollection(LinkedHashSet())
    }

    private fun isFixture(path: Path): Boolean {
        val segments = path.map { it.toString() }
        if (segments.any { it.equals(FIXTURES_DIR, ignoreCase = true) }) return true
        if (path.fileName?.toString()?.endsWith(FIXTURES_JAR_SUFFIX, ignoreCase = true) == true) return true
        val build = segments.lastIndexOf(BUILD_DIR)
        if (build < 1) return false
        val module = segments[build - 1].lowercase()
        return module == "testkit" || module == "test-kit" || module.endsWith("-testkit") || module.endsWith("-test-kit")
    }

    private const val FIXTURES_DIR = "testFixtures"
    private const val FIXTURES_JAR_SUFFIX = "-test-fixtures.jar"
    private const val BUILD_DIR = "build"

    private fun normalise(path: Path): Path = path.toAbsolutePath().normalize()
}
