// recall-scenario: kotlin-side-effect
package core

class Audit {
    val lines = mutableListOf<String>()

    fun record(name: String) {
        lines.add(name)
        lines.add(name.length.toString())
    }
}
