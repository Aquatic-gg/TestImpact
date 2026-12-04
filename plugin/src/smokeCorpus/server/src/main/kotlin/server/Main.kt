package server

import constlib.Limits
import lib.BasePlugin
import lib.Constants
import lib.Greeting
import shared.Shared

class Main : BasePlugin() {
    override fun label(): String = "server"

    override fun onEnable(): String {
        val scale: (Int) -> Int = { it * Limits.MAX + Constants.STEP }
        val scaled = listOf(1, 2, 3).map(scale)
        val greeting = object : Greeting {
            override fun name(): String = "anon"
        }
        val parts = listOf(
            scaled.sum().toString(),
            greeting.greet(),
            Inner().describe(),
            Nested().describe(),
            Annotated().describe(),
            summarize(scaled),
        )
        return Shared.tag(parts.joinToString("|"))
    }

    inner class Inner {
        fun describe(): String = "inner:" + label()
    }

    class Nested {
        fun describe(): String = "nested"
    }
}
