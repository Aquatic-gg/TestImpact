package gg.aquatic.testimpact.durations

import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault

/**
 * Copies the orderer jar of a project out of the plugin. Test tasks with `order` on take [jar] on their classpath, so
 * the jar exists before Gradle fingerprints the classpath: the cache key and the up-to-date state then depend on its
 * content only, it is written again after `clean` also when a configuration cache entry is reused, and Test tasks
 * running in parallel never write it themselves.
 */
@DisableCachingByDefault(because = "Copying a resource of the plugin is cheaper than a cache lookup.")
internal abstract class OrdererJarTask : DefaultTask() {

    /** The jar; its name carries the hash of its content, so a plugin with another orderer writes another file. */
    @get:OutputFile
    abstract val jar: RegularFileProperty

    @TaskAction
    fun extract() {
        val target = jar.get().asFile.toPath()
        val written = OrdererJar.extract(target.parent)
        check(written == target) { "the orderer jar was written as $written instead of $target" }
    }

    companion object {
        private const val NAME = "testImpactOrdererJar"

        /**
         * Registers the task of [project]; called once per project, and only when `order` is on.
         *
         * @throws java.io.IOException when the jar is missing from the plugin
         */
        fun register(project: Project): TaskProvider<OrdererJarTask> {
            val fileName = OrdererJar.fileName()
            return project.tasks.register(NAME, OrdererJarTask::class.java) { task ->
                task.description = "Copies the TestImpact class orderer jar that Test tasks with 'order' on use."
                task.jar.set(project.layout.buildDirectory.file("testimpact/orderer/$fileName"))
            }
        }
    }
}
