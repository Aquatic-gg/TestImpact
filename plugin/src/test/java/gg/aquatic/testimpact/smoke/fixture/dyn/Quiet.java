package gg.aquatic.testimpact.smoke.fixture.dyn;

public class Quiet {
    public Class<?> load() throws ClassNotFoundException {
        return Class.forName(System.getProperty("smoke.quiet"));
    }
}
