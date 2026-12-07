package gg.aquatic.testimpact.seed.lookupfixture;

import java.beans.XMLDecoder;

public class ReflectiveReadObject {
    public Object read(Object decoder) throws Throwable {
        return XMLDecoder.class.getMethod("readObject").invoke(decoder);
    }
}
