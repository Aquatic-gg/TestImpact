package gg.aquatic.testimpact.recall

import java.nio.file.Path

/**
 * A deliberately blind selector for the harness self-test: it keeps only the test classes of the module the mutant sits in, as a
 * selection that ignores dependencies between modules would. It reuses the oracle run, so the selecting build is never started.
 */
internal class BlindSelection(private val inner: BuildRuns, private val project: Path) : BuildRuns {
    private var latest: FullRun? = null

    override fun full(): FullRun = inner.full().also { latest = it }

    override fun prime(): FullRun = inner.prime()

    override fun selecting(): SelectedRun {
        val oracle = checkNotNull(latest) { "selecting() needs the full run of the same mutant first" }
        val module = RecallGit.run(project, "status", "--porcelain").lineSequence()
            .map { it.drop(3).trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.substringBefore('/')
        return SelectedRun(oracle.results.filterKeys { it.substringBefore(':') == module }, emptyMap())
    }
}
