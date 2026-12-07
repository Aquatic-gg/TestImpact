package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.reflect.Method;

public class EnumeratedConstantMethods {
    public Object call(Object target, String name) throws Throwable {
        for (Method method : Object.class.getMethods()) {
            if (method.getName().equals(name)) return method.invoke(target);
        }
        return null;
    }
}
