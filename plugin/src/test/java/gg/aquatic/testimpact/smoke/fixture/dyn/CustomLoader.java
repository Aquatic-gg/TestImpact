package gg.aquatic.testimpact.smoke.fixture.dyn;

public class CustomLoader extends ClassLoader {
    public Class<?> define(String name, byte[] bytes) {
        return defineClass(name, bytes, 0, bytes.length);
    }
}
