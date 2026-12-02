package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.incremental.ContentHash
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.junit.JUnitOptions
import org.gradle.api.tasks.testing.junitplatform.JUnitPlatformOptions
import org.gradle.api.tasks.testing.testng.TestNGOptions
import java.util.UUID

/**
 * A digest of what narrows or alters a Test task without a changed file: its filter, tags, engines, categories, groups,
 * system properties and JVM arguments. A change of any of them makes an earlier green run say nothing about this one.
 *
 * The patterns of the command line are left out: the selection itself is applied through them, and the selection gate
 * already refuses a run that the user restricted.
 */
internal object FilterFingerprint {
    /** Never throws. A task that cannot be read gets a digest that matches nothing, not even itself. */
    fun of(test: Test): String = try {
        ContentHash.sha256(lines(test).joinToString("\n"))
    } catch (_: Exception) {
        unreadable()
    } catch (_: LinkageError) {
        unreadable()
    }

    private fun lines(test: Test): List<String> {
        val lines = ArrayList<String>()
        lines.add("include=" + joined(test.filter.includePatterns))
        lines.add("exclude=" + joined(test.filter.excludePatterns))
        lines.add("includes=" + joined(test.includes))
        lines.add("excludes=" + joined(test.excludes))
        when (val options = test.options) {
            is JUnitPlatformOptions -> {
                lines.add("includeTags=" + joined(options.includeTags))
                lines.add("excludeTags=" + joined(options.excludeTags))
                lines.add("includeEngines=" + joined(options.includeEngines))
                lines.add("excludeEngines=" + joined(options.excludeEngines))
            }
            is JUnitOptions -> {
                lines.add("includeCategories=" + joined(options.includeCategories))
                lines.add("excludeCategories=" + joined(options.excludeCategories))
            }
            is TestNGOptions -> {
                lines.add("includeGroups=" + joined(options.includeGroups))
                lines.add("excludeGroups=" + joined(options.excludeGroups))
            }
        }
        lines.add("systemProperties=" + test.systemProperties.entries.map { "${it.key}=${it.value}" }.sorted().joinToString("\u0000"))
        lines.add("jvmArgs=" + test.jvmArgs.orEmpty().joinToString("\u0000"))
        return lines
    }

    private fun joined(values: Collection<String>): String = values.sorted().joinToString("\u0000")

    private fun unreadable(): String = ContentHash.sha256("unreadable:" + UUID.randomUUID())
}
