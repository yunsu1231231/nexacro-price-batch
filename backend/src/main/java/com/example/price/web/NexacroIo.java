package com.example.price.web;

import com.example.price.nexacro.NxData;
import com.example.price.nexacro.PlatformXmlReader;
import com.example.price.nexacro.PlatformXmlWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Reads/writes PlatformXML over the servlet API. */
@Component
public class NexacroIo {

    public static final String CONTENT_TYPE = "text/xml; charset=UTF-8";

    private final PlatformXmlReader reader = new PlatformXmlReader();
    private final PlatformXmlWriter writer = new PlatformXmlWriter();

    /** Request as received: raw body length (uncompressed bytes on the wire after any decoding) + parsed data. */
    public record Incoming(int bodyBytes, NxData data) {
        /** Parameter from the XML body, falling back to the query string. */
        public String param(HttpServletRequest req, String id) {
            String v = data.param(id);
            return v != null ? v : req.getParameter(id);
        }
    }

    public Incoming read(HttpServletRequest req) throws IOException {
        byte[] body = req.getInputStream().readAllBytes();
        NxData data = body.length == 0 ? new NxData() : reader.read(new ByteArrayInputStream(body));
        return new Incoming(body.length, data);
    }

    public void write(HttpServletResponse res, NxData data) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(1024);
        writer.write(data, bos);
        res.setStatus(200);
        res.setContentType(CONTENT_TYPE);
        res.setContentLength(bos.size());
        bos.writeTo(res.getOutputStream());
    }
}
