package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.results.Taint

/**
 * A class that keeps others from being reused, with how many classes of the task it keeps out.
 *
 * @property taint the class, the reason and the calls that caused it.
 * @property classes how many classes of the task have no key because of it.
 */
internal data class Tainting(val taint: Taint, val classes: Int)
