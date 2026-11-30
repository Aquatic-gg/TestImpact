// recall-scenario: reflection-same-package
package core.reflect

class Loader {
    fun load(simple: String): Any? {
        val type = Class.forName("core.reflect." + simple)
        return type.getDeclaredConstructor().newInstance()
    }
}
