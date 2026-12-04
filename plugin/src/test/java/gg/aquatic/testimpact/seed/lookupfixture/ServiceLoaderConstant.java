package gg.aquatic.testimpact.seed.lookupfixture;

import java.util.ServiceLoader;

public class ServiceLoaderConstant {
    public int count() {
        int found = 0;
        for (Runnable ignored : ServiceLoader.load(Runnable.class)) {
            found++;
        }
        return found;
    }
}
