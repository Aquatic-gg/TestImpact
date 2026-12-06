package gg.aquatic.testimpact.gradle

import org.gradle.api.Action
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Nested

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
     * builds that ran it, never when it failed in the last 14 days, and never when its code reaches reflection or
     * something outside its inputs: the clock, an unseeded random source, the network or a container runtime. A
     * duration measurement (`System.nanoTime`), a seeded random source and `java.net.URI` do not count, except in the
     * classes of the task's own test sources, which are strict about everything; [resultCacheTrust] vouches for more.
     * A build that selects no class ran nothing and adds to no count; counts grow in full runs caused by build logic,
     * dependency, toolchain or wide changes and in selected runs that keep running a class. Entries live in the
     * Gradle user home and are shared by all worktrees of the repository. Only applies in mode `auto`. Defaults to
     * `false`. The Gradle property `-PtestImpact.resultCache=true` and the environment variable
     * `TEST_IMPACT_RESULT_CACHE` take precedence over this value; an invalid value there fails the build with a
     * message naming where it came from.
     */
    public abstract val resultCache: Property<Boolean>

    /**
     * What you vouch for in the result cache, so that classes whose code reads the clock or a random source outside
     * the test sources can still be reused. Each entry is `clock` or `random` (every class outside the test sources
     * may read it) or a class name pattern with the syntax of [alwaysRun] (the class and its nested classes, whatever
     * it reads except reflection). The groups `duration`, `network` and `container` cannot be named; name the
     * classes instead. A class of the task's own test sources is never vouched for. A wrong vouch can leave a stale
     * green in place for up to 14 days, so name only what feeds no assertion; `testImpactReport` lists the classes
     * that block reuse. Trust is not part of any key: removing an entry makes the class run again, adding one makes it
     * wait for its three builds. The Gradle property `-PtestImpact.resultCacheTrust=a,b` and the environment variable
     * `TEST_IMPACT_RESULT_CACHE_TRUST` (comma separated) replace this value; at most 1000 entries of at most 512
     * characters, and an invalid entry fails the build naming where it came from. Empty by default.
     */
    public abstract val resultCacheTrust: SetProperty<String>

    /**
     * Whether a Test task starts its classes in the order of the last run's durations: the classes that were red
     * first, then the fastest to the slowest, classes without history last. The plugin records the durations of every
     * run; this setting only decides whether they are used. It adds a small JUnit Jupiter class orderer to the test
     * classpath and does nothing for a task that already sets `junit.jupiter.testclass.order.default`, in a
     * `junit-platform.properties` or elsewhere. Defaults to `false`. The Gradle property `-PtestImpact.order=true` and
     * the environment variable `TEST_IMPACT_ORDER` take precedence over this value; an invalid value there fails the
     * build with a message naming where it came from.
     */
    public abstract val order: Property<Boolean>

    /**
     * Whether a Test task derives its `maxParallelForks` from the recorded class durations, the longest class, the sum
     * of all classes, the cores of the machine and how many of them are idle. The fork count never exceeds the cores
     * and never changes which classes run. A task that sets `maxParallelForks` above 1 itself, a task without a duration
     * file, a task whose longest class takes half of the total or more, and a task with a class that fails only when
     * forked keep the fork count the build script set. With more than one fork the classes start red first, then the
     * longest first inside each fork: Gradle hands the classes to the forks round-robin, so this orders a fork's work
     * and does not shorten it. Defaults to `false`. The Gradle property `-PtestImpact.autoForks=true` and the environment variable
     * `TEST_IMPACT_AUTO_FORKS` take precedence over this value; an invalid value there fails the build with a message
     * naming where it came from.
     */
    public abstract val autoForks: Property<Boolean>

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

    /**
     * Full-run rules to keep in their broad form. A task still runs in full where the plugin cannot show the reach of
     * a change, but two rules look at it more closely: `unknown-file-type` lets a documentation or data file that no
     * string of the task names pass, and `wide-change` counts only changes that span two modules. Listing an id
     * restores that rule to the earlier behaviour: any file in a source tree the plugin cannot map, any wide
     * selection. A changed module build script runs in full unless only its dependency coordinates changed and the
     * build model shows the task cannot reach the module; `build-logic` restores the full run for every build script.
     * Valid ids are `unknown-file-type`, `wide-change` and `build-logic`; another id fails the build naming them.
     * Defaults to empty.
     */
    public abstract val broadRules: SetProperty<String>

    /**
     * Whether the quick phase of a red run stops at its first failing test. The red classes it did not reach stay
     * red and the full run is still required before a green verdict. `false` runs every quick class, as before.
     * Defaults to `true`.
     */
    public abstract val quickFailFast: Property<Boolean>

    /**
     * What the smoke run of the build loads, so `testImpactSmokeReach` can report whether the changes reach it. Not
     * configured by default, which reports `run`.
     */
    @get:Nested
    public abstract val smoke: SmokeReachSpec

    /** Configures [smoke]. */
    public fun smoke(action: Action<in SmokeReachSpec>) {
        action.execute(smoke)
    }
}
