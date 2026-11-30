package gg.aquatic.testimpact.seed.concatfixture

class KotlinConcat {
    fun path(kind: String): String = "api/" + kind + ".properties"

    fun template(kind: String): String = "api/$kind.properties"

    fun stem(extension: String): String = "limits$extension"
}
