package gg.aquatic.testimpact.seed.lookupfixture;

public class ComputedForName {
    public Class<?> load(String name) throws ClassNotFoundException {
        return Class.forName(name);
    }
}
