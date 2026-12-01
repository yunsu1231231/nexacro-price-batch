package com.example.price.nexacro;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.OutputStream;
import java.util.Map;

/** Writes Nexacro N PlatformXML (ver 4000). Null values are omitted (no Col tag means null). */
public final class PlatformXmlWriter {

    public static final String NS = "http://www.nexacroplatform.com/platform/dataset";
    private static final XMLOutputFactory FACTORY = XMLOutputFactory.newFactory();

    public void write(NxData data, OutputStream out) {
        try {
            XMLStreamWriter w = FACTORY.createXMLStreamWriter(out, "UTF-8");
            w.writeStartDocument("UTF-8", "1.0");
            w.writeStartElement("Root");
            w.writeDefaultNamespace(NS);
            w.writeAttribute("ver", "4000");

            w.writeStartElement("Parameters");
            for (Map.Entry<String, String> p : data.parameters().entrySet()) {
                if (p.getValue() == null) continue;
                w.writeStartElement("Parameter");
                w.writeAttribute("id", p.getKey());
                w.writeCharacters(p.getValue());
                w.writeEndElement();
            }
            w.writeEndElement();

            for (NxDataset ds : data.datasets().values()) {
                writeDataset(w, ds);
            }
            w.writeEndElement();
            w.writeEndDocument();
            w.flush();
            w.close();
        } catch (XMLStreamException e) {
            throw new PlatformXmlException("Failed to write PlatformXML", e);
        }
    }

    private void writeDataset(XMLStreamWriter w, NxDataset ds) throws XMLStreamException {
        w.writeStartElement("Dataset");
        w.writeAttribute("id", ds.id());
        w.writeStartElement("ColumnInfo");
        for (NxColumn c : ds.columns()) {
            w.writeEmptyElement("Column");
            w.writeAttribute("id", c.id());
            w.writeAttribute("type", c.type());
            w.writeAttribute("size", String.valueOf(c.size()));
        }
        w.writeEndElement();
        w.writeStartElement("Rows");
        for (NxRow row : ds.rows()) {
            w.writeStartElement("Row");
            String t = row.type().toXml();
            if (t != null) w.writeAttribute("type", t);
            writeCols(w, ds, row.values());
            if (row.orgValues() != null) {
                w.writeStartElement("OrgRow");
                writeCols(w, ds, row.orgValues());
                w.writeEndElement();
            }
            w.writeEndElement();
        }
        w.writeEndElement();
        w.writeEndElement();
    }

    private void writeCols(XMLStreamWriter w, NxDataset ds, Map<String, String> values) throws XMLStreamException {
        for (NxColumn c : ds.columns()) {
            String v = values.get(c.id());
            if (v == null) continue;
            w.writeStartElement("Col");
            w.writeAttribute("id", c.id());
            w.writeCharacters(v);
            w.writeEndElement();
        }
    }
}
