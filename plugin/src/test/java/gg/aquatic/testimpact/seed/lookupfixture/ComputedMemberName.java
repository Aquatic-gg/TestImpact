package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.reflect.Method;

public class ComputedMemberName {
    public Method find(Class<?> type, String name) throws NoSuchMethodException {
        return type.getMethod(name);
    }
}
