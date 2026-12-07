package impl;

import java.lang.reflect.Method;

/** Reads the members of {@link Entry} and loads no class by name. */
final class Reflect {
    private Reflect() {
    }

    static boolean declares(String name) {
        for (Method method : Entry.class.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }
}
