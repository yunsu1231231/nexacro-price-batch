package com.example.price.product;

/** Save strategies compared in SPEC §4.1. */
public enum Strategy {
    /** Baseline A: one HTTP request + independent commit per modified product. */
    SINGLE,
    /** Baseline B: every loaded row is sent; the server identifies changes. One transaction. */
    ALL,
    /** Improved: only rows Nexacro marked as updated are sent. One transaction. */
    CHANGED
}
