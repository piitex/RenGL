package me.piitex.engine.gl.renderer;

import me.piitex.engine.performance.GpuMemory;
import me.piitex.engine.performance.GpuTimer;
import me.piitex.engine.performance.GpuTimestamps;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;

import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.opengl.GL11C.glGetInteger;
import static org.lwjgl.opengl.GL15C.*;
import static org.lwjgl.opengl.GL33C.*;

/**
 * {@link GpuTimer} on OpenGL, with timestamp queries. One per window, whose context must be current for every call.
 * <p>
 * Each frame in flight has its own set of queries, and a result is only read once the driver says it is there, so
 * timing never waits for the GPU.
 */
public final class GlGpuTimer implements GpuTimer {
    private static final int SLOTS = 4;
    private static final int MAX_SPANS = 256;
    // GL_NVX_gpu_memory_info, in kilobytes
    private static final int TOTAL_AVAILABLE_MEMORY_NVX = 0x9048;
    private static final int CURRENT_AVAILABLE_MEMORY_NVX = 0x9049;

    private static final class Slot {
        long frame;
        boolean submitted;
        final List<Integer> queries = new ArrayList<>(); // two per span: start, end
        final List<String> names = new ArrayList<>();
        final List<Boolean> ended = new ArrayList<>();
    }

    private final boolean supported;
    private final boolean memoryInfo;
    private final Slot[] slots = new Slot[SLOTS];
    private final List<Result> results = new ArrayList<>();
    private Slot open;
    private int next;

    GlGpuTimer() {
        GLCapabilities caps = GL.getCapabilities();
        supported = caps.OpenGL33 || caps.GL_ARB_timer_query;
        memoryInfo = caps.GL_NVX_gpu_memory_info;
        for (int i = 0; i < SLOTS; i++) slots[i] = new Slot();
    }

    @Override
    public boolean isSupported() {
        return supported;
    }

    @Override
    public void frame(long frame, boolean enabled) {
        collect();
        open = null;
        if (!enabled || !supported) return;
        // A slot still waiting for the GPU after this many frames is given up on and used again.
        Slot slot = slots[next];
        next = (next + 1) % SLOTS;
        slot.frame = frame;
        slot.submitted = false;
        slot.names.clear();
        slot.ended.clear();
        open = slot;
    }

    /**
     * Marks the start of a piece of GPU work, and returns what to give {@link #end}; -1 when the frame is not timed.
     */
    public int begin(String name) {
        if (open == null || open.names.size() >= MAX_SPANS) return -1;
        int span = open.names.size();
        if (open.queries.size() < (span + 1) * 2) {
            open.queries.add(glGenQueries());
            open.queries.add(glGenQueries());
        }
        open.names.add(name);
        open.ended.add(false);
        glQueryCounter(open.queries.get(span * 2), GL_TIMESTAMP);
        return span;
    }

    /**
     * Marks the end of the work {@link #begin} returned {@code span} for.
     */
    public void end(int span) {
        if (open == null || span < 0 || span >= open.names.size()) return;
        glQueryCounter(open.queries.get(span * 2 + 1), GL_TIMESTAMP);
        open.ended.set(span, true);
    }

    /**
     * The frame's GPU work has all been issued.
     */
    void submitted() {
        if (open != null) open.submitted = true;
        open = null;
    }

    private void collect() {
        // Oldest first: the slot to be used next is the one that has waited longest.
        for (int i = 0; i < SLOTS; i++) {
            Slot slot = slots[(next + i) % SLOTS];
            if (!slot.submitted) continue;
            List<GpuTimestamps.Span> spans = new ArrayList<>(slot.names.size());
            boolean ready = true;
            for (int s = 0; s < slot.names.size() && ready; s++) {
                if (!slot.ended.get(s)) continue;
                ready = glGetQueryObjecti(slot.queries.get(s * 2 + 1), GL_QUERY_RESULT_AVAILABLE) != 0;
            }
            if (!ready) return;
            for (int s = 0; s < slot.names.size(); s++) {
                if (!slot.ended.get(s)) continue;
                spans.add(new GpuTimestamps.Span(slot.names.get(s),
                        glGetQueryObjectui64(slot.queries.get(s * 2), GL_QUERY_RESULT),
                        glGetQueryObjectui64(slot.queries.get(s * 2 + 1), GL_QUERY_RESULT)));
            }
            slot.submitted = false;
            results.add(GpuTimestamps.resolve(slot.frame, spans, 1.0, 64));
        }
    }

    @Override
    public List<Result> drain() {
        if (results.isEmpty()) return List.of();
        List<Result> out = List.copyOf(results);
        results.clear();
        return out;
    }

    @Override
    public GpuMemory memory() {
        if (!memoryInfo) return null;
        long total = glGetInteger(TOTAL_AVAILABLE_MEMORY_NVX) * 1024L;
        long free = glGetInteger(CURRENT_AVAILABLE_MEMORY_NVX) * 1024L;
        return new GpuMemory(Math.max(0, total - free), total, false);
    }

    void dispose() {
        for (Slot slot : slots) {
            slot.queries.forEach(org.lwjgl.opengl.GL15C::glDeleteQueries);
            slot.queries.clear();
            slot.submitted = false;
        }
        open = null;
    }
}
