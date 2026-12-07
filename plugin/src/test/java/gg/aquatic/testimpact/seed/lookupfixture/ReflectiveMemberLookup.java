package gg.aquatic.testimpact.seed.lookupfixture;

public class ReflectiveMemberLookup {
    public Object method(String name) throws Throwable {
        return Class.class.getMethod("getMethod", String.class, Class[].class).invoke(Class.class, name, new Class<?>[] {String.class});
    }
}
