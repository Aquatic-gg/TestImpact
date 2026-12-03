package gg.aquatic.testimpact.gradle.internal

import java.io.Serializable

/**
 * How a Test task runs its tests, as far as the result cache cares and the filter fingerprint does not cover.
 *
 * @property jvmArgs every argument of the test JVM (`allJvmArgs`: JVM arguments, system properties, heap and flags).
 * @property environment the environment entries the build script added or changed.
 * @property workingDir the working directory, relative to the project when it lies inside it.
 */
internal data class ResultCacheRequest(
    val jvmArgs: List<String>,
    val environment: Map<String, String>,
    val workingDir: String,
) : Serializable
