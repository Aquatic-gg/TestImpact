package gg.aquatic.testimpact.seed.lookupfixture;

public class ConcatForName {
    public Class<?> load(String name) throws ClassNotFoundException {
        return Class.forName("a." + name);
    }
}
