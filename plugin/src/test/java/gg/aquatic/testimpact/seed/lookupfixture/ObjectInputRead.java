package gg.aquatic.testimpact.seed.lookupfixture;

import java.io.ObjectInput;

public class ObjectInputRead {
    public Object read(ObjectInput input) throws Exception {
        return input.readObject();
    }
}
