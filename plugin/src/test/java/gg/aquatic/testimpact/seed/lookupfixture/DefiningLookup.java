package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.invoke.MethodHandles;

public class DefiningLookup {
    public Class<?> define(byte[] bytes) throws IllegalAccessException {
        return MethodHandles.lookup().defineClass(bytes);
    }
}
