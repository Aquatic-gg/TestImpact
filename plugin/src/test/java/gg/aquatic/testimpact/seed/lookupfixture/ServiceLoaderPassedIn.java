package gg.aquatic.testimpact.seed.lookupfixture;

import java.util.ServiceLoader;

public class ServiceLoaderPassedIn {
    public int count(ServiceLoader<Runnable> loader) {
        int found = 0;
        for (Runnable ignored : loader) {
            found++;
        }
        return found;
    }
}
