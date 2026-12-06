package server.mod

import lib.Extension
import shared.Shared

class Extra : Extension {
    override fun run(): String = "extra:" + Shared.tag("mod")
}
