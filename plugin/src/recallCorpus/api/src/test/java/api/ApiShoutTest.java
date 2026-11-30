package api;

class ApiShoutTest extends ShoutContract {
    @Override
    protected String shout(String value) {
        return value.toUpperCase() + "!";
    }
}
