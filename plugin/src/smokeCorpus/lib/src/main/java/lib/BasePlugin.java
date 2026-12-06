package lib;

public abstract class BasePlugin {
    protected String label() {
        return "base";
    }

    protected abstract String onEnable();

    public final String enable() {
        return label() + ":" + onEnable();
    }
}
