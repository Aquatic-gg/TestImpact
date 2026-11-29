package app;

import api.ShoutContract;

class AppShoutTest extends ShoutContract {
    @Override
    protected String shout(String value) {
        return value.toUpperCase() + "!";
    }
}
