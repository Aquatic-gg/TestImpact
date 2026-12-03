package gg.aquatic.testimpact.gradle.internal

/**
 * Chooses the `incremental` setting from its three sources: the Gradle property `-PtestImpact.incremental`, the
 * environment variable `TEST_IMPACT_INCREMENTAL` and the `incremental` property of the extension, in that order of
 * precedence.
 */
internal object IncrementalResolution {
    private val setting = BooleanSettingResolution("testImpact.incremental", "TEST_IMPACT_INCREMENTAL")

    /**
     * Blank values count as unset; without any source the setting is off.
     *
     * @throws IllegalArgumentException when the winning source holds a value that is not `true` or `false`; the
     * message names the source and the allowed values
     */
    fun resolve(gradleProperty: String?, env: String?, dsl: Boolean?): Boolean = setting.resolve(gradleProperty, env, dsl)
}
