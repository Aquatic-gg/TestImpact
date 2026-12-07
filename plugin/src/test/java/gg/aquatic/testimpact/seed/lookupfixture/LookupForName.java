package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class LookupForName {
    public Object load(String name) throws Throwable {
        MethodHandle handle = MethodHandles.lookup().findStatic(Class.class, "forName", MethodType.methodType(Class.class, String.class));
        return handle.invoke(name);
    }
}
