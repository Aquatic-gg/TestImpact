package gg.aquatic.testimpact.smoke.fixture.dyn;

import java.lang.invoke.MethodHandles;

public class LookupMain {
    public Class<?> run(String name) throws ReflectiveOperationException {
        return MethodHandles.lookup().findClass(name);
    }
}
