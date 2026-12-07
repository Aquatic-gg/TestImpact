package gg.aquatic.testimpact.seed.lookupfixture;

public class ReflectiveLoadLibrary {
    public Object link(String name) throws Throwable {
        return System.class.getMethod("loadLibrary", String.class).invoke(null, name);
    }
}
