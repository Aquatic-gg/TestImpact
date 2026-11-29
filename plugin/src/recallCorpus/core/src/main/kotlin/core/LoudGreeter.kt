// recall-scenario: service-provider
package core

import api.Greeter

class LoudGreeter : Greeter {
    override fun greet(name: String): String = name.uppercase() + "!"
}
