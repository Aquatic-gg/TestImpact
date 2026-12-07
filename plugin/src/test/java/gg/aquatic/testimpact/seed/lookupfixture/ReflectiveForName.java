package gg.aquatic.testimpact.seed.lookupfixture;

public class ReflectiveForName {
    public Object load(String name) throws Throwable {
        return Class.class.getMethod("forName", String.class).invoke(null, name);
    }
}
