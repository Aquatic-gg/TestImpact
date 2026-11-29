package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CoreCodecTest {
    @Test
    fun encodesWithTheUppercaseHook() {
        assertEquals(
            "[AB]", CoreCodec().encode("ab"))
    }
}
