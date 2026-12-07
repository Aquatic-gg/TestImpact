package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.reflect.Method;

public class ArrayArgumentMemberName {
    public Method find(Class<?>[] types) throws NoSuchMethodException {
        return Object.class.getMethod("equals", types[0]);
    }
}
