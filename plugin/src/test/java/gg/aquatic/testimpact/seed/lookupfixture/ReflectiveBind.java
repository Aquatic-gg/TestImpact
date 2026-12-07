package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class ReflectiveBind {
    public Object load(ClassLoader loader, String method, String name) throws Throwable {
        Object bound = MethodHandles.Lookup.class.getMethod("bind", Object.class, String.class, MethodType.class)
            .invoke(MethodHandles.lookup(), loader, method, MethodType.methodType(Class.class, String.class));
        return ((MethodHandle) bound).invokeWithArguments(name);
    }
}
