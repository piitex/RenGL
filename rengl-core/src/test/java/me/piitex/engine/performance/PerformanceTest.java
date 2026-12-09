package me.piitex.engine.performance;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PerformanceTest {
    private static final double MS = 1_000_000; // ticks of 1 ns

    private static GpuTimestamps.Span span(String name, double fromMs, double toMs) {
        return new GpuTimestamps.Span(name, (long) (fromMs * MS), (long) (toMs * MS));
    }

    @Test
    void gapsAreNotBusyTimeAndOverlapsCountOnce() {
        GpuTimer.Result result = GpuTimestamps.resolve(7, List.of(span("UI", 10, 12), span("Scene", 1, 4), span("Scene", 3, 5)), 1, 64);

        assertEquals(7, result.frame());
        assertEquals(6, result.gpuMs(), 1e-9); // 1..5 and 10..12
        assertEquals(List.of(new GpuSection("Scene", 5, 2), new GpuSection("UI", 2, 1)), result.sections());
    }

    @Test
    void aClockThatWrapsAroundStillMeasures() {
        long top = 1L << 36;
        GpuTimer.Result result = GpuTimestamps.resolve(1, List.of(new GpuTimestamps.Span("Scene", top - 500_000, 500_000)), 1, 36);

        assertEquals(1, result.gpuMs(), 1e-9);
    }

    @Test
    void summaryShowsTheSlowFramesTheAverageHides() {
        List<FrameSample> samples = new ArrayList<>();
        for (int i = 0; i < 199; i++) samples.add(new FrameSample(i, 10, 2, 4, List.of()));
        samples.add(new FrameSample(199, 50, 2, -1, List.of()));

        PerformanceSummary summary = PerformanceSummary.of(samples);

        assertEquals(200, summary.frames());
        assertEquals(10.2, summary.averageFrameMs(), 1e-9);
        assertEquals(10, summary.p99FrameMs(), 1e-9);
        assertEquals(50, summary.maxFrameMs(), 1e-9);
        assertEquals(1000.0 / 30, summary.onePercentLowFps(), 1e-9); // the two slowest: 50 and 10
        assertEquals(4, summary.averageGpuMs(), 1e-9); // the frame without a GPU time is left out
    }

    @Test
    void summaryOfNothing() {
        assertEquals(new PerformanceSummary(0, 0, 0, 0, 0, 0, 0, -1), PerformanceSummary.of(List.of()));
    }
}
