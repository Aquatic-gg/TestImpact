package gg.aquatic.testimpact.durations

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class RunOrderTest {

    private fun known(vararg entries: Triple<String, Long, DurationResult>) = DurationRead.Known(
        1,
        entries.associate { (name, millis, result) -> name to DurationEntry(name, millis, result, 1) },
    )

    @Test
    fun `red first then ascending then unknown in input order`() {
        val history = known(
            Triple("Slow", 900, DurationResult.GREEN),
            Triple("Fast", 10, DurationResult.GREEN),
            Triple("Red", 500, DurationResult.RED),
        )

        val ordered = RunOrder.order(listOf("Zed", "Slow", "Alpha", "Fast", "Red"), history)

        assertEquals(listOf("Red", "Fast", "Slow", "Zed", "Alpha"), ordered)
    }

    @Test
    fun `longest first keeps red first then descends and leaves unknown classes last`() {
        val history = known(
            Triple("Slow", 900, DurationResult.GREEN),
            Triple("Fast", 10, DurationResult.GREEN),
            Triple("Mid", 300, DurationResult.GREEN),
            Triple("Red", 5, DurationResult.RED),
        )

        val ordered = RunOrder.order(listOf("Zed", "Fast", "Slow", "Mid", "Red"), history, longestFirst = true)

        assertEquals(listOf("Red", "Slow", "Mid", "Fast", "Zed"), ordered)
    }

    @Test
    fun `longest first breaks ties by name`() {
        val history = known(Triple("B", 5, DurationResult.GREEN), Triple("A", 5, DurationResult.GREEN))

        assertEquals(listOf("A", "B"), RunOrder.order(listOf("B", "A"), history, longestFirst = true))
    }

    @Test
    fun `ties go by name`() {
        val history = known(Triple("B", 5, DurationResult.GREEN), Triple("A", 5, DurationResult.GREEN))

        assertEquals(listOf("A", "B"), RunOrder.order(listOf("B", "A"), history))
    }

    @Test
    fun `no usable history leaves the input unchanged`() {
        val input = listOf("C", "A", "B")

        assertEquals(input, RunOrder.order(input, DurationRead.None))
        assertEquals(input, RunOrder.order(input, DurationRead.Damaged))
        assertEquals(input, RunOrder.order(input, DurationRead.Known(1, emptyMap())))
    }

    @Test
    fun `the result is always a reordering of the input`() {
        val random = Random(7)
        repeat(200) {
            val names = List(random.nextInt(0, 30)) { "C${random.nextInt(0, 20)}" }
            val history = DurationRead.Known(
                1,
                (0 until 20).filter { random.nextBoolean() }.associate { i ->
                    val result = DurationResult.entries[random.nextInt(DurationResult.entries.size)]
                    "C$i" to DurationEntry("C$i", random.nextLong(0, 100), result, 1)
                },
            )

            assertEquals(names.sorted(), RunOrder.order(names, history).sorted())
        }
    }
}
