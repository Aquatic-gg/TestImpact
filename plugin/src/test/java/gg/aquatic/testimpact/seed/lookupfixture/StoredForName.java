package gg.aquatic.testimpact.seed.lookupfixture;

public class StoredForName {
    public Class<?> load(boolean first) throws ClassNotFoundException {
        String name = "a.B";
        if (first) {
            name = System.getProperty("x");
        }
        return Class.forName(name);
    }
}
