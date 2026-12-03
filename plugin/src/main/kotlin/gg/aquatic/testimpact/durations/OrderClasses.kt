package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.AtomicFile
import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import java.nio.file.Files

/**
 * Makes a Test task start the classes the last run found red first, then the fastest, using the durations recorded
 * before. The orderer jar is named on the task's classpath from configuration on (see [OrdererJar]), since Gradle does
 * not read the classpath again after it fingerprinted it; this action writes the file if it is not there, which is
 * safe for Test tasks running in parallel, and runs after the fingerprint, so the order file and the system properties
 * do not change the cache key. It orders when `order` is on, and also when `autoForks` is on and the task runs with
 * several forks, then slowest first. A task that has no history, or whose build already chose a Jupiter class
 * orderer, runs as before. When the order cannot be applied the task runs unordered and the build says so once.
 */
internal class OrderClasses(
    private val history: Provider<RegularFile>,
    private val orderFile: Provider<RegularFile>,
    private val jarDirectory: Provider<Directory>,
    private val service: Provider<SelectionInputsService>,
    private val order: Boolean = true,
    private val autoForks: Boolean = false,
) : Action<Task> {
    override fun execute(task: Task) {
        val test = task as? Test ?: return
        val logger = task.logger
        // With the fork count derived from the durations, several forks start the slowest classes first.
        val longestFirst = autoForks && test.maxParallelForks > 1
        if (!order && !longestFirst) return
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
            AtomicFile.write(path, RunOrder.order(known.entries.keys.sorted(), read, longestFirst).joinToString("\n", postfix = "\n"))
            val jar = OrdererJar.extract(jarDirectory.get().asFile.toPath())
            check(Files.isRegularFile(jar)) { "the orderer jar could not be written" }
            check(test.classpath.files.any { it.name == jar.fileName.toString() }) { "the orderer jar is not on the test classpath" }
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
