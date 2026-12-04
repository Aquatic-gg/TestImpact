package gg.aquatic.testimpact.gradle.internal

import org.gradle.api.Project
import org.gradle.api.file.FileCollection
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import java.util.concurrent.Callable

/**
 * The declared input files and the system property values of a Test task, which a build script may point at a data
 * file the test reads. The input files stay a lazy collection until [read] runs at execution time, as the classpath of
 * [gg.aquatic.testimpact.select.gradle.TestTaskCapture] does: resolving them while the configuration cache entry is
 * stored would freeze a classpath that a task lists lazily. It holds no project or task field, so it is a
 * configuration cache value.
 */
internal class TestInputCapture private constructor(
    private val inputFiles: FileCollection,
    private val jvmArgs: Provider<List<String>>,
    private val workingDir: Provider<String>,
) {

    /**
     * @property inputFiles absolute paths of the declared input files and directories
     * @property propertyValues the values of the `-Dkey=value` arguments, which cover system properties and argument providers
     * @property workingDir the working directory of the test JVM, where a relative value resolves
     * @property unreadable the class of the failure when the inputs cannot be resolved (an input another plugin maps
     * from a task output that has not run), null otherwise
     */
    data class Captured(
        val inputFiles: List<String>,
        val propertyValues: List<String>,
        val workingDir: String,
        val unreadable: String?,
    )

    /** Never throws: what cannot be read is reported as [Captured.unreadable]. Call at execution time only. */
    fun read(): Captured {
        val directory = try {
            workingDir.getOrElse("")
        } catch (e: RuntimeException) {
            return Captured(emptyList(), emptyList(), "", e.javaClass.name)
        }
        return try {
            Captured(inputFiles.files.map { it.absolutePath }, jvmArgs.get().mapNotNull(::propertyValue), directory, null)
        } catch (e: RuntimeException) {
            Captured(emptyList(), emptyList(), directory, e.javaClass.name)
        }
    }

    companion object {
        fun of(project: Project, test: Test): TestInputCapture {
            val providers = project.providers
            return TestInputCapture(
                project.objects.fileCollection().from(Callable { test.inputs.files }),
                providers.provider { test.allJvmArgs },
                providers.provider { test.workingDir.absolutePath },
            )
        }

        /** The value of a `-Dkey=value` argument, null for any other argument or one without a value. */
        internal fun propertyValue(arg: String): String? {
            if (!arg.startsWith("-D")) return null
            val equals = arg.indexOf('=')
            return if (equals < 0) null else arg.substring(equals + 1)
        }
    }
}
