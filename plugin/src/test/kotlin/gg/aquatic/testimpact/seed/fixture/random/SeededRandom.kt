package gg.aquatic.testimpact.seed.fixture.random

import kotlin.random.Random

class SeededRandom {
    fun pick(): Int = Random(42).nextInt(10)

    fun any(values: List<String>): String = values.random(Random(7))
}
