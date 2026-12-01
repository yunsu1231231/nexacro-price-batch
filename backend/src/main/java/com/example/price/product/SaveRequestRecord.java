package com.example.price.product;

public record SaveRequestRecord(String requestId, String strategy, int updatedRows, String payloadHash) {
}
