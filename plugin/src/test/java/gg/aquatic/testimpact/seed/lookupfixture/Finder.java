package gg.aquatic.testimpact.seed.lookupfixture;

public interface Finder {
    Class<?> find(String name) throws ClassNotFoundException;
}
