package gg.aquatic.testimpact.seed.lookupfixture;

import java.util.ServiceLoader;

public class ServiceLoaderComputed {
    public ServiceLoader<?> load(Class<?> type) {
        return ServiceLoader.load(type);
    }
}
