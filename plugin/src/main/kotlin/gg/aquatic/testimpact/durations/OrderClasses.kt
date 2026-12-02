package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.AtomicFile
import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test

/**
 * Makes a Test task start the classes the last run found red first, then the fastest, using the durations recorded
 * before. It runs after the task's inputs were fingerprinted, so neither the order file nor the extra jar changes the
 * cache key. A task that has no history, or whose build already chose a Jupiter class orderer, runs as before. When
 * Gradle refuses the change the task runs unordered and the build says so once.
 */
internal class OrderClasses(
    private val history: Provider<RegularFile>,
    private val orderFile: Provider<RegularFile>,
    private val jarDirectory: Provider<Directory>,
    private val ordererFiles: ConfigurableFileCollection,
    private val service: Provider<SelectionInputsService>,
) : Action<Task> {
    override fun execute(task: Task) {
        val test = task as? Test ?: return
        val logger = task.logger
        val read = DurationFile.read(history.get().asFile.toPath())
        val known = (read as? DurationRead.Known)?.takeIf { it.entries.isNotEmpty() }
        if (known == null) {
            logger.info("TestImpact {}: no duration history yet, the classes run in the default order", task.path)
            return
        }
        val own = UserOrderer.find(test.systemProperties, test.allJvmArgs, test.classpath.files)
        if (own != null) {
            logger.info("TestImpact {}: the class order is left alone, {}", task.path, own)
            return
        }
        try {
            val path = orderFile.get().asFile.toPath()
            AtomicFile.write(path, RunOrder.order(known.entries.keys.sorted(), read).joinToString("\n", postfix = "\n"))
            ordererFiles.from(OrdererJar.extract(jarDirectory.get().asFile.toPath()))
            test.classpath = test.classpath.plus(ordererFiles)
            test.systemProperty(UserOrderer.PROPERTY, ORDERER_CLASS)
            test.systemProperty(ORDER_FILE_PROPERTY, path.toAbsolutePath().toString())
        } catch (e: Exception) {
            if (service.get().warnOnce("order:${task.path}")) {
                logger.warn("TestImpact {}: the class order could not be applied, the classes run unordered ({}: {})", task.path, e.javaClass.name, e.message)
            }
        }
    }

    private companion object {
        const val ORDERER_CLASS = "gg.aquatic.testimpact.orderer.TestImpactClassOrderer"
        const val ORDER_FILE_PROPERTY = "testimpact.order.file"
    }
}
