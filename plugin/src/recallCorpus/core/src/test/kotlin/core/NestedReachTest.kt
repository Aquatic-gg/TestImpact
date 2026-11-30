package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NestedReachTest {
    @Nested
    inner class Inner {
        @Test
        fun reachesThroughAnInnerClass() {
            assertEquals(
                "inner", ViaInner.label())
        }
    }

    class Helper {
        fun check() {
            assertEquals(
                "nested", ViaNested.label())
        }
    }

    @Test
    fun reachesThroughANestedClass() {
        Helper().check()
    }

    @Test
    fun reachesThroughAnAnonymousClass() {
        val check = object : Runnable {
            override fun run() {
                assertEquals(
                    "anonymous", ViaAnonymous.label())
            }
        }
        check.run()
    }
}
