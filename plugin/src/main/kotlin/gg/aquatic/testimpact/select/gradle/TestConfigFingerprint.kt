package gg.aquatic.testimpact.select.gradle

import gg.aquatic.testimpact.durations.OrderClasses
import gg.aquatic.testimpact.durations.UserOrderer
import gg.aquatic.testimpact.incremental.ContentHash
import gg.aquatic.testimpact.results.KeyInputs
import org.gradle.api.tasks.testing.Test
import java.util.UUID

/**
 * A digest of what the build put on a Test task: system properties, JVM arguments, environment entries and the number of
 * JVM argument providers. A build script that reads the dependency declarations of another project can pass them on
 * through one of these, so a digest that differs from the one of the last full run shows the declarations were read.
 *
 * The properties the plugin itself sets for the class order are left out: they appear while the task runs, and the
 * digest must be the same before and after.
 */
internal object TestConfigFingerprint {
    private val OWN_PROPERTIES = setOf(UserOrderer.PROPERTY, OrderClasses.ORDER_FILE_PROPERTY)

    /** Never throws. A task that cannot be read gets a digest that matches nothing, not even itself. */
    fun of(test: Test): String = try {
        digest(
            test.systemProperties,
            test.jvmArgs.orEmpty(),
            KeyInputs.addedEnvironment(test.environment.mapValues { it.value.toString() }, ProcessBuilder().environment()),
            test.jvmArgumentProviders.size,
        )
    } catch (_: RuntimeException) {
        unreadable()
    } catch (_: LinkageError) {
        unreadable()
    }

    fun digest(
        systemProperties: Map<String, Any?>,
        jvmArgs: List<String>,
        environment: Map<String, String>,
        argumentProviders: Int,
    ): String {
        val properties = systemProperties.filterKeys { it !in OWN_PROPERTIES }.map { "${it.key}=${it.value}" }.sorted()
        val lines = listOf(
            "systemProperties=" + properties.joinToString("\u0000"),
            "jvmArgs=" + jvmArgs.joinToString("\u0000"),
            "environment=" + environment.map { "${it.key}=${it.value}" }.sorted().joinToString("\u0000"),
            "argumentProviders=$argumentProviders",
        )
        return ContentHash.sha256(lines.joinToString("\n"))
    }

    private fun unreadable(): String = ContentHash.sha256("unreadable:" + UUID.randomUUID())
}
