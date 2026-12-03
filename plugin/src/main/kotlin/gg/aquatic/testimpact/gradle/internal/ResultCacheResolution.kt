package gg.aquatic.testimpact.gradle.internal

/**
 * Chooses the `resultCache` setting from its three sources: the Gradle property `-PtestImpact.resultCache`, the
 * environment variable `TEST_IMPACT_RESULT_CACHE` and the `resultCache` property of the extension, in that order of
 * precedence.
 */
internal object ResultCacheResolution {
    private val setting = BooleanSettingResolution("testImpact.resultCache", "TEST_IMPACT_RESULT_CACHE")

    /**
     * Blank values count as unset; without any source the setting is off.
     *
     * @throws IllegalArgumentException when the winning source holds a value that is not `true` or `false`; the
     * message names the source and the allowed values
     */
    fun resolve(gradleProperty: String?, env: String?, dsl: Boolean?): Boolean = setting.resolve(gradleProperty, env, dsl)
}
