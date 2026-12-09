package me.piitex.engine.performance;

import java.util.List;

/**
 * What one frame of a window cost. See {@link me.piitex.engine.PerformanceMonitor}.
 *
 * @param frame   the frame's number, as {@link me.piitex.engine.Window#getFrameCount()} counts
 * @param frameMs from the start of this frame to the start of the next, waits for the display or the frame limiter
 *                included: what the player sees
 * @param cpuMs   how long the render thread worked on the frame, not counting waits for the display or the frame
 *                limiter. With several windows it is the work for all of them
 * @param gpuMs   how long the GPU was busy with this window's frame, or -1 when it was not measured
 * @param sections where that GPU time went, in the order the work first ran
 */
public record FrameSample(long frame, double frameMs, double cpuMs, double gpuMs, List<GpuSection> sections) {

    public FrameSample {
        sections = List.copyOf(sections);
    }

    public boolean hasGpuTime() {
        return gpuMs >= 0;
    }

    /**
     * The milliseconds of the section of this name, or 0 when the frame had none.
     */
    public double gpuMs(String section) {
        for (GpuSection s : sections) {
            if (s.name().equals(section)) return s.ms();
        }
        return 0;
    }
}
