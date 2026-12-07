package gg.aquatic.testimpact.seed.lookupfixture;

import java.lang.constant.ClassDesc;
import java.lang.invoke.MethodHandles;

public class ConstantDescResolution {
    public Object resolve(String name) throws ReflectiveOperationException {
        return ClassDesc.of(name).resolveConstantDesc(MethodHandles.lookup());
    }
}
