package gg.aquatic.testimpact.seed.lookupfixture;

public class MemberReflection {
    public int fields() {
        return Object.class.getDeclaredFields().length;
    }
}
