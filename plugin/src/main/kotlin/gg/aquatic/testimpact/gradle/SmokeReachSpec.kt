package gg.aquatic.testimpact.gradle

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.SetProperty

/**
 * The `testImpact { smoke { } }` block: what a smoke run, one that starts a server with the built plugin jars, loads.
 * `testImpactSmokeReach` reads it to tell whether the changes of the working tree can matter to that run. Leaving it
 * empty keeps the task answering `run`, so a build that does not configure it behaves as before.
 */
public abstract class SmokeReachSpec {

    /**
     * Everything the smoke run loads: the server plugin jars and the classpath of the smoke harness. Class directories
     * and jars; build dependencies of the files are built before the task runs. Empty means smoke reach is not
     * configured.
     */
    public abstract val classpath: ConfigurableFileCollection

    /**
     * Class names the smoke run enters, as dotted names with `*` wildcards such as `com.example.smoke.*`, added to the
     * entry points the plugin descriptors name (`main`, `bootstrapper` and `loader` of `plugin.yml`,
     * `paper-plugin.yml` and `bungee.yml`) and to the classes those descriptors and resources name. Without a
     * descriptor entry and without a pattern every class of [classpath] is an entry point. At most 1000 entries of at
     * most 512 characters.
     */
    public abstract val roots: SetProperty<String>
}
