package com.example.price.nexacro;

import java.util.ArrayList;
import java.util.List;

public final class NxDataset {
    private final String id;
    private final List<NxColumn> columns = new ArrayList<>();
    private final List<NxRow> rows = new ArrayList<>();

    public NxDataset(String id) { this.id = id; }

    public NxDataset column(NxColumn c) { columns.add(c); return this; }
    public NxDataset row(NxRow r) { rows.add(r); return this; }

    public String id() { return id; }
    public List<NxColumn> columns() { return columns; }
    public List<NxRow> rows() { return rows; }
}
