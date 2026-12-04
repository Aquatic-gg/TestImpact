package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.invoke.MethodHandles;

public class ConstantLookupFindClass {
    public Class<?> load() throws ReflectiveOperationException {
        return MethodHandles.lookup().findClass("a.B");
    }
}
