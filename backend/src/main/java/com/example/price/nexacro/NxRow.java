package com.example.price.nexacro;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One Dataset row. A missing {@code <Col>} is represented as {@code null} (PlatformXML: "no Col tag = null"),
 * an empty {@code <Col></Col>} as "".
 */
public final class NxRow {
    private final RowType type;
    private final Map<String, String> values;
    private final Map<String, String> orgValues; // only for UPDATE rows that carried <OrgRow>

    public NxRow(RowType type, Map<String, String> values, Map<String, String> orgValues) {
        this.type = type;
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        this.orgValues = orgValues == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(orgValues));
    }

    public static NxRow normal(Map<String, String> values) { return new NxRow(RowType.NORMAL, values, null); }

    public RowType type() { return type; }
    public String get(String col) { return values.get(col); }
    public Map<String, String> values() { return values; }
    public Map<String, String> orgValues() { return orgValues; }
    public String getOrg(String col) { return orgValues == null ? null : orgValues.get(col); }
}
