// recall-scenario: kotlin-object
package core

object Registry {
    fun normalize(name: String): String = name.trim().lowercase()

    fun isValid(name: String): Boolean = name.isNotBlank()

    fun pick(first: String, second: String): String {
        if (first.isEmpty()) {
            return second
        }
        return first
    }
}
