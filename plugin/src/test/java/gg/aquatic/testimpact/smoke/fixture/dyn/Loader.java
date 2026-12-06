package gg.aquatic.testimpact.smoke.fixture.dyn;

public class Loader {
    public Class<?> load() throws ClassNotFoundException {
        return Class.forName(System.getProperty("smoke.module"));
    }
}
