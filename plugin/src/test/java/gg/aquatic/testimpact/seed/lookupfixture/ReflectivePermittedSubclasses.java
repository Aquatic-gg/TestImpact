package gg.aquatic.testimpact.seed.lookupfixture;

public class ReflectivePermittedSubclasses {
    public Object subclasses(Class<?> type) throws Throwable {
        return Class.class.getMethod("getPermittedSubclasses").invoke(type);
    }
}
