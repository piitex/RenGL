package me.piitex.engine.render3d;

/**
 * Draw commands into one {@link RenderTarget}. Made by {@link GpuDevice#beginPass}; the target is cleared when the pass
 * begins (except by {@link GpuDevice#continuePass}) and the work is handed to the GPU by {@link #end()}.
 * <p>
 * Shaders see uniform buffers and textures by the {@code binding} number in their GLSL. The projection a shader
 * applies is Vulkan-style: +Y up in clip space, depth from 0 (near) to 1 (far), on both backends.
 */
public interface RenderPass extends AutoCloseable {

    void bindPipeline(Pipeline pipeline);

    /**
     * Limits the draws that follow to a rectangle of the target: the clip-space picture is fitted into it and nothing is
     * drawn outside it. Used to draw several pictures into one target, like the tiles of a shadow atlas. The rectangle is
     * in pixels measured from the top-left of the picture on both backends; a pass starts with the whole target.
     * The target's clear happens when the pass begins and always covers all of it.
     */
    void setViewport(int x, int y, int width, int height);

    /**
     * Binds the pipeline's main vertex buffer, buffer binding 0.
     */
    default void bindVertexBuffer(GpuBuffer buffer) {
        bindVertexBuffer(0, buffer);
    }

    /**
     * Binds a vertex buffer to a buffer binding: 0 is the pipeline's {@link PipelineDesc#vertexLayout()}, 1 and up are
     * its {@link PipelineDesc#extraLayouts()}, in order.
     */
    void bindVertexBuffer(int binding, GpuBuffer buffer);

    /**
     * Indices are 32-bit unsigned integers.
     */
    void bindIndexBuffer(GpuBuffer buffer);

    void bindUniformBuffer(int binding, GpuBuffer buffer);

    void bindTexture(int binding, GpuTexture texture);

    /**
     * Binds a {@link RayScene} to the {@code accelerationStructureEXT} at a binding, for the shaders that follow to trace rays
     * through. Only where {@link GpuDevice#supportsRayTracing()}.
     */
    default void bindAccelerationStructure(int binding, RayScene scene) {
        throw new UnsupportedOperationException("This device can not trace rays");
    }

    /**
     * Where {@link GpuDevice#softwareRayTracing()}, binds the triangles of every {@link RayGeometry} (the storage buffer the
     * software tracer walks them in) at a second binding, next to the scene bound with {@link #bindAccelerationStructure}. A
     * scene's storage buffers are what its shaders read in place of an acceleration structure.
     */
    default void bindRayGeometry(int binding, RayScene scene) {
        throw new UnsupportedOperationException("This device does not trace rays in shader code");
    }

    /**
     * Binds textures to an array of samplers ({@code uniform sampler2D name[N]}) at a binding. The array must be as long as the
     * shader's; a shader that picks an entry per pixel (with {@code nonuniformEXT}) needs a GPU that allows it, which the
     * ray tracing devices do. Only where {@link GpuDevice#supportsRayTracing()}.
     */
    default void bindTextures(int binding, GpuTexture[] textures) {
        throw new UnsupportedOperationException("This device can not index arrays of textures");
    }

    /**
     * Binds a storage buffer ({@link BufferType#STORAGE}) to a {@code buffer Name { ... }} block. Only where
     * {@link GpuDevice#supportsVirtualGeometry()}.
     */
    default void bindStorageBuffer(int binding, GpuBuffer buffer) {
        throw new UnsupportedOperationException("This device has no storage buffers");
    }

    /**
     * Draws the bound vertex and index buffers with commands the GPU wrote: {@code VkDrawIndexedIndirectCommand}s (index count,
     * instance count, first index, vertex offset, first instance; 20 bytes each) from {@code offset} in {@code commands}, as many
     * as the 32-bit count at {@code countOffset} in {@code count} says, at most {@code maxDraws}. Only where
     * {@link GpuDevice#supportsVirtualGeometry()}.
     */
    default void drawIndexedIndirectCount(GpuBuffer commands, long offset, GpuBuffer count, long countOffset, int maxDraws) {
        throw new UnsupportedOperationException("This device can not draw indirectly");
    }

    default void draw(int vertexCount) {
        draw(vertexCount, 1, 0);
    }

    /**
     * Draws the vertices once per instance. A buffer whose layout is {@link VertexLayout.Rate#INSTANCE} supplies its
     * element number {@code firstInstance + i} to instance {@code i}.
     */
    void draw(int vertexCount, int instanceCount, int firstInstance);

    default void drawIndexed(int indexCount) {
        drawIndexed(indexCount, 1, 0);
    }

    /**
     * Draws the indexed mesh once per instance; see {@link #draw(int, int, int)}.
     */
    void drawIndexed(int indexCount, int instanceCount, int firstInstance);

    /**
     * Finishes the pass and submits it. The target is ready for the UI layer afterwards, and left in the layout the
     * Skia wrapper expects.
     */
    void end();

    @Override
    default void close() {
        end();
    }
}
