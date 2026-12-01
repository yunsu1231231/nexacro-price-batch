package com.example.price.product;

public record ValidationError(int rowIndex, String productId, String code, String message) {

    public static final String REQUIRED = "REQUIRED";
    public static final String NOT_POSITIVE_INTEGER = "NOT_POSITIVE_INTEGER";
    public static final String OUT_OF_RANGE = "OUT_OF_RANGE";
    public static final String DUPLICATE_ID = "DUPLICATE_ID";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String MISSING_ID = "MISSING_ID";
    public static final String MISSING_VERSION = "MISSING_VERSION";
    public static final String UNSUPPORTED_ROW_TYPE = "UNSUPPORTED_ROW_TYPE";
}
