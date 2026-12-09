package me.piitex.engine;

import me.piitex.engine.performance.FrameSample;
import me.piitex.engine.performance.GpuMemory;
import me.piitex.engine.performance.GpuTimer;
import me.piitex.engine.performance.PerformanceSummary;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Measures what a window's frames cost on the CPU and the GPU, for an application to read: a frame rate overlay, a
 * benchmark, or settings that lower the quality when the GPU can't keep up. Get it with
 * {@link Window#getPerformanceMonitor()}. It is off until asked for:
 * <pre>{@code
 * PerformanceMonitor monitor = window.getPerformanceMonitor();
 * monitor.setEnabled(true);
 * // later, as often as you like
 * FrameSample frame = monitor.getLatest();
 * PerformanceSummary recent = monitor.getSummary(120);
 * }</pre>
 * GPU times come from timestamps the GPU writes itself, on OpenGL 3.3 and Vulkan. A Metal window measures the frame and
 * CPU times only. The GPU finishes a frame after the CPU has gone on to the next, so a sample shows up a few frames
 * after the frame it describes.
 * <p>
 * Safe to read and switch from any thread.
 */
public final class PerformanceMonitor {
    private static final int DEFAULT_HISTORY = 600;
    /** A frame whose GPU time has not arrived after this many more frames is published without it. */
    private static final int GPU_PATIENCE = 8;
    private static final long MEMORY_INTERVAL_NANOS = 500_000_000L;

    private static final class Pending {
        final long frame;
        double frameMs = -1, cpuMs = -1;
        GpuTimer.Result gpu;

        Pending(long frame) {
            this.frame = frame;
        }
    }

    private volatile boolean enabled;
    private volatile boolean gpuSupported;
    private volatile FrameSample latest;
    private volatile GpuMemory memory;

    // Guarded by history
    private final ArrayDeque<FrameSample> history = new ArrayDeque<>();
    private int historySize = DEFAULT_HISTORY;

    // Render thread
    private final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private long memoryReadAt;

    PerformanceMonitor() {
    }

    /**
     * Starts or stops measuring. Stopping keeps what was measured.
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Whether this window's GPU work can be timed. False until the first measured frame, and for good on Metal.
     */
    public boolean isGpuTimingSupported() {
        return gpuSupported;
    }

    /**
     * The newest finished frame, or null before there is one.
     */
    public FrameSample getLatest() {
        return latest;
    }

    /**
     * The kept frames, oldest first: a copy.
     */
    public List<FrameSample> getHistory() {
        synchronized (history) {
            return new ArrayList<>(history);
        }
    }

    /**
     * A summary of all the kept frames.
     */
    public PerformanceSummary getSummary() {
        return PerformanceSummary.of(getHistory());
    }

    /**
     * A summary of the newest {@code frames} frames.
     */
    public PerformanceSummary getSummary(int frames) {
        List<FrameSample> all = getHistory();
        return PerformanceSummary.of(all.subList(Math.max(0, all.size() - Math.max(0, frames)), all.size()));
    }

    /**
     * Video memory in use, read twice a second while enabled; null before that, on Metal, and with drivers that don't
     * report it.
     */
    public GpuMemory getGpuMemory() {
        return memory;
    }

    /**
     * How many frames {@link #getHistory()} keeps: 600 unless changed.
     */
    public void setHistorySize(int frames) {
        if (frames < 1) throw new IllegalArgumentException("The history needs room for at least one frame");
        synchronized (history) {
            historySize = frames;
            while (history.size() > historySize) history.removeFirst();
        }
    }

    /**
     * Forgets every measured frame, for a benchmark that starts now.
     */
    public void reset() {
        synchronized (history) {
            history.clear();
            latest = null;
        }
    }

    /**
     * Render thread, at the start of a frame, with the time the frame before it took.
     */
    void beginFrame(long frame, long previousFrameNanos) {
        if (!enabled) {
            pending.clear();
            return;
        }
        Pending previous = pending.peekLast();
        if (previous != null && previous.frame == frame - 1) previous.frameMs = previousFrameNanos / 1_000_000.0;
        pending.addLast(new Pending(frame));
    }

    /**
     * Render thread, once the frame's work is submitted.
     *
     * @param timer the window renderer's, or null when it has none
     */
    void endFrame(long frame, long cpuNanos, GpuTimer timer) {
        boolean timed = timer != null && timer.isSupported();
        if (timer != null) {
            for (GpuTimer.Result result : timer.drain()) {
                for (Pending p : pending) {
                    if (p.frame == result.frame()) p.gpu = result;
                }
            }
        }
        if (!enabled) return;
        gpuSupported = timed;
        Pending current = pending.peekLast();
        if (current != null && current.frame == frame) current.cpuMs = cpuNanos / 1_000_000.0;

        long now = System.nanoTime();
        if (timer != null && (memory == null || now - memoryReadAt >= MEMORY_INTERVAL_NANOS)) {
            memoryReadAt = now;
            memory = timer.memory();
        }
        publish(frame, timed);
    }

    private void publish(long newest, boolean timed) {
        Pending head;
        while ((head = pending.peekFirst()) != null && head.frameMs >= 0) {
            if (timed && head.gpu == null && newest - head.frame < GPU_PATIENCE) return;
            pending.removeFirst();
            if (head.cpuMs < 0) continue; // measuring started in the middle of it
            FrameSample sample = head.gpu == null
                    ? new FrameSample(head.frame, head.frameMs, head.cpuMs, -1, List.of())
                    : new FrameSample(head.frame, head.frameMs, head.cpuMs, head.gpu.gpuMs(), head.gpu.sections());
            synchronized (history) {
                history.addLast(sample);
                while (history.size() > historySize) history.removeFirst();
                latest = sample;
            }
        }
    }
}
