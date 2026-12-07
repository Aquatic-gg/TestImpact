package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.reflect.Method;

public class BranchedMemberName {
    public Method find(boolean plain) throws NoSuchMethodException {
        return Object.class.getMethod(plain ? "hashCode" : "toString");
    }
}
