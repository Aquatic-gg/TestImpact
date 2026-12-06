package lib;

public interface Greeting {
    String name();

    default String greet() {
        return "hello " + name();
    }
}
