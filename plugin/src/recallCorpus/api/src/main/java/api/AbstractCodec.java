// recall-scenario: template-method
package api;

public abstract class AbstractCodec {
    protected abstract String hook(String value);

    public String encode(String value) {
        if (value.isEmpty()) {
            return "";
        }
        return "[" + hook(value) + "]";
    }

    public boolean accepts(String value) {
        return !value.isEmpty();
    }
}
