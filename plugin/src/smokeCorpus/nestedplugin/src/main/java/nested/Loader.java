package nested;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

public final class Loader {
    private static final String IMPLEMENTATION = "META-INF/waves/implementation.jar";
    private static final String MANIFEST = "META-INF/waves/loader-manifest.txt";

    public String enable(Consumer<String> onLoad) throws Exception {
        ClassLoader own = Loader.class.getClassLoader();
        String entrypoint = entrypoint(own);
        Path jar = Files.createTempFile("smoke-nested", ".jar");
        try (InputStream in = own.getResourceAsStream(IMPLEMENTATION)) {
            if (in == null) {
                throw new IOException("missing " + IMPLEMENTATION);
            }
            Files.copy(in, jar, StandardCopyOption.REPLACE_EXISTING);
        }
        try (ImplLoader child = new ImplLoader(jar.toUri().toURL(), own, onLoad)) {
            Object plugin = Class.forName(entrypoint, true, child).getDeclaredConstructor().newInstance();
            return "nested:" + plugin.getClass().getMethod("enable").invoke(plugin);
        } finally {
            Files.deleteIfExists(jar);
        }
    }

    private static String entrypoint(ClassLoader own) throws IOException {
        try (InputStream in = own.getResourceAsStream(MANIFEST)) {
            if (in == null) {
                throw new IOException("missing " + MANIFEST);
            }
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.startsWith("entrypoint ")) {
                    return line.substring("entrypoint ".length()).trim();
                }
            }
        }
        throw new IOException(MANIFEST + " names no entrypoint");
    }
}
