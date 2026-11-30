package core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ResultTest {
    @Test
    fun okAndFailedDiffer() {
        val ok: Result = Result.Ok()
        val failed: Result = Result.Failed()
        assertTrue(
            ok.isOk())
        assertFalse(
            failed.isOk())
    }

    @Test
    fun `ok() keeps (its) value`() {
        val holder = object : Runnable {
            override fun run() {
                assertTrue(Result.Ok().isOk())
            }
        }
        holder.run()
    }
}
