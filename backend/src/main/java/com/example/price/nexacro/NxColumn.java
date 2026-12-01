package com.example.price.nexacro;

/** Column definition ({@code <Column id type size/>}). */
public record NxColumn(String id, String type, int size) {
    public static NxColumn string(String id, int size) { return new NxColumn(id, "STRING", size); }
    public static NxColumn bigdecimal(String id) { return new NxColumn(id, "BIGDECIMAL", 16); }
    public static NxColumn integer(String id) { return new NxColumn(id, "INT", 10); }
}
