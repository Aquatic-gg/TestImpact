package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.SelectionFile
import gg.aquatic.testimpact.gradle.internal.SelectionGate
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test

/**
 * Whether a Test task runs every test class: the plugin decided to apply and the selection file asks for a full run.
 * Holds providers and values only, so it is a configuration cache value.
 */
internal open class FullRunCheck(
    private val selection: Provider<RegularFile>,
    private val inputs: Provider<SelectionInputsService>,
    private val baseline: Set<String>,
    private val taskKey: String,
) {
    /** @throws Exception when the selection cannot be read */
    open fun isFull(test: Test): Boolean =
        SelectionGate.verdict(test, taskKey, inputs.get(), baseline) == SelectionGate.Verdict.APPLIES &&
            SelectionFile.read(selection.get().asFile.toPath()) == null
}
