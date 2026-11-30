// recall-scenario: inline-copy
package appk

import core.Defaults
import core.clamp
import constlib.Ceiling
import constlib.fold

class Bounded {
    fun cap(value: Int): Int = minOf(value, Ceiling.MAX)

    fun round(value: Int): Int = fold(value, 4)

    fun bound(value: Int): Int = clamp(value, 0, Defaults.LIMIT)

    fun label(): String = Defaults.NAME + "-k"

    fun isSmall(value: Int): Boolean {
        if (value < Defaults.LIMIT) {
            return true
        }
        return false
    }
}
