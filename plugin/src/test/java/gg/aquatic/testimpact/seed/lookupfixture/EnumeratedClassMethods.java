package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.reflect.Method;

public class EnumeratedClassMethods {
    public Object load(String method, String name) throws Throwable {
        for (Method candidate : Class.class.getMethods()) {
            if (candidate.getName().equals(method)) return candidate.invoke(null, name);
        }
        return null;
    }
}
