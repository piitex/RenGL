package me.piitex.engine.performance;

import java.util.List;

/**
 * How a renderer measures its GPU work for {@link me.piitex.engine.PerformanceMonitor}. Applications don't call this;
 * they read the monitor. Render thread only.
 * <p>
 * The GPU finishes a frame after the CPU has moved on, so results arrive a few frames late.
 */
public interface GpuTimer {

    /**
     * The timings of one frame.
     */
    record Result(long frame, double gpuMs, List<GpuSection> sections) {
    }

    /**
     * Whether this GPU and driver can time their work.
     */
    boolean isSupported();

    /**
     * Called before a frame is begun: its number, and whether to time it.
     */
    void frame(long frame, boolean enabled);

    /**
     * How long the CPU stood waiting for the GPU inside the current frame's drawing, which is left out of its CPU time.
     */
    default long waitNanos() {
        return 0;
    }

    /**
     * The frames whose timings have arrived since the last call, oldest first.
     */
    List<Result> drain();

    /**
     * The video memory in use, or null when the driver doesn't say.
     */
    GpuMemory memory();
}
