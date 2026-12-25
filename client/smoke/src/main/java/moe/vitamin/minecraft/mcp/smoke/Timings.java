package moe.vitamin.minecraft.mcp.smoke;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Timings {

    private Timings() {
    }

    static Map<String, Object> summary(List<Duration> took) {
        List<Long> each = took.stream().map(Duration::toMillis).toList();
        List<Long> sorted = each.stream().sorted().toList();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("each", each);
        summary.put("p50", percentile(sorted, 50));
        summary.put("p95", percentile(sorted, 95));
        summary.put("max", percentile(sorted, 100));
        return summary;
    }

    private static Long percentile(List<Long> sorted, int percent) {
        return sorted.isEmpty() ? null : sorted.get((percent * sorted.size() + 99) / 100 - 1);
    }
}
