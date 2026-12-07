package gg.aquatic.testimpact.seed.lookupfixture;

public class ConcatMemberName {
    public Object load(String name) throws Throwable {
        return Class.class.getMethod("forNa".concat("me"), String.class).invoke(null, name);
    }
}
