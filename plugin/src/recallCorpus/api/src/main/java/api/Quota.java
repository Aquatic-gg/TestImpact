// recall-scenario: copied-resource
package api;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public final class Quota {
    private Quota() {
    }

    public static int max() {
        try (InputStream in = Quota.class.getResourceAsStream("/api/limits.properties")) {
            Properties values = new Properties();
            values.load(in);
            return Integer.parseInt(values.getProperty("max"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
