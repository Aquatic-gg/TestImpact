package gg.aquatic.testimpact.seed.lookupfixture;

public class FormatMemberName {
    public Object load(String name) throws Throwable {
        return Class.class.getMethod(String.format("%sName", "for"), String.class).invoke(null, name);
    }
}
