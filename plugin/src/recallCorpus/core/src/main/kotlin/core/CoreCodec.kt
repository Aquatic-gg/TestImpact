// recall-scenario: inherited-hook
package core

import api.AbstractCodec

class CoreCodec : AbstractCodec() {
    override fun hook(value: String): String {
        return value.uppercase()
    }
}
