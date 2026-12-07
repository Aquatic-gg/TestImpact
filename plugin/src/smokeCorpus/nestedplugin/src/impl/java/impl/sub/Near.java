package impl.sub;

/** Sits below the package of the member-reflecting class, which no class refers to. */
public final class Near {
    public String value() {
        return "near";
    }
}
