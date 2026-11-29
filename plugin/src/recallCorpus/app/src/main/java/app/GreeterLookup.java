// recall-scenario: service-loader-consumer
package app;

import api.Greeter;
import java.util.ServiceLoader;

public class GreeterLookup {
    public String greetAll(String name) {
        StringBuilder out = new StringBuilder();
        for (Greeter greeter : ServiceLoader.load(Greeter.class)) {
            out.append(greeter.greet(name));
        }
        return out.toString();
    }
}
