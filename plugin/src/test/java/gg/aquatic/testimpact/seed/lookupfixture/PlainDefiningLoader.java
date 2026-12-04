package gg.aquatic.testimpact.seed.lookupfixture;

public class PlainDefiningLoader extends ClassLoader {
    public Class<?> define(byte[] bytes) {
        return defineClass(null, bytes, 0, bytes.length);
    }
}
