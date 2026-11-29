// recall-scenario: folded-constant
package app;

import api.Limits;
import core.Defaults;

public class Limiter {
    public int apiLimit() {
        return Limits.MAX;
    }

    public String apiTag() {
        return Limits.TAG;
    }

    public int coreLimit() {
        return Defaults.LIMIT;
    }

    public String coreName() {
        return Defaults.NAME;
    }
}
