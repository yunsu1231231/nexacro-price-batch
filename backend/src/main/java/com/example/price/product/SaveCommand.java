package com.example.price.product;

import java.util.List;

/**
 * @param strategy      which strategy produced this request (recorded, does not change server logic)
 * @param requestId     client-generated idempotency key; null disables idempotency handling
 * @param rows          submitted rows
 * @param failAtUpdate  fault injection: fail right after this update ordinal (dev/test only)
 * @param ordinalOffset ordinal of the first update in this request; Baseline A passes its row sequence
 *                      so "the 5th save" means the same thing for every strategy
 */
public record SaveCommand(Strategy strategy, String requestId, List<PriceChange> rows,
                          Integer failAtUpdate, int ordinalOffset) {
}
