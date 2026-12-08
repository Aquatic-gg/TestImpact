package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.results.KeyInputs
import org.gradle.api.Project
import org.gradle.api.file.FileCollection
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider
import java.io.Serializable
import java.util.concurrent.Callable

/**
 * The declared input files and the system property values of a Test task, which a build script may point at a data
 * file the test reads. The input files stay a lazy collection until [read] runs at execution time, as the classpath of
 * [gg.aquatic.testimpact.select.gradle.TestTaskCapture] does: resolving them while the configuration cache entry is
 * stored would freeze a classpath that a task lists lazily. The argument providers are asked while the value is
 * computed for the entry and kept as plain strings, because a third-party provider may hold a task and cannot be a
 * configuration cache value; with the configuration cache on their arguments are therefore as of the time the entry is
 * stored, without it they are read when the task runs. One that throws does not fail the
 * build: the failure is kept and [read] reports it as unreadable. It holds no project, task or provider object.
 */
internal class TestInputCapture private constructor(
    private val inputFiles: FileCollection,
    private val systemProperties: Provider<Map<String, Any?>>,
    private val jvmArgs: Provider<List<String>>,
    private val argumentProviders: Provider<ProvidedArguments>,
    private val environment: Provider<Map<String, String>>,
    private val workingDir: Provider<String>,
) {

    /** The arguments of the argument providers as text, or the class of the failure of the first provider that threw. */
    internal data class ProvidedArguments(val arguments: List<String>, val failure: String?) : Serializable

    /**
     * @property inputFiles absolute paths of the declared input files and directories
     * @property propertyValues the values of the system properties, of the `-Dkey=value` arguments, of the argument
     * providers and the environment variables the build script added
     * @property workingDir the working directory of the test JVM, where a relative value resolves
     * @property unreadable the class of the failure when the inputs cannot be resolved (an input another plugin maps
     * from a task output that has not run, an argument provider that throws), null otherwise
     */
    data class Captured(
        val inputFiles: List<String>,
        val propertyValues: List<String>,
        val workingDir: String,
        val unreadable: String?,
    )

    /** Never throws: what cannot be read is reported as [Captured.unreadable]. Call at execution time only. */
    fun read(): Captured {
        var directory = ""
        return try {
            directory = workingDir.getOrElse("")
            val values = ArrayList<String>()
            for (value in systemProperties.getOrElse(emptyMap()).values) textOf(value)?.let(values::add)
            for (arg in jvmArgs.getOrElse(emptyList())) propertyValue(arg)?.let(values::add)
            val provided = argumentProviders.get()
            provided.failure?.let { return Captured(emptyList(), emptyList(), directory, it) }
            for (arg in provided.arguments) propertyValue(arg)?.let(values::add)
            values.addAll(environment.getOrElse(emptyMap()).values)
            Captured(inputFiles.files.map { it.absolutePath }, values, directory, null)
        } catch (e: Exception) {
            Captured(emptyList(), emptyList(), directory, e.javaClass.name)
        }
    }

    companion object {
        fun of(project: Project, test: Test): TestInputCapture {
            val providers = project.providers
            return TestInputCapture(
                project.objects.fileCollection().from(Callable { test.inputs.files }),
                providers.provider { test.systemProperties.toMap() },
                providers.provider { test.jvmArgs.orEmpty().toList() },
                providers.provider { argumentsOf(test.jvmArgumentProviders.toList()) },
                providers.provider { addedEnvironment(test) },
                providers.provider { test.workingDir.absolutePath },
            )
        }

        internal fun argumentsOf(argumentProviders: List<CommandLineArgumentProvider>): ProvidedArguments {
            val arguments = ArrayList<String>()
            for (provider in argumentProviders) {
                try {
                    provider.asArguments().mapTo(arguments) { it.toString() }
                } catch (e: Exception) {
                    return ProvidedArguments(emptyList(), e.javaClass.name)
                }
            }
            return ProvidedArguments(arguments, null)
        }

        /** The value of a `-Dkey=value` argument, null for any other argument or one without a value. */
        internal fun propertyValue(arg: String): String? {
            if (!arg.startsWith("-D")) return null
            val equals = arg.indexOf('=')
            return if (equals < 0) null else arg.substring(equals + 1)
        }

        /** The entries the build script put on the environment of [test], as [TestTaskWiring] keys them. */
        private fun addedEnvironment(test: Test): Map<String, String> =
            KeyInputs.addedEnvironment(test.environment.mapValues { it.value.toString() }, ProcessBuilder().environment())

        private fun textOf(value: Any?): String? = when (value) {
            null -> null
            is Provider<*> -> value.orNull?.toString()
            is Callable<*> -> value.call()?.toString()
            else -> value.toString()
        }
    }
}
