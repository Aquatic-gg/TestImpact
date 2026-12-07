package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.reflect.Method;

public class EnumeratedDeserializerMethods {
    public Object call(String name, Object target) throws Throwable {
        for (Method method : SubclassObjectInputRead.PluginObjectInputStream.class.getMethods()) {
            if (method.getName().equals(name)) return method.invoke(target);
        }
        return null;
    }
}
