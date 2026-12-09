package me.piitex.engine.performance;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the GPU timestamps of a frame's pieces of work into a {@link GpuTimer.Result}. Shared by the OpenGL and Vulkan
 * timers.
 */
public final class GpuTimestamps {

    /**
     * One piece of work and the GPU clock at its start and end, in the GPU's ticks.
     */
    public record Span(String name, long start, long end) {
    }

    private GpuTimestamps() {
    }

    /**
     * The frame's busy time and its sections. The busy time is the time covered by at least one span, so the gaps in
     * which the GPU waited for the CPU are left out and spans that overlap are not counted twice.
     *
     * @param nanosPerTick the length of one tick
     * @param validBits    how many bits of the GPU's clock count, up to 64; the clock wraps around beyond them
     */
    public static GpuTimer.Result resolve(long frame, List<Span> spans, double nanosPerTick, int validBits) {
        if (spans.isEmpty()) return new GpuTimer.Result(frame, 0, List.of());
        int shift = 64 - validBits;
        long base = spans.get(0).start();
        // Each span as {start, length} in ticks from the first one. Shifting up and back keeps the sign across a wrap.
        long[][] placed = new long[spans.size()][];
        Integer[] order = new Integer[spans.size()];
        for (int i = 0; i < placed.length; i++) {
            Span span = spans.get(i);
            long at = ((span.start() - base) << shift) >> shift;
            long length = Math.max(0, ((span.end() - span.start()) << shift) >> shift);
            placed[i] = new long[]{at, length};
            order[i] = i;
        }
        Arrays.sort(order, Comparator.comparingLong(i -> placed[i][0]));

        double msPerTick = nanosPerTick / 1_000_000.0;
        long busy = 0, from = placed[order[0]][0], to = from;
        Map<String, long[]> byName = new LinkedHashMap<>(); // {ticks, count}
        for (int i : order) {
            long at = placed[i][0], end = at + placed[i][1];
            if (at > to) {
                busy += to - from;
                from = at;
                to = end;
            } else {
                to = Math.max(to, end);
            }
            long[] total = byName.computeIfAbsent(spans.get(i).name(), k -> new long[2]);
            total[0] += placed[i][1];
            total[1]++;
        }
        busy += to - from;

        List<GpuSection> sections = new ArrayList<>(byName.size());
        byName.forEach((name, total) -> sections.add(new GpuSection(name, total[0] * msPerTick, (int) total[1])));
        return new GpuTimer.Result(frame, busy * msPerTick, List.copyOf(sections));
    }
}
