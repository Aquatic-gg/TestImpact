// recall-scenario: test-fixture
package api;

public class FakeGreeter implements Greeter {
    @Override
    public String greet(String name) {
        return "hi " + name;
    }
}
