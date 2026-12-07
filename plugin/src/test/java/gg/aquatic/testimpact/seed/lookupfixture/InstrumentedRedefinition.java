package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.instrument.Instrumentation;
import java.util.jar.JarFile;

public class InstrumentedRedefinition {
    public void extend(Instrumentation instrumentation, JarFile jar) {
        instrumentation.appendToSystemClassLoaderSearch(jar);
    }
}
