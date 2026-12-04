package gg.aquatic.testimpact.seed.lookupfixture;

public class ConstantLoaderForName {
    public Class<?> viaContext() throws ClassNotFoundException {
        return Class.forName("a.B", true, Thread.currentThread().getContextClassLoader());
    }

    public Class<?> viaOwn() throws ClassNotFoundException {
        return Class.forName("a.B", false, ConstantLoaderForName.class.getClassLoader());
    }

    public Class<?> viaLoader(ClassLoader loader) throws ClassNotFoundException {
        return Class.forName("a.B", true, loader);
    }
}
