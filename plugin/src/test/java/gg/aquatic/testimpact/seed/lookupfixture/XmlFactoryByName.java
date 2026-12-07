package gg.aquatic.testimpact.seed.lookupfixture;

import javax.xml.transform.TransformerFactory;

public class XmlFactoryByName {
    public Object factory(String className, ClassLoader loader) {
        return TransformerFactory.newInstance(className, loader);
    }
}
