package gg.aquatic.testimpact.smoke.fixture.dyn;

import java.util.ServiceLoader;

public class ServiceMain {
    public int run() {
        int count = 0;
        for (Runnable ignored : ServiceLoader.load(Runnable.class)) {
            count++;
        }
        return count;
    }
}
