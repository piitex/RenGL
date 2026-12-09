package me.piitex.engine.performance;

import java.util.List;

/**
 * Frame times over a run of frames.
 *
 * @param frames           how many frames this covers; every other value is 0 (GPU: -1) when it is none
 * @param averageFps       frames per second over the whole run
 * @param onePercentLowFps the frame rate of the slowest 1% of the frames (at least one frame), which shows stutter the
 *                         average hides
 * @param averageFrameMs   mean frame time
 * @param p99FrameMs       99 of 100 frames took no longer than this
 * @param maxFrameMs       the longest frame
 * @param averageCpuMs     mean {@link FrameSample#cpuMs()}
 * @param averageGpuMs     mean {@link FrameSample#gpuMs()} of the frames that have it, or -1 when none has
 */
public record PerformanceSummary(int frames, double averageFps, double onePercentLowFps, double averageFrameMs,
                                 double p99FrameMs, double maxFrameMs, double averageCpuMs, double averageGpuMs) {

    public static PerformanceSummary of(List<FrameSample> samples) {
        int n = samples.size();
        if (n == 0) return new PerformanceSummary(0, 0, 0, 0, 0, 0, 0, -1);
        double[] times = new double[n];
        double frameTotal = 0, cpuTotal = 0, gpuTotal = 0;
        int gpuFrames = 0;
        for (int i = 0; i < n; i++) {
            FrameSample s = samples.get(i);
            times[i] = s.frameMs();
            frameTotal += s.frameMs();
            cpuTotal += s.cpuMs();
            if (s.hasGpuTime()) {
                gpuTotal += s.gpuMs();
                gpuFrames++;
            }
        }
        java.util.Arrays.sort(times);
        int slowest = Math.max(1, n / 100);
        double slowTotal = 0;
        for (int i = n - slowest; i < n; i++) slowTotal += times[i];
        double p99 = times[Math.max(0, (int) Math.ceil(n * 0.99) - 1)];
        return new PerformanceSummary(n,
                frameTotal > 0 ? n * 1000.0 / frameTotal : 0,
                slowTotal > 0 ? slowest * 1000.0 / slowTotal : 0,
                frameTotal / n, p99, times[n - 1], cpuTotal / n,
                gpuFrames > 0 ? gpuTotal / gpuFrames : -1);
    }
}
