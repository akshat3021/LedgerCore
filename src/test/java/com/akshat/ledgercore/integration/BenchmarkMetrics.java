package com.akshat.ledgercore.integration;

import java.util.Arrays;

/** Closed-loop service-call timings, not financial arithmetic. */
record BenchmarkMetrics(double elapsedSeconds, double requestsPerSecond,
                        double commitsPerSecond, double p50Ms, double p95Ms,
                        double p99Ms, double maxMs) {
    static BenchmarkMetrics calculate(long[] nanos, long elapsedNanos, long commits) {
        if (nanos.length == 0 || elapsedNanos <= 0 || commits < 0 || commits > nanos.length
                || Arrays.stream(nanos).anyMatch(n -> n < 0)) {
            throw new IllegalArgumentException("Invalid workload measurements");
        }
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        double seconds = elapsedNanos / 1_000_000_000.0;
        return new BenchmarkMetrics(seconds, nanos.length / seconds, commits / seconds,
                percentile(sorted, 50), percentile(sorted, 95), percentile(sorted, 99),
                sorted[sorted.length - 1] / 1_000_000.0);
    }

    private static double percentile(long[] sorted, int percent) {
        int index = (int) (((long) sorted.length * percent + 99) / 100) - 1;
        return sorted[index] / 1_000_000.0;
    }
}
