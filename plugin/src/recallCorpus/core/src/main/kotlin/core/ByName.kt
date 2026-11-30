// recall-scenario: class-name-string
package core

class ByName {
    fun labelOf(): String {
        val type = Class.forName("named.Target")
        val target = type.getDeclaredConstructor().newInstance()
        return type.getMethod("label").invoke(target) as String
    }
}
