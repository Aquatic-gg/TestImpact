package gg.aquatic.testimpact.seed.lookupfixture;

import java.beans.Beans;
import java.beans.Statement;

public class BeanStatement {
    public Object run(Object target, String method, ClassLoader loader, String bean) throws Exception {
        new Statement(target, method, new Object[0]).execute();
        return Beans.instantiate(loader, bean);
    }
}
