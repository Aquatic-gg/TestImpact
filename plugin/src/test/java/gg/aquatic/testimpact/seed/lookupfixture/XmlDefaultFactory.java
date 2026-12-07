package gg.aquatic.testimpact.seed.lookupfixture;

import javax.xml.parsers.DocumentBuilderFactory;

public class XmlDefaultFactory {
    public Object factory() {
        return DocumentBuilderFactory.newInstance();
    }
}
