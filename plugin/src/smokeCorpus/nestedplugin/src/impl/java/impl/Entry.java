package impl;

import java.util.function.Supplier;

public final class Entry {
    public String enable() {
        Supplier<String> supplier = () -> "lambda";
        return "entry:" + Used.value() + "|" + supplier.get();
    }
}
