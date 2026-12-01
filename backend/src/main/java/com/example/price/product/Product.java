package com.example.price.product;

public record Product(String productId, String productName, String category, long price, int version) {
}
