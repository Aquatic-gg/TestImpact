package gg.aquatic.testimpact.smoke.fixture.dyn;

public class DriverMain {
    private static final String DRIVER = "gg.aquatic.testimpact.smoke.fixture.drv.DataSource";

    private ClassLoader loader() {
        return DriverMain.class.getClassLoader();
    }

    public Object run() throws ReflectiveOperationException {
        return Class.forName(DRIVER, true, loader()).getDeclaredConstructor().newInstance();
    }
}
