package gg.aquatic.testimpact.seed.lookupfixture;

public class ConstantLoadClass {
    public Class<?> load(ClassLoader loader) throws ClassNotFoundException {
        return loader.loadClass("a.B");
    }
}
