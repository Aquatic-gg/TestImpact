package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class ConstantMemberLookups {
    public Object lookups() throws Throwable {
        Object.class.getMethod("toString");
        Object.class.getMethod("equals", Object.class);
        MethodHandle handle = MethodHandles.lookup().findVirtual(Object.class, "hashCode", MethodType.methodType(int.class));
        return handle;
    }
}
