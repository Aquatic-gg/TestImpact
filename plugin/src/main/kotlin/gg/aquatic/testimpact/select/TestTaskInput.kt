package gg.aquatic.testimpact.select

import java.nio.file.Path

/**
 * What selection needs to know about one test task, resolved at execution time.
 *
 * @property testRoots class directories of the task's own tests; only classes found here can be selected.
 * @property otherRoots every other scanned classpath entry (main outputs, fixtures, project jars, file dependencies).
 * @property engines class names of the JUnit Platform engines found on the classpath.
 * @property globalClasses classes of the task's own roots registered for a global JUnit Platform or Jupiter
 * extension point.
 * @property externalRoots roots that are jars of resolved external modules; they are scanned like the others but no
 * changed file of the build can become one of their entries.
 * @property fixtureRoots project roots that hold shared test support (a `testFixtures` output, a testkit module); the
 * result cache holds their classes to the rules of the tests, a class pattern aside: it lifts a fixture class, never a test class.
 */
internal data class TestTaskInput(
    val taskPath: String,
    val testRoots: List<Path>,
    val otherRoots: List<Path>,
    val framework: TestFrameworkKind,
    val engines: List<String> = emptyList(),
    val globalClasses: Set<String> = emptySet(),
    val externalRoots: Set<Path> = emptySet(),
    val fixtureRoots: Set<Path> = emptySet(),
)
