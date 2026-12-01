package gg.aquatic.testimpact.seed.concatfixture;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

public final class JavaConcat {
    public String path(String kind) {
        return "api/" + kind + ".properties";
    }

    public String dotted(String kind) {
        return "gg.aquatic.fixture." + kind;
    }

    public String stem(String extension) {
        return "limits" + extension;
    }

    public String formatted(String kind) {
        return String.format("schema/%s.json", kind);
    }

    public String glob() {
        return "schema/*.json";
    }

    public String message() {
        return "cannot read conf/app.yml or quotas.yml, giving up";
    }

    @Location("fixture/features")
    public void annotated() {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Location {
        String value();
    }
}
