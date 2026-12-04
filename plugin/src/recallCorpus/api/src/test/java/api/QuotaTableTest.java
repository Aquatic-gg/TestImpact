package api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class QuotaTableTest {
    @Test
    void everyTableOfTheFolderKeepsItsHeaderAndNumericLimit() throws IOException {
        Path folder = Path.of(System.getProperty("corpus.tables"));
        List<Path> tables;
        try (Stream<Path> files = Files.list(folder)) {
            tables = files.toList();
        }
        assertFalse(tables.isEmpty());
        for (Path table : tables) {
            List<String> lines = Files.readAllLines(table);
            assertEquals("name,limit", lines.get(0));
            assertEquals(10, Integer.parseInt(lines.get(1).split(",")[1]));
        }
    }
}
