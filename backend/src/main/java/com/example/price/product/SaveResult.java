package com.example.price.product;

/**
 * @param outcome  APPLIED, NO_CHANGE or ALREADY_APPLIED (idempotent replay)
 * @param received rows received in the request
 * @param changed  rows whose price differs from the DB (the update targets)
 * @param updated  rows actually updated (sum of affected-row counts)
 */
public record SaveResult(Outcome outcome, int received, int changed, int updated) {

    public enum Outcome { APPLIED, NO_CHANGE, ALREADY_APPLIED }

    public int skipped() { return received - changed; }
}
