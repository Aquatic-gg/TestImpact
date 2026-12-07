package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.invoke.MethodHandles;

public class ReflectiveHiddenClassData {
    public Object define(byte[] bytes, Object data) throws Throwable {
        return MethodHandles.Lookup.class
            .getMethod("defineHiddenClassWithClassData", byte[].class, Object.class, boolean.class, MethodHandles.Lookup.ClassOption[].class)
            .invoke(MethodHandles.lookup(), bytes, data, true, new MethodHandles.Lookup.ClassOption[0]);
    }
}
