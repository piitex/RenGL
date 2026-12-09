package me.piitex.engine.performance;

/**
 * Video memory, as the driver reports it. The two APIs count differently, which {@code thisProcessOnly} says.
 *
 * @param usedBytes       memory in use
 * @param budgetBytes     the most there is to use: on Vulkan what the driver says this program can have before things
 *                        slow down, on OpenGL the card's memory
 * @param thisProcessOnly true (Vulkan) when {@code usedBytes} counts only this program, false (OpenGL) when it counts
 *                        every program on the GPU
 */
public record GpuMemory(long usedBytes, long budgetBytes, boolean thisProcessOnly) {
}
