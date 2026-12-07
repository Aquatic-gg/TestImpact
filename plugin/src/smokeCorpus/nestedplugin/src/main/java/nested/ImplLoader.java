package nested;

import java.net.URL;
import java.net.URLClassLoader;
import java.util.function.Consumer;

/** Loads the nested implementation jar below the plugin's own loader and reports each class it defines. */
public final class ImplLoader extends URLClassLoader {
    private final Consumer<String> onLoad;

    public ImplLoader(URL jar, ClassLoader parent, Consumer<String> onLoad) {
        super(new URL[] {jar}, parent);
        this.onLoad = onLoad;
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        Class<?> found = super.findClass(name);
        onLoad.accept(name);
        return found;
    }
}
