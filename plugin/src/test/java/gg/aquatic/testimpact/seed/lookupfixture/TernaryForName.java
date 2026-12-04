package gg.aquatic.testimpact.seed.lookupfixture;

public class TernaryForName {
    public Class<?> load(boolean first, String other) throws ClassNotFoundException {
        return Class.forName(first ? other : "a.B");
    }
}
