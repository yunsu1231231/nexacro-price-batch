package com.example.price.support;

/**
 * Per-thread SQL execution counters, filled by {@link SqlCountingInterceptor}. A request runs on one thread,
 * so the controller resets at the start and reads at the end of each request.
 */
public final class SqlStats {

    private static final ThreadLocal<int[]> COUNTS = ThreadLocal.withInitial(() -> new int[3]);
    private static final int SELECT = 0, UPDATE = 1, INSERT = 2;

    private SqlStats() {}

    public static void reset() { int[] c = COUNTS.get(); c[0] = c[1] = c[2] = 0; }
    static void select() { COUNTS.get()[SELECT]++; }
    static void update() { COUNTS.get()[UPDATE]++; }
    static void insert() { COUNTS.get()[INSERT]++; }

    public static int selects() { return COUNTS.get()[SELECT]; }
    public static int updates() { return COUNTS.get()[UPDATE]; }
    public static int inserts() { return COUNTS.get()[INSERT]; }
}
