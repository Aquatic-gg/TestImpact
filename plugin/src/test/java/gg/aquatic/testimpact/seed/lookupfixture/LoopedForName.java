package gg.aquatic.testimpact.seed.lookupfixture;

public class LoopedForName {
    public void loadAll(String[] names) throws ClassNotFoundException {
        for (String name : names) {
            Class.forName(name);
        }
        Class.forName("a.B");
    }
}
