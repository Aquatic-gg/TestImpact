package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class ComputedLookupName {
    public MethodHandle find(String name) throws Throwable {
        return MethodHandles.lookup().findStatic(Class.class, name, MethodType.methodType(Class.class, String.class));
    }
}
