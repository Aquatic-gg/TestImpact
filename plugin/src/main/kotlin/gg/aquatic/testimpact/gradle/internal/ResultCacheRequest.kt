package gg.aquatic.testimpact.gradle.internal

import java.io.Serializable

/**
 * How a Test task runs its tests, as far as the result cache cares and the filter fingerprint does not cover.
 *
 * @property jvmArgs every argument of the test JVM (`allJvmArgs`: JVM arguments, system properties, heap and flags).
 * @property environment the environment entries the build script added or changed.
 * @property workingDir the working directory, relative to the project when it lies inside it.
 * @property trust the validated `resultCacheTrust` entries, see [ResultCacheTrustResolution]. Not part of a key: it
 * only changes which classes may be keyed, and it is carried here so that it is an input of the tasks that read it.
 */
internal data class ResultCacheRequest(
    val jvmArgs: List<String>,
    val environment: Map<String, String>,
    val workingDir: String,
    val trust: List<String> = emptyList(),
) : Serializable {

    companion object {
        /** The only argument of a task whose JVM arguments could not be read; a request that has it is never keyed. */
        const val UNREADABLE_ARGUMENTS = "-Dtestimpact.unreadableArguments"
    }
}
