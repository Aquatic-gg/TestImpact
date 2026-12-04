package gg.aquatic.testimpact.seed.lookupfixture;

public class MethodRefForName {
    public Finder finder() {
        return Class::forName;
    }
}
