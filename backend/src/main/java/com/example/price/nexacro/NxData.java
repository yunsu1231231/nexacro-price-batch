package com.example.price.nexacro;

import java.util.LinkedHashMap;
import java.util.Map;

/** A PlatformXML document: Parameters + Datasets. */
public final class NxData {
    public static final String ERROR_CODE = "ErrorCode";
    public static final String ERROR_MSG = "ErrorMsg";

    private final Map<String, String> parameters = new LinkedHashMap<>();
    private final Map<String, NxDataset> datasets = new LinkedHashMap<>();

    public NxData param(String id, Object value) { parameters.put(id, value == null ? null : String.valueOf(value)); return this; }
    public NxData dataset(NxDataset ds) { datasets.put(ds.id(), ds); return this; }

    public String param(String id) { return parameters.get(id); }
    public NxDataset dataset(String id) { return datasets.get(id); }
    public Map<String, String> parameters() { return parameters; }
    public Map<String, NxDataset> datasets() { return datasets; }
}
