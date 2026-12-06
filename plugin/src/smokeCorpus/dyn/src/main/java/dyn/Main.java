package dyn;

public final class Main {
    public String enable() throws ReflectiveOperationException {
        String pkg = System.getProperty("smoke.dyn.package", "dyn");
        Object loaded = Class.forName(pkg + ".Hidden").getDeclaredConstructor().newInstance();
        return "dyn:" + loaded;
    }
}
