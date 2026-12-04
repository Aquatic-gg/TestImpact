package gg.aquatic.testimpact.seed.fixture.random

import kotlin.random.Random

class RandomDefaultArgument {
    fun pick(random: Random = Random): Int = random.nextInt(10)
}
