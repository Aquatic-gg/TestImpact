package gg.aquatic.testimpact.seed.lookupfixture;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;

public class SubclassObjectInputRead {
    public static class PluginObjectInputStream extends ObjectInputStream {
        public PluginObjectInputStream(InputStream in) throws IOException {
            super(in);
        }
    }

    public Object read(PluginObjectInputStream input) throws Exception {
        return input.readObject();
    }
}
