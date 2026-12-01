package com.example.price.product;

/**
 * One submitted row, exactly as received (strings), so the server can validate format itself (BR-08).
 *
 * @param rowIndex index in the client's dataset (for error reporting)
 * @param productId product identifier
 * @param rawPrice submitted price text, may be null/empty/invalid
 * @param rawVersion version the client loaded, may be null/invalid
 */
public record PriceChange(int rowIndex, String productId, String rawPrice, String rawVersion) {
}
