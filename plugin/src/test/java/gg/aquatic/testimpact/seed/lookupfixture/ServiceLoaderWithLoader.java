package gg.aquatic.testimpact.seed.lookupfixture;

import java.util.ServiceLoader;

public class ServiceLoaderWithLoader {
    public ServiceLoader<Runnable> load() {
        return ServiceLoader.load(Runnable.class, Thread.currentThread().getContextClassLoader());
    }
}
