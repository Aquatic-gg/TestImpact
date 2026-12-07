package gg.aquatic.testimpact.seed.lookupfixture

class ReversedMemberName {
    fun load(name: String): Any? = Class::class.java.getMethod("emaNrof".reversed(), String::class.java).invoke(null, name)
}
