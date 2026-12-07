package gg.aquatic.testimpact.seed.lookupfixture;

public class ReflectiveEnumeration {
    public Object methods() throws Throwable {
        return Class.class.getMethod("getMethods").invoke(Class.class);
    }
}
