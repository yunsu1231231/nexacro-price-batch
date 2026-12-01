package com.example.price.web;

import com.example.price.nexacro.NxColumn;
import com.example.price.nexacro.NxData;
import com.example.price.nexacro.NxDataset;
import com.example.price.nexacro.NxRow;
import com.example.price.nexacro.PlatformXmlReader;
import com.example.price.nexacro.PlatformXmlWriter;
import com.example.price.nexacro.RowType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builds request bodies the way a Nexacro transaction would serialize ds_product. */
final class NxRequests {

    private NxRequests() {}

    static NxDataset input() {
        return ProductController.productColumns(new NxDataset("input"));
    }

    /** A row as Nexacro sends it: UPDATE rows carry the loaded values in OrgRow. */
    static NxRow row(RowType type, String id, long orgPrice, String price, int version) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("productId", id);
        v.put("productName", "name-" + id);
        v.put("category", "cat");
        v.put("orgPrice", Long.toString(orgPrice));
        if (price != null) v.put("price", price);
        v.put("version", Integer.toString(version));
        if (type != RowType.UPDATE) return new NxRow(type, v, null);
        Map<String, String> org = new LinkedHashMap<>(v);
        org.put("price", Long.toString(orgPrice));
        return new NxRow(type, v, org);
    }

    static byte[] body(NxDataset ds, Map<String, String> params) {
        NxData d = new NxData();
        params.forEach(d::param);
        if (ds != null) d.dataset(ds);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new PlatformXmlWriter().write(d, bos);
        return bos.toByteArray();
    }

    static NxData parse(byte[] xml) {
        return new PlatformXmlReader().read(new ByteArrayInputStream(xml));
    }

    static NxColumn col(String id) { return NxColumn.string(id, 20); }
}
