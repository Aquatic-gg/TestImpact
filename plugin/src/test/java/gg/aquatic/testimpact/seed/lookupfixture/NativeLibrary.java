package gg.aquatic.testimpact.seed.lookupfixture;

public class NativeLibrary {
    public void link(String name, String path) {
        System.loadLibrary(name);
        Runtime.getRuntime().load(path);
    }
}
