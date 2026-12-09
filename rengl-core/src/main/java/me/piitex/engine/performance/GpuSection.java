package me.piitex.engine.performance;

/**
 * How long the GPU spent on one named part of a frame.
 *
 * @param name  what the work was, such as {@code "UI"} (the whole 2D interface), {@code "Scene"} or {@code "Shadows"}
 * @param ms    milliseconds on the GPU, all the passes of this name added together
 * @param count how many passes that was
 */
public record GpuSection(String name, double ms, int count) {
}
