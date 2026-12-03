package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.seed.NondeterministicCall

/**
 * The class that keeps another class from having a key.
 *
 * @property source binary name of the class that carries the [reason] itself.
 * @property reason [KeyRefusal.NONDETERMINISTIC] or [KeyRefusal.DYNAMIC].
 * @property calls for a nondeterministic source, its first call of each group the policy refuses, sorted by group;
 * empty for a dynamic one.
 */
internal data class Taint(val source: String, val reason: KeyRefusal, val calls: List<NondeterministicCall> = emptyList())
