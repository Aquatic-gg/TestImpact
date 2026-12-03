package gg.aquatic.testimpact.report

/**
 * What the report needs to show the fork rules: whether `autoForks` is on, each task's own `maxParallelForks` by task
 * path (1 for a task not listed) and the processors of the machine.
 */
internal data class ForkSetting(
    val enabled: Boolean,
    val own: Map<String, Int>,
    val cores: Int,
) {
    companion object {
        val OFF = ForkSetting(false, emptyMap(), 1)
    }
}
