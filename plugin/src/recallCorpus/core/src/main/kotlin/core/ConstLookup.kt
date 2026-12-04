// recall-scenario: class-name-constant
package core

import named.Target

class ConstLookup {
    fun labelOf(): String {
        val type = Class.forName("named.Target")
        val target = Target()
        check(type.isInstance(target))
        return target.label()
    }
}
