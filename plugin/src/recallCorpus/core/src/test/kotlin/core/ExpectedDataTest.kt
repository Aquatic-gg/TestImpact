package core

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExpectedDataTest {
    @Test
    fun readsTheExpectedDocument() {
        val text = Files.readString(Path.of("src/test/data/expected.json"))
        assertTrue("\"status\": \"ok\"" in text)
    }
}
