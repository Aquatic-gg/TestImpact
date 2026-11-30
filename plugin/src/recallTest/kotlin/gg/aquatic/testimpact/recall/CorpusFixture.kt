package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path

/** The synthetic corpus as a committed throw-away work tree with a real build driver, one TestKit directory for all corpus tests. */
internal class CorpusFixture private constructor(private val workspace: Workspace, val runs: BuildDriver) : AutoCloseable {
    val root: Path get() = workspace.root
    val treeSha: String get() = workspace.treeSha

    override fun close() = workspace.close()

    companion object {
        const val SEED = 20260101L
        private val base: Path = Path.of("build", "tmp", "recall-test").toAbsolutePath()

        fun open(seed: Long = SEED): CorpusFixture {
            val corpus = Path.of(checkNotNull(System.getProperty("testimpact.recallCorpus")) { "recallTest must pass testimpact.recallCorpus" })
            val tokens = mapOf(
                "KOTLIN_VERSION" to checkNotNull(System.getProperty("testimpact.kotlinVersion")) { "recallTest must pass testimpact.kotlinVersion" },
                "JUNIT_VERSION" to checkNotNull(System.getProperty("testimpact.junitVersion")) { "recallTest must pass testimpact.junitVersion" },
            )
            val workspace = Workspace.corpus(corpus, base.resolve("work"), seed, tokens)
            val kit = base.resolve("kit")
            return CorpusFixture(workspace, BuildDriver(workspace.root, kit, kit.resolve("cache")))
        }

        fun writeReport(name: String, text: String, json: String) {
            val directory = Path.of("build", "reports", "recall").toAbsolutePath()
            Files.createDirectories(directory)
            Files.writeString(directory.resolve("$name.txt"), text)
            Files.writeString(directory.resolve("$name.json"), json)
        }
    }
}
