package gg.aquatic.testimpact.fallback

import java.nio.file.Path

/**
 * What the Gradle model says about one Test task, read at execution time from values captured at configuration time.
 *
 * @property components the components of its test runtime classpath: project paths (`:a:b`) and `group:module:version`;
 * BOMs, platforms and source-less aggregators are components too.
 * @property closure the project paths of the tasks it depends on, null when the task graph could not be read.
 * @property inputRoots the declared input files and directories of the task.
 * @property classpathFingerprint digest of [components], of every classpath entry in order and of every declared input
 * file, each named relative to the repository, the Gradle user home or the local Maven repository when below one.
 * @property configFingerprint digest of the Test configuration the build set: system properties, JVM arguments, added
 * environment and the number of argument providers.
 */
internal class ModelFacts(
    val components: Set<String>,
    val closure: Set<String>?,
    val inputRoots: Set<Path>,
    val classpathFingerprint: String,
    val configFingerprint: String,
)
