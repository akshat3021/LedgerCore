package com.akshat.ledgercore.integration;

import org.junit.jupiter.api.Test;
import java.util.stream.LongStream;
import static org.junit.jupiter.api.Assertions.*;

class BenchmarkMetricsTest {
    @Test void nearestRankAndThroughput() {
        long[] times=LongStream.rangeClosed(1,100).map(n->(101-n)*1_000_000).toArray();
        var result=BenchmarkMetrics.calculate(times,2_000_000_000L,50);
        assertEquals(50,result.requestsPerSecond());
        assertEquals(25,result.commitsPerSecond());
        assertEquals(50,result.p50Ms());
        assertEquals(95,result.p95Ms());
        assertEquals(99,result.p99Ms());
        assertEquals(100,result.maxMs());
        assertEquals(100_000_000,times[0]);
    }
    @Test void replayThroughputDoesNotCountAllResponsesAsCommits() {
        var result=BenchmarkMetrics.calculate(new long[]{1000,2000,3000,4000},1_000_000_000,1);
        assertEquals(4,result.requestsPerSecond());
        assertEquals(1,result.commitsPerSecond());
        assertEquals(.002,result.p50Ms(),1e-12);
        assertEquals(.004,result.p99Ms(),1e-12);
    }
    @Test void invalidMeasurementsAreRejected() {
        assertThrows(IllegalArgumentException.class,()->BenchmarkMetrics.calculate(new long[0],1,0));
        assertThrows(IllegalArgumentException.class,()->BenchmarkMetrics.calculate(new long[]{1},0,1));
        assertThrows(IllegalArgumentException.class,()->BenchmarkMetrics.calculate(new long[]{1},1,2));
        assertThrows(IllegalArgumentException.class,()->BenchmarkMetrics.calculate(new long[]{-1},1,0));
    }
}
