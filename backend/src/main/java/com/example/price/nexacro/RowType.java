package com.example.price.nexacro;

/** Nexacro Dataset row states as carried in PlatformXML ({@code <Row type="...">}). */
public enum RowType {
    NORMAL, INSERT, UPDATE, DELETE;

    static RowType fromXml(String attr) {
        if (attr == null || attr.isEmpty()) return NORMAL;
        return switch (attr) {
            case "insert" -> INSERT;
            case "update" -> UPDATE;
            case "delete" -> DELETE;
            case "normal" -> NORMAL;
            default -> throw new PlatformXmlException("Unknown Row type: " + attr);
        };
    }

    String toXml() {
        return switch (this) {
            case INSERT -> "insert";
            case UPDATE -> "update";
            case DELETE -> "delete";
            case NORMAL -> null;
        };
    }
}
