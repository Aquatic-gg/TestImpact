package gg.aquatic.testimpact.graph.fixture.constants

class WithStaticFields {
    companion object {
        @JvmField
        val NAMES: List<String> = listOf("a", "b")

        val label: String = "label"
    }
}

class JvmFieldUser {
    fun names() = WithStaticFields.NAMES
}

class CompanionValUser {
    fun label() = WithStaticFields.label
}
