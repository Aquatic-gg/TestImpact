// recall-scenario: inline-copy
package appk

import core.Defaults
import core.clamp

class Bounded {
    fun bound(value: Int): Int = clamp(value, 0, Defaults.LIMIT)

    fun label(): String = Defaults.NAME + "-k"

    fun isSmall(value: Int): Boolean {
        if (value < Defaults.LIMIT) {
            return true
        }
        return false
    }
}
