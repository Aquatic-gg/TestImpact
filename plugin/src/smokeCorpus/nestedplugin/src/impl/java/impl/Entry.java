package impl;

import java.util.function.Supplier;

public final class Entry {
    public String enable() {
        Supplier<String> supplier = () -> Reflect.declares("enable") ? "lambda" : "missing";
        return "entry:" + Used.value() + "|" + supplier.get();
    }
}
