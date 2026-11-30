// recall-scenario: interface-consumer
package app;

import api.Greeter;

public class Welcome {
    private final Greeter greeter;

    public Welcome(Greeter greeter) {
        this.greeter = greeter;
    }

    public String welcome(String name) {
        if (name.isEmpty()) {
            return "nobody";
        }
        return greeter.greet(name) + "?";
    }
}
