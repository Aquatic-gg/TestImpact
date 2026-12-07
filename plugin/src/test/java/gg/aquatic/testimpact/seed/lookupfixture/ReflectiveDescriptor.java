package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.invoke.MethodType;

public class ReflectiveDescriptor {
    public Object type(String descriptor, ClassLoader loader) throws Throwable {
        return MethodType.class.getMethod("fromMethodDescriptorString", String.class, ClassLoader.class).invoke(null, descriptor, loader);
    }
}
