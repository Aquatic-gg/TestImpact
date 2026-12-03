package gg.aquatic.testimpact.seed

/**
 * The first call of one group of [gg.aquatic.testimpact.seed.internal.NondeterministicApis] that a class makes.
 *
 * @property group the group bit.
 * @property api `owner.name` of the called method, for the report.
 */
internal data class NondeterministicCall(val group: Int, val api: String)
