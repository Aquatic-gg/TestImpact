package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AuditTest {
    @Test
    fun recordsTheNameAndItsLength() {
        val audit = Audit()
        audit.record("ab")
        assertEquals(
            listOf("ab", "2"), audit.lines)
    }
}
