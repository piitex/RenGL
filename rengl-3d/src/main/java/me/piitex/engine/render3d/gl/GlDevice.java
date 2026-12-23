package me.piitex.engine.render3d.gl;

import me.piitex.engine.RenderAPI;
import me.piitex.engine.gl.renderer.GlGpuTimer;
import me.piitex.engine.render3d.*;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.function.LongSupplier;

import static org.lwjgl.opengl.GL11C.*;
import static org.lwjgl.opengl.GL30C.GL_MAX_SAMPLES;
import static org.lwjgl.opengl.GL30C.glDeleteVertexArrays;
import static org.lwjgl.opengl.GL30C.glGenVertexArrays;

/**
 * {@link GpuDevice} on OpenGL 3.3 core. It uses whatever context is current on the calling thread, which is the
 * window's own: Skia draws with the same context, so call Skia's {@code resetGLAll} after a 3D pass and before Skia
 * draws again.
 */
public final class GlDevice implements GpuDevice {
    static final int MAX_ATTRIBUTES = 16;

    final int vertexArray;
    private final String name;
    private final LongSupplier frames;
    private final int maxSamples;
    private final int maxTextureLayers;
    private final float anisotropy;
    private final GlGpuTimer timer;
    private final ArrayDeque<String> sections = new ArrayDeque<>();

    /**
     * @throws IllegalStateException when no OpenGL context is current or it is older than 3.3
     */
    public GlDevice(LongSupplier frames) {
        this(frames, null);
    }

    /**
     * @param timer the window's, so the passes count in its performance measurements, or null
     * @throws IllegalStateException when no OpenGL context is current or it is older than 3.3
     */
    public GlDevice(LongSupplier frames, GlGpuTimer timer) {
        this.frames = frames;
        this.timer = timer;
        GL.getCapabilities();
        if (!GL.getCapabilities().OpenGL33) {
            throw new IllegalStateException("The 3D layer needs OpenGL 3.3, this context is "
                    + glGetString(GL_VERSION));
        }
        name = glGetString(GL_RENDERER);
        vertexArray = glGenVertexArrays();
        maxSamples = floorPowerOfTwo(Math.min(8, Math.max(1, glGetInteger(GL_MAX_SAMPLES))));
        maxTextureLayers = glGetInteger(org.lwjgl.opengl.GL30C.GL_MAX_ARRAY_TEXTURE_LAYERS);
        float supported = 1f;
        if (GL.getCapabilities().GL_EXT_texture_filter_anisotropic) {
            supported = glGetFloat(org.lwjgl.opengl.EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT);
        }
        anisotropy = Math.max(1f, Math.min(supported, Integer.getInteger("rengl.3d.anisotropy", 8)));
    }

    @Override
    public RenderAPI api() {
        return RenderAPI.OPENGL;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public long frameNumber() {
        return frames.getAsLong();
    }

    @Override
    public TimedSection timed(String name) {
        sections.push(name);
        return sections::pop;
    }

    int beginTiming() {
        if (timer == null) return -1;
        return timer.begin(sections.isEmpty() ? "3D" : sections.peek());
    }

    void endTiming(int span) {
        if (timer != null) timer.end(span);
    }

    @Override
    public void beginFrame() {
    }

    @Override
    public void endFrame() {
    }

    @Override
    public GpuBuffer createBuffer(BufferType type, ByteBuffer data) {
        return new GlBuffer(type, data.remaining(), data, false);
    }

    @Override
    public GpuBuffer createDynamicBuffer(BufferType type, long size) {
        return new GlBuffer(type, size, null, true);
    }

    @Override
    public GpuTexture createTexture(int width, int height, ByteBuffer rgba, boolean mipmaps) {
        return new GlTexture(width, height, rgba, TextureOptions.linear(mipmaps), anisotropy);
    }

    @Override
    public GpuTexture createTexture(int width, int height, ByteBuffer rgba, TextureOptions options) {
        return new GlTexture(width, height, rgba, options, anisotropy);
    }

    @Override
    public GpuTexture createTextureArray(int width, int height, ByteBuffer[] layers, TextureOptions options) {
        if (layers.length < 1 || layers.length > maxTextureLayers) {
            throw new IllegalArgumentException("An array texture has 1 to " + maxTextureLayers + " layers, not " + layers.length);
        }
        return new GlTexture(width, height, layers, options, anisotropy);
    }

    @Override
    public int maxTextureLayers() {
        return maxTextureLayers;
    }

    @Override
    public GpuTexture createHdrTexture(int width, int height, java.nio.FloatBuffer rgba, boolean mipmaps) {
        return new GlTexture(width, height, rgba, mipmaps, anisotropy);
    }

    @Override
    public GpuTexture createCubeTexture(int size, ByteBuffer[] faces, boolean mipmaps) {
        return new GlTexture(size, faces, mipmaps, anisotropy);
    }

    @Override
    public Pipeline createPipeline(PipelineDesc desc) {
        return new GlPipeline(desc);
    }

    @Override
    public RenderTarget createRenderTarget(int width, int height, boolean depth, int samples) {
        return new GlRenderTarget(width, height, depth, Math.min(floorPowerOfTwo(Math.max(1, samples)), maxSamples));
    }

    @Override
    public RenderTarget createSampledTarget(int width, int height, boolean depth, boolean linear, boolean hdr, int samples) {
        return new GlRenderTarget(width, height, depth, Math.min(floorPowerOfTwo(Math.max(1, samples)), maxSamples), true, linear, hdr);
    }

    @Override
    public RenderTarget createDepthSampledTarget(int width, int height, boolean linear, boolean hdr) {
        return new GlRenderTarget(width, height, true, 1, true, linear, hdr, true);
    }

    @Override
    public int maxAnisotropy() {
        return (int) anisotropy;
    }

    @Override
    public int maxSamples() {
        return maxSamples;
    }

    private static int floorPowerOfTwo(int n) {
        return Integer.highestOneBit(Math.max(1, n));
    }

    @Override
    public RenderPass beginPass(RenderTarget target, float r, float g, float b, float a) {
        return new GlRenderPass(this, (GlRenderTarget) target, true, r, g, b, a);
    }

    @Override
    public RenderPass beginKeptPass(RenderTarget target, float r, float g, float b, float a) {
        return beginPass(target, r, g, b, a); // OpenGL keeps everything
    }

    @Override
    public RenderPass continuePass(RenderTarget target) {
        return new GlRenderPass(this, (GlRenderTarget) target, false, 0f, 0f, 0f, 0f);
    }

    @Override
    public void close() {
        glDeleteVertexArrays(vertexArray);
    }
}
