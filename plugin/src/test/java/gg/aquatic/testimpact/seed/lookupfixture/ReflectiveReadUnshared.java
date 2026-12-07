package gg.aquatic.testimpact.seed.lookupfixture;

import java.io.ObjectInputStream;

public class ReflectiveReadUnshared {
    public Object read(Object stream) throws Throwable {
        return ObjectInputStream.class.getMethod("readUnshared").invoke(stream);
    }
}
