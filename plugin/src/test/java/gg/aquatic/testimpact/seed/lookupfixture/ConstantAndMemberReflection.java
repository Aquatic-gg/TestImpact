package gg.aquatic.testimpact.seed.lookupfixture;

public class ConstantAndMemberReflection {
    public int fields() throws ClassNotFoundException {
        return Class.forName("a.B").getDeclaredFields().length;
    }
}
