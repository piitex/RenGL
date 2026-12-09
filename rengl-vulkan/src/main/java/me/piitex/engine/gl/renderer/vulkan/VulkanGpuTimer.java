package me.piitex.engine.gl.renderer.vulkan;

import me.piitex.engine.performance.GpuMemory;
import me.piitex.engine.performance.GpuTimer;
import me.piitex.engine.performance.GpuTimestamps;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.memAllocLong;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.vulkan.VK10.*;

/**
 * {@link GpuTimer} on Vulkan. {@link VulkanContext} drives its frames; code that records its own command buffers on the
 * context's device within a frame, such as the 3D layer, marks its work with {@link #begin} and {@link #end} so it
 * counts in the window's {@link me.piitex.engine.PerformanceMonitor}. Render thread only.
 * <p>
 * Each frame in flight has a query pool, read when the frame's slot comes round again and its fence has been waited on,
 * so timing never makes the CPU wait for the GPU.
 */
public final class VulkanGpuTimer implements GpuTimer {
    private static final int MAX_SPANS = 256;

    private static final class Slot {
        long pool;
        long frame;
        boolean recorded;
        final List<String> names = new ArrayList<>();
    }

    private final VkDevice device;
    private final VkPhysicalDevice physicalDevice;
    private final boolean memoryBudget;
    private final int validBits;
    private final double nanosPerTick;
    private final Slot[] slots;
    private final List<Result> results = new ArrayList<>();
    private Slot open;
    private long frame;
    private boolean enabled;
    private long waited;

    VulkanGpuTimer(VkPhysicalDevice physicalDevice, VkDevice device, int queueFamily, int framesInFlight, boolean memoryBudget) {
        this.physicalDevice = physicalDevice;
        this.device = device;
        this.memoryBudget = memoryBudget;
        slots = new Slot[framesInFlight];
        try (MemoryStack stack = stackPush()) {
            var count = stack.mallocInt(1);
            vkGetPhysicalDeviceQueueFamilyProperties(physicalDevice, count, null);
            VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.calloc(count.get(0), stack);
            vkGetPhysicalDeviceQueueFamilyProperties(physicalDevice, count, families);
            validBits = families.get(queueFamily).timestampValidBits();
            VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.calloc(stack);
            vkGetPhysicalDeviceProperties(physicalDevice, properties);
            nanosPerTick = properties.limits().timestampPeriod();
            for (int i = 0; i < framesInFlight; i++) {
                slots[i] = new Slot();
                if (validBits == 0) continue;
                VkQueryPoolCreateInfo info = VkQueryPoolCreateInfo.calloc(stack).sType$Default()
                        .queryType(VK_QUERY_TYPE_TIMESTAMP).queryCount(MAX_SPANS * 2);
                LongBuffer pool = stack.mallocLong(1);
                int result = vkCreateQueryPool(device, info, null, pool);
                if (result != VK_SUCCESS) throw new IllegalStateException("Vulkan failed to create a query pool (VkResult " + result + ")");
                slots[i].pool = pool.get(0);
            }
        }
    }

    @Override
    public boolean isSupported() {
        return validBits > 0;
    }

    @Override
    public void frame(long frame, boolean enabled) {
        this.frame = frame;
        this.enabled = enabled;
        waited = 0;
    }

    /**
     * Tells the timer the CPU just waited this long for the GPU while drawing the frame.
     */
    public void addWait(long nanos) {
        waited += nanos;
    }

    @Override
    public long waitNanos() {
        return waited;
    }

    /**
     * The frame in {@code slot} is starting and the GPU is done with the one that used it before: reads that one's times
     * and resets the queries, in {@code cmd}, which runs ahead of the new frame's work.
     */
    void slotStarted(int slot, VkCommandBuffer cmd) {
        Slot s = slots[slot];
        if (s.recorded) read(s);
        s.recorded = false;
        s.names.clear();
        open = null;
        if (!enabled || !isSupported()) return;
        s.frame = frame;
        s.recorded = true;
        vkCmdResetQueryPool(cmd, s.pool, 0, MAX_SPANS * 2);
        open = s;
    }

    void frameSubmitted() {
        open = null;
    }

    /**
     * Records the start of a piece of GPU work in {@code cmd}, outside any render pass or inside one, and returns what to
     * give {@link #end}; -1 when the frame is not timed. The command buffer must be submitted within this frame.
     */
    public int begin(VkCommandBuffer cmd, String name) {
        if (open == null || open.names.size() >= MAX_SPANS) return -1;
        int span = open.names.size();
        open.names.add(name);
        // Written once everything submitted before has finished, so work that overlaps is not counted in two places.
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, open.pool, span * 2);
        return span;
    }

    /**
     * Records the end of the work {@link #begin} returned {@code span} for.
     */
    public void end(VkCommandBuffer cmd, int span) {
        if (open == null || span < 0 || span >= open.names.size()) return;
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, open.pool, span * 2 + 1);
    }

    private void read(Slot s) {
        if (s.names.isEmpty()) {
            results.add(GpuTimestamps.resolve(s.frame, List.of(), nanosPerTick, 64));
            return;
        }
        int queries = s.names.size() * 2;
        LongBuffer data = memAllocLong(queries * 2); // each query: its value, then whether it was written
        try {
            int result = vkGetQueryPoolResults(device, s.pool, 0, queries, data, 16L,
                    VK_QUERY_RESULT_64_BIT | VK_QUERY_RESULT_WITH_AVAILABILITY_BIT);
            if (result != VK_SUCCESS && result != VK_NOT_READY) return;
            List<GpuTimestamps.Span> spans = new ArrayList<>(s.names.size());
            for (int i = 0; i < s.names.size(); i++) {
                int start = i * 4, end = start + 2;
                if (data.get(start + 1) == 0 || data.get(end + 1) == 0) continue; // a pass that never finished
                spans.add(new GpuTimestamps.Span(s.names.get(i), data.get(start), data.get(end)));
            }
            results.add(GpuTimestamps.resolve(s.frame, spans, nanosPerTick, validBits));
        } finally {
            memFree(data);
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
        if (!memoryBudget) return null;
        try (MemoryStack stack = stackPush()) {
            VkPhysicalDeviceMemoryBudgetPropertiesEXT budget = VkPhysicalDeviceMemoryBudgetPropertiesEXT.calloc(stack).sType$Default();
            VkPhysicalDeviceMemoryProperties2 properties = VkPhysicalDeviceMemoryProperties2.calloc(stack).sType$Default()
                    .pNext(budget.address());
            VK11.vkGetPhysicalDeviceMemoryProperties2(physicalDevice, properties);
            long used = 0, total = 0;
            VkPhysicalDeviceMemoryProperties memory = properties.memoryProperties();
            for (int i = 0; i < memory.memoryHeapCount(); i++) {
                if ((memory.memoryHeaps(i).flags() & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) == 0) continue;
                used += budget.heapUsage(i);
                total += budget.heapBudget(i);
            }
            return new GpuMemory(used, total, true);
        }
    }

    void destroy() {
        open = null;
        for (Slot s : slots) {
            if (s.pool != 0) vkDestroyQueryPool(device, s.pool, null);
            s.pool = 0;
            s.recorded = false;
        }
    }
}
