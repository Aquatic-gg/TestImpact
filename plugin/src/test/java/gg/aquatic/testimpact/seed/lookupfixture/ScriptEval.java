package gg.aquatic.testimpact.seed.lookupfixture;

import javax.script.ScriptEngine;

public class ScriptEval {
    public Object run(ScriptEngine engine, String script) throws Exception {
        return engine.eval(script);
    }
}
