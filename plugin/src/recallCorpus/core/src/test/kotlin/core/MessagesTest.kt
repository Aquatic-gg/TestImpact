package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MessagesTest {
    @Test
    fun readsTheBundledMessage() {
        assertEquals(
            "hello", Messages.text("greeting"))
    }
}
