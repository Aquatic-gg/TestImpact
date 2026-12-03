package gg.aquatic.testimpact.orderer;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.ClassDescriptor;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.ClassOrdererContext;

/**
 * Starts the test classes listed in the file named by the configuration parameter {@code testimpact.order.file}, one
 * class name per line, in that order. Classes the file does not list follow in the order they had. A missing, oversized
 * or unreadable file leaves the order untouched; this class never fails a test run.
 */
public final class TestImpactClassOrderer implements ClassOrderer {
    public static final String ORDER_FILE_PARAMETER = "testimpact.order.file";

    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final int MAX_LINES = 100_000;

    @Override
    public void orderClasses(ClassOrdererContext context) {
        try {
            Optional<String> location = context.getConfigurationParameter(ORDER_FILE_PARAMETER);
            if (!location.isPresent() || location.get().trim().isEmpty()) {
                return;
            }
            Map<String, Integer> positions = read(Paths.get(location.get().trim()));
            if (positions.isEmpty()) {
                return;
            }
            List<? extends ClassDescriptor> descriptors = context.getClassDescriptors();
            descriptors.sort((left, right) -> Integer.compare(position(positions, left), position(positions, right)));
        } catch (IOException | RuntimeException ignored) {
            // The order is a speed-up; any trouble means the tests run in the order Jupiter chose.
        }
    }

    private static int position(Map<String, Integer> positions, ClassDescriptor descriptor) {
        Integer position = positions.get(descriptor.getTestClass().getName());
        return position == null ? Integer.MAX_VALUE : position;
    }

    private static Map<String, Integer> read(Path file) throws IOException {
        Map<String, Integer> positions = new HashMap<>();
        if (!Files.isRegularFile(file) || Files.size(file) > MAX_BYTES) {
            return positions;
        }
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            int count = 0;
            while ((line = reader.readLine()) != null && count < MAX_LINES) {
                String name = line.trim();
                if (!name.isEmpty() && !positions.containsKey(name)) {
                    positions.put(name, count++);
                }
            }
        }
        return positions;
    }
}
