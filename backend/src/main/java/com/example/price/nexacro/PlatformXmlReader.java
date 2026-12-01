package com.example.price.nexacro;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Streaming parser for Nexacro N PlatformXML (Dataset XML Format, ver 4000).
 * See docs/adr/001-platformxml-codec.md. DTDs and external entities are disabled (XXE).
 * Elements are matched by local name, so both default-namespace and unqualified documents parse.
 */
public final class PlatformXmlReader {

    private static final XMLInputFactory FACTORY = createFactory();

    private static XMLInputFactory createFactory() {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        return f;
    }

    public NxData read(InputStream in) {
        try {
            XMLStreamReader r = FACTORY.createXMLStreamReader(in, "UTF-8");
            try {
                return readRoot(r);
            } finally {
                r.close();
            }
        } catch (XMLStreamException e) {
            throw new PlatformXmlException("Malformed PlatformXML: " + e.getMessage(), e);
        }
    }

    private NxData readRoot(XMLStreamReader r) throws XMLStreamException {
        NxData data = new NxData();
        if (r.nextTag() != XMLStreamConstants.START_ELEMENT || !"Root".equals(r.getLocalName())) {
            throw new PlatformXmlException("Root element expected");
        }
        while (r.nextTag() == XMLStreamConstants.START_ELEMENT) {
            switch (r.getLocalName()) {
                case "Parameters" -> readParameters(r, data);
                case "Dataset" -> data.dataset(readDataset(r));
                default -> skip(r);
            }
        }
        return data;
    }

    private void readParameters(XMLStreamReader r, NxData data) throws XMLStreamException {
        while (r.nextTag() == XMLStreamConstants.START_ELEMENT) {
            expect(r, "Parameter");
            String id = r.getAttributeValue(null, "id");
            data.param(id, r.getElementText());
        }
    }

    private NxDataset readDataset(XMLStreamReader r) throws XMLStreamException {
        NxDataset ds = new NxDataset(r.getAttributeValue(null, "id"));
        while (r.nextTag() == XMLStreamConstants.START_ELEMENT) {
            switch (r.getLocalName()) {
                case "ColumnInfo" -> readColumnInfo(r, ds);
                case "Rows" -> readRows(r, ds);
                default -> skip(r);
            }
        }
        return ds;
    }

    private void readColumnInfo(XMLStreamReader r, NxDataset ds) throws XMLStreamException {
        while (r.nextTag() == XMLStreamConstants.START_ELEMENT) {
            String name = r.getLocalName();
            if ("Column".equals(name) || "ConstColumn".equals(name)) {
                String size = r.getAttributeValue(null, "size");
                ds.column(new NxColumn(r.getAttributeValue(null, "id"),
                        r.getAttributeValue(null, "type"),
                        size == null || size.isEmpty() ? 0 : Integer.parseInt(size)));
            }
            skip(r);
        }
    }

    private void readRows(XMLStreamReader r, NxDataset ds) throws XMLStreamException {
        while (r.nextTag() == XMLStreamConstants.START_ELEMENT) {
            expect(r, "Row");
            RowType type = RowType.fromXml(r.getAttributeValue(null, "type"));
            Map<String, String> values = new LinkedHashMap<>();
            Map<String, String> org = null;
            while (r.nextTag() == XMLStreamConstants.START_ELEMENT) {
                if ("Col".equals(r.getLocalName())) {
                    values.put(r.getAttributeValue(null, "id"), r.getElementText());
                } else if ("OrgRow".equals(r.getLocalName())) {
                    org = new LinkedHashMap<>();
                    while (r.nextTag() == XMLStreamConstants.START_ELEMENT) {
                        expect(r, "Col");
                        org.put(r.getAttributeValue(null, "id"), r.getElementText());
                    }
                } else {
                    skip(r);
                }
            }
            ds.row(new NxRow(type, values, org));
        }
    }

    private static void expect(XMLStreamReader r, String name) {
        if (!name.equals(r.getLocalName())) {
            throw new PlatformXmlException("Expected <" + name + "> but got <" + r.getLocalName() + ">");
        }
    }

    /** Skips the current element including its children; leaves the reader on its END_ELEMENT. */
    private static void skip(XMLStreamReader r) throws XMLStreamException {
        int depth = 1;
        while (depth > 0) {
            int ev = r.next();
            if (ev == XMLStreamConstants.START_ELEMENT) depth++;
            else if (ev == XMLStreamConstants.END_ELEMENT) depth--;
        }
    }
}
