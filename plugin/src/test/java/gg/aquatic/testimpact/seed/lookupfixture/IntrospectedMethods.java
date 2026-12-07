package gg.aquatic.testimpact.seed.lookupfixture;

import java.beans.Introspector;
import java.beans.MethodDescriptor;

public class IntrospectedMethods {
    public Object call(Class<?> type, String name) throws Throwable {
        for (MethodDescriptor descriptor : Introspector.getBeanInfo(type).getMethodDescriptors()) {
            if (descriptor.getName().equals(name)) return descriptor.getMethod().invoke(null);
        }
        return null;
    }
}
