package gg.aquatic.testimpact.seed.concatfixture

class KotlinConcat {
    fun path(kind: String): String = "api/" + kind + ".properties"

    fun template(kind: String): String = "api/$kind.properties"

    fun stem(extension: String): String = "limits$extension"

    fun formatted(kind: String): String = String.format("schema/%s.json", kind)

    fun glob(): String = "schema/*.json"

    fun message(): String = "cannot read conf/app.yml or quotas.yml, giving up"

    @Location("fixture/features")
    fun annotated() = Unit

    annotation class Location(val value: String)
}
