// recall-scenario: dynamic-package
package app;

public class Dispatcher {
    public String labelOf(String simple) throws Exception {
        Class<?> type = Class.forName("plug." + simple);
        Object instance = type.getDeclaredConstructor().newInstance();
        return (String) type.getMethod("label").invoke(instance);
    }
}
