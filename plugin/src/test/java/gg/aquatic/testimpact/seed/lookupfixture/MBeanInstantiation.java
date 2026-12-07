package gg.aquatic.testimpact.seed.lookupfixture;

import javax.management.MBeanServer;

public class MBeanInstantiation {
    public Object create(MBeanServer server, String className) throws Exception {
        return server.instantiate(className);
    }
}
