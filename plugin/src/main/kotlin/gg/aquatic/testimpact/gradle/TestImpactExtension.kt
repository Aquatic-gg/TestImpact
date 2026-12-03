package gg.aquatic.testimpact.gradle

import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

/**
 * The `testImpact { }` block of a project.
 *
 * Every property is validated when test selection reads them, not when they are set.
 * An invalid entry fails the build with a message naming the property and the entry.
 */
public abstract class TestImpactExtension {

    /**
     * Packages whose classes may be reached through reflection that bytecode cannot show.
     * Each entry is a dotted package name such as `com.example.plugins`. A class that
     * reflects is assumed to reach every class in its own package and in the packages
     * below it, and a changed class in a listed package is assumed to be reachable
     * from every class that reflects. At most 1000 entries of at most 512 characters.
     */
    public abstract val dynamicPackages: SetProperty<String>

    /**
     * Test classes that always run, whatever changed. Each entry is a class name pattern
     * made of letters, digits, `_`, `$`, `.` and the wildcard `*`, which matches any
     * sequence of characters including dots. An entry without a dot matches the simple
     * class name, so `*IntegrationTest` matches every class with that suffix. At most
     * 1000 entries of at most 512 characters.
     */
    public abstract val alwaysRun: SetProperty<String>

    /**
     * How the plugin treats the Test tasks: `auto` selects the tests a change can reach, `full` runs every test
     * and `off` leaves the tasks exactly as they are without the plugin. The Gradle property `-PtestImpact` and
     * the environment variable `TEST_IMPACT` take precedence over this value. Case-insensitive; defaults to
     * `auto`. An invalid value fails the build with a message naming where it came from.
     */
    public abstract val mode: Property<String>

    /**
     * Git ref the changes are measured against, for example `origin/main`. When absent the plugin derives it
     * from the repository. An empty value counts as not set. Otherwise at most 255 characters, no whitespace or
     * control characters, no leading `-` and no `..` at either end. On a detached HEAD only a value set here is
     * used; without one the whole task runs. The Gradle property `-PtestImpact.baseRef=<ref>` takes precedence over
     * this value, so one run can use another base without editing the build; a commit of the branch works as well.
     */
    public abstract val baseRef: Property<String>

    /**
     * Whether a Test task is measured against the tree of its last green run instead of the whole git diff: after a
     * run that was green end to end the plugin remembers the changed files it verified, and the next run selects only
     * the tests that files differing from them reach. Every rule that forces a wider or full run still looks at the
     * whole git diff. Defaults to `false`. The Gradle property `-PtestImpact.incremental=true` and the environment
     * variable `TEST_IMPACT_INCREMENTAL` take precedence over this value; an invalid value there fails the build with
     * a message naming where it came from.
     */
    public abstract val incremental: Property<Boolean>

    /**
     * Whether a test class that passed in earlier builds of the same repository, with the same code below it, the
     * same libraries and the same run settings, is left out of a run. A class is reused only after it passed in three
     * builds, never when it failed in the last 14 days, and never when its code reaches the clock, a random source,
     * the network or reflection. Entries live in the Gradle user home and are shared by all worktrees of the
     * repository. Only applies in mode `auto`. Defaults to `false`. The Gradle property
     * `-PtestImpact.resultCache=true` and the environment variable `TEST_IMPACT_RESULT_CACHE` take precedence over
     * this value; an invalid value there fails the build with a message naming where it came from.
     */
    public abstract val resultCache: Property<Boolean>

    /**
     * Largest share of the test classes, in percent, that a partial selection may hold. A selection above it
     * runs the full task because a change that wide is not worth analysing. 1 to 100; defaults to 60.
     */
    public abstract val wideChangePercent: Property<Int>

    /**
     * Fewest test classes a task needs before [wideChangePercent] applies, so small modules are never run in
     * full for that reason. 0 to 1,000,000; defaults to 12.
     */
    public abstract val wideChangeMinClasses: Property<Int>
}
