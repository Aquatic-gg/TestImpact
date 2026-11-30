package gg.aquatic.testimpact.seed.concatfixture;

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
}
