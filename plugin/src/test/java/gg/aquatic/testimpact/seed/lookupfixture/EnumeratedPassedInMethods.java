package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.reflect.Method;

public class EnumeratedPassedInMethods {
    public Object call(Class<?> type, String method, String name) throws Throwable {
        for (Method candidate : type.getDeclaredMethods()) {
            if (candidate.getName().equals(method)) return candidate.invoke(null, name);
        }
        return null;
    }
}
