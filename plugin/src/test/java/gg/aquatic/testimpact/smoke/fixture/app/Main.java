package gg.aquatic.testimpact.smoke.fixture.app;

public class Main {
    public String run() {
        return new Impl().name() + Service.describe();
    }
}
