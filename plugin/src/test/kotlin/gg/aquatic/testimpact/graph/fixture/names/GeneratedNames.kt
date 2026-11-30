package gg.aquatic.testimpact.graph.fixture.names

class GeneratedNames {
    fun `x() says (y) z`(): Comparator<String> {
        class Local {
            fun target() = GeneratedTarget()
        }
        Local().target()
        return object : Comparator<String> {
            override fun compare(a: String, b: String): Int = GeneratedTarget().value().length
        }
    }
}
