package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.results.KeyRefusal

/**
 * What the result cache did for one Test task.
 *
 * @property reused how many classes were left out of the run.
 * @property refusal why the cache did not look at the classes at all; null when it did.
 * @property notCacheable classes that always run, by the reason they have no key.
 * @property blocked classes that run because they failed lately (a red mark).
 * @property misses classes that have a key but no entry that passed often enough.
 * @property missed every keyed class that runs, with the reason, sorted by class name: [blocked] plus [misses].
 * @property tainting the classes that keep the most classes from having a key, at most [MAX_TAINTING], the largest
 * count first and then by name.
 */
internal data class ResultCacheOutcome(
    val reused: Int,
    val refusal: String? = null,
    val notCacheable: Map<KeyRefusal, Int> = emptyMap(),
    val blocked: Int = 0,
    val misses: Int = 0,
    val tainting: List<Tainting> = emptyList(),
    val missed: List<ClassMiss> = emptyList(),
) {
    companion object {
        const val MAX_TAINTING: Int = 5
    }
}
