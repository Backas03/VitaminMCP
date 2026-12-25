package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class TimingsTest {

    @Test
    void keepsEveryTimeInTheOrderTaken() {
        Map<String, Object> summary = Timings.summary(of(30, 10, 20));
        assertEquals(List.of(30L, 10L, 20L), summary.get("each"));
    }

    @Test
    void takesTheNearestRankForThePercentiles() {
        Map<String, Object> summary = Timings.summary(
                LongStream.rangeClosed(1, 20).mapToObj(Duration::ofMillis).toList());
        assertEquals(10L, summary.get("p50"));
        assertEquals(19L, summary.get("p95"));
        assertEquals(20L, summary.get("max"));
    }

    @Test
    void reportsOneTimeAsEveryPercentile() {
        Map<String, Object> summary = Timings.summary(of(7));
        assertEquals(List.of(7L, 7L, 7L), List.of(summary.get("p50"), summary.get("p95"), summary.get("max")));
    }

    @Test
    void reportsNoPercentileWithoutATime() {
        assertNull(Timings.summary(List.of()).get("p95"));
    }

    private static List<Duration> of(long... millis) {
        return LongStream.of(millis).mapToObj(Duration::ofMillis).toList();
    }
}
