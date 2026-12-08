package me.piitex.engine.render3d;

import me.piitex.engine.RenderAPI;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Texture filtering and wrapping, array textures and the compact vertex formats, drawn on a real GPU and read back.
 * Each test skips when the machine has no GPU for the API.
 */
class TextureFormatGpuTest {
    private static final int RED = 0xFF0000, GREEN = 0x00FF00, BLUE = 0x0000FF, WHITE = 0xFFFFFF, BLACK = 0;

    private static final String VERTEX = """
            #version 450
            layout(location = 0) in vec2 position;
            layout(location = 1) in vec3 uvLayer;
            layout(location = 2) in float lod;
            layout(location = 0) out vec3 vUv;
            layout(location = 1) out float vLod;
            void main() { gl_Position = vec4(position, 0.0, 1.0); vUv = uvLayer; vLod = lod; }
            """;
    private static final String FLAT_FRAGMENT = """
            #version 450
            layout(location = 0) in vec3 vUv;
            layout(location = 1) in float vLod;
            layout(set = 0, binding = 0) uniform sampler2D tex;
            layout(location = 0) out vec4 outColor;
            void main() { outColor = vec4(textureLod(tex, vUv.xy, vLod).rgb, 1.0); }
            """;
    private static final String ARRAY_FRAGMENT = """
            #version 450
            layout(location = 0) in vec3 vUv;
            layout(location = 1) in float vLod;
            layout(set = 0, binding = 0) uniform sampler2DArray tex;
            layout(location = 0) out vec4 outColor;
            void main() { outColor = vec4(textureLod(tex, vUv, vLod).rgb, 1.0); }
            """;

    @TestFactory
    List<DynamicTest> vulkan() {
        return tests(RenderAPI.VULKAN);
    }

    @TestFactory
    List<DynamicTest> openGl() {
        return tests(RenderAPI.OPENGL);
    }

    private List<DynamicTest> tests(RenderAPI api) {
        // The viewport shows its target, so something has to draw into it.
        GpuHarness.Run run = GpuHarness.run(api, 64, viewport -> viewport.setContent(new Viewport3D.Content() {
            @Override
            public void render(GpuDevice device, RenderTarget target, float delta) {
                device.beginPass(target, 0f, 0f, 0f, 1f).close();
            }
        }), (device, target, recorder) -> {
            if (device.api() != api) return;
            recorder.guard("filtering", () -> filtering(device, recorder));
            recorder.guard("wrapping", () -> wrapping(device, recorder));
            recorder.guard("mipmaps", () -> mipmaps(device, recorder));
            recorder.guard("array textures", () -> arrays(device, recorder));
            recorder.guard("many layers", () -> manyLayers(device, recorder));
            recorder.guard("vertex formats", () -> vertexFormats(device, recorder));
        });
        boolean usable = run.available() && run.api() == api;
        List<DynamicTest> tests = new ArrayList<>();
        tests.add(DynamicTest.dynamicTest(api + ": textures and vertex formats", () ->
                assumeTrue(usable, run.reason() == null ? "the window ran on " + run.api() : run.reason())));
        if (usable) {
            run.results().forEach((name, failure) -> tests.add(DynamicTest.dynamicTest(api + ": " + name,
                    () -> assertNull(failure, name + ": " + failure))));
        }
        return tests;
    }

    private static void filtering(GpuDevice device, GpuHarness.Recorder recorder) {
        try (GpuTexture nearest = texture(device, 2, 1, TextureOptions.nearest(false), RED, BLUE);
             GpuTexture linear = texture(device, 2, 1, TextureOptions.linear(false), RED, BLUE);
             GpuTexture minOnly = texture(device, 2, 1,
                     TextureOptions.nearest(false).withMinFilter(TextureOptions.Filter.LINEAR), RED, BLUE)) {
            int[] left = {7};
            int hard = sample(device, FLAT_FRAGMENT, nearest, 16, 0f, 1f, 0, 0f, left)[0];
            expect(recorder, "nearest filtering picks one texel", hard, RED);
            int soft = sample(device, FLAT_FRAGMENT, linear, 16, 0f, 1f, 0, 0f, left)[0];
            recorder.check("linear filtering blends texels", red(soft) > 60 && blue(soft) > 60, hex(soft));
            expect(recorder, "the magnifying filter is its own",
                    sample(device, FLAT_FRAGMENT, minOnly, 16, 0f, 1f, 0, 0f, left)[0], RED);
            int shrunk = sample(device, FLAT_FRAGMENT, minOnly, 16, 0f, 1f, 0, 1f, left)[0];
            recorder.check("the shrinking filter is its own", red(shrunk) > 60 && blue(shrunk) > 60, hex(shrunk));
        }
    }

    private static void wrapping(GpuDevice device, GpuHarness.Recorder recorder) {
        // u runs from 0 to 3 over 48 pixels; pixel 20 is at u = 1.28 and pixel 36 at u = 2.28.
        int[][] expected = {{RED, RED}, {BLUE, RED}, {BLUE, BLUE}};
        TextureOptions.Wrap[] wraps = {TextureOptions.Wrap.REPEAT, TextureOptions.Wrap.MIRRORED_REPEAT,
                TextureOptions.Wrap.CLAMP_TO_EDGE};
        for (int i = 0; i < wraps.length; i++) {
            try (GpuTexture texture = texture(device, 2, 1, TextureOptions.nearest(false).withWrap(wraps[i]), RED, BLUE)) {
                int[] got = sample(device, FLAT_FRAGMENT, texture, 48, 0f, 3f, 0, 0f, 20, 36);
                recorder.check("wrap " + wraps[i], near(got[0], expected[i][0]) && near(got[1], expected[i][1]),
                        hex(got[0]) + ", " + hex(got[1]));
            }
        }
    }

    private static void mipmaps(GpuDevice device, GpuHarness.Recorder recorder) {
        int[] checker = new int[16];
        for (int i = 0; i < 16; i++) checker[i] = ((i % 4) + (i / 4)) % 2 == 0 ? WHITE : BLACK;
        try (GpuTexture blended = texture(device, 4, 4, TextureOptions.nearest(true), checker);
             GpuTexture stepped = texture(device, 4, 4,
                     TextureOptions.nearest(true).withMipFilter(TextureOptions.MipFilter.NEAREST), checker);
             GpuTexture none = texture(device, 4, 4, TextureOptions.nearest(false), checker)) {
            recorder.check("mipmap levels", blended.mipLevels() == 3 && none.mipLevels() == 1,
                    blended.mipLevels() + " and " + none.mipLevels());
            // Pixel 2 of 16 is at u = 0.16, inside the first texel, which is white.
            expect(recorder, "level 0 stays sharp", sample(device, FLAT_FRAGMENT, blended, 16, 0f, 1f, 0, 0f, 2)[0], WHITE);
            expect(recorder, "level 1 is the average", sample(device, FLAT_FRAGMENT, blended, 16, 0f, 1f, 0, 1f, 2)[0], 0x808080);
            int half = sample(device, FLAT_FRAGMENT, blended, 16, 0f, 1f, 0, 0.5f, 2)[0];
            recorder.check("linear mip filtering blends levels", red(half) > 170 && red(half) < 215, hex(half));
            expect(recorder, "nearest mip filtering takes one level",
                    sample(device, FLAT_FRAGMENT, stepped, 16, 0f, 1f, 0, 0.3f, 2)[0], WHITE);
        }
    }

    private static void arrays(GpuDevice device, GpuHarness.Recorder recorder) {
        recorder.check("max texture layers", device.maxTextureLayers() >= 256, "" + device.maxTextureLayers());
        // Six layers is also the shape of a cube map, which an array must not be taken for.
        for (int count : new int[]{1, 6, 9}) {
            int[] colors = {RED, GREEN, BLUE, WHITE, 0xFFFF00, 0x00FFFF, 0xFF00FF, 0x808080, 0x400000};
            ByteBuffer[] data = new ByteBuffer[count];
            for (int i = 0; i < count; i++) data[i] = solid(4, 4, colors[i]);
            try (GpuTexture array = device.createTextureArray(4, 4, data, TextureOptions.nearest(true))) {
                recorder.check(count + " layers: shape", array.layers() == count && array.mipLevels() == 3,
                        array.layers() + " layers, " + array.mipLevels() + " levels");
                StringBuilder wrong = new StringBuilder();
                for (int i = 0; i < count; i++) {
                    for (float lod : new float[]{0f, 2f}) {
                        int got = sample(device, ARRAY_FRAGMENT, array, 8, 0f, 1f, i, lod, 4)[0];
                        if (!near(got, colors[i])) wrong.append(" layer ").append(i).append(" lod ").append(lod).append(' ').append(hex(got));
                    }
                }
                recorder.check(count + " layers: each reads back", wrong.isEmpty(), wrong.toString());

                if (count == 9) {
                    ByteBuffer first = solid(4, 4, BLACK);
                    ByteBuffer second = solid(4, 4, 0x204060);
                    array.updateLayer(2, first);
                    array.updateLayer(2, second); // the later one wins
                    MemoryUtil.memFree(first);
                    MemoryUtil.memFree(second);
                    for (float lod : new float[]{0f, 1f, 2f}) {
                        expect(recorder, "updated layer, lod " + lod,
                                sample(device, ARRAY_FRAGMENT, array, 8, 0f, 1f, 2, lod, 4)[0], 0x204060);
                        expect(recorder, "layer before the updated one, lod " + lod,
                                sample(device, ARRAY_FRAGMENT, array, 8, 0f, 1f, 1, lod, 4)[0], colors[1]);
                        expect(recorder, "layer after the updated one, lod " + lod,
                                sample(device, ARRAY_FRAGMENT, array, 8, 0f, 1f, 3, lod, 4)[0], colors[3]);
                    }
                    expectThrows(recorder, "update refuses an array", UnsupportedOperationException.class,
                            () -> array.update(data[0]));
                    expectThrows(recorder, "a layer that is not there", IndexOutOfBoundsException.class,
                            () -> array.updateLayer(9, data[0]));
                }
            }
            for (ByteBuffer layer : data) MemoryUtil.memFree(layer);
        }

        ByteBuffer[] flat = {solid(4, 4, RED), solid(4, 4, GREEN)};
        try (GpuTexture array = device.createTextureArray(4, 4, flat, false)) {
            array.updateLayer(1, flat[0]);
            expect(recorder, "update without mipmaps", sample(device, ARRAY_FRAGMENT, array, 8, 0f, 1f, 1, 0f, 4)[0], RED);
        }
        try (GpuTexture single = device.createTexture(4, 4, flat[0], true)) {
            single.updateLayer(0, flat[1]);
            expect(recorder, "layer 0 of an ordinary texture",
                    sample(device, FLAT_FRAGMENT, single, 8, 0f, 1f, 0, 2f, 4)[0], GREEN);
        }
        for (ByteBuffer layer : flat) MemoryUtil.memFree(layer);
        expectThrows(recorder, "no layers", IllegalArgumentException.class,
                () -> device.createTextureArray(4, 4, new ByteBuffer[0], false));
    }

    /**
     * As many layers as a large block set: more than fit when each needs its own struct on LWJGL's 64 KB stack.
     */
    private static void manyLayers(GpuDevice device, GpuHarness.Recorder recorder) {
        int count = Math.min(device.maxTextureLayers(), 2048);
        ByteBuffer[] data = new ByteBuffer[count];
        for (int i = 0; i < count; i++) data[i] = solid(4, 4, layerColor(i));
        try (GpuTexture array = device.createTextureArray(4, 4, data, TextureOptions.nearest(true))) {
            recorder.check("many layers: shape", array.layers() == count, array.layers() + " of " + count);
            for (int layer : new int[]{0, 1, 1170, 1171, count - 1}) {
                if (layer >= count) continue;
                for (float lod : new float[]{0f, 2f}) {
                    expect(recorder, "many layers: layer " + layer + ", lod " + lod,
                            sample(device, ARRAY_FRAGMENT, array, 8, 0f, 1f, layer, lod, 4)[0], layerColor(layer));
                }
            }
        } finally {
            for (ByteBuffer layer : data) MemoryUtil.memFree(layer);
        }
    }

    /**
     * A colour of its own for each of 2048 layers, far enough from the others to tell apart.
     */
    private static int layerColor(int layer) {
        return (layer % 8) * 32 << 16 | (layer / 8 % 8) * 32 << 8 | (layer / 64 % 32) * 8;
    }

    private static void vertexFormats(GpuDevice device, GpuHarness.Recorder recorder) {
        format(device, recorder, VertexFormat.UBYTE4_NORM, "vec4", "a.rgb",
                b -> b.put((byte) 51).put((byte) 102).put((byte) 153).put((byte) 204), 0x336699);
        format(device, recorder, VertexFormat.BYTE4_NORM, "vec4", "a.rgb * 0.5 + 0.5",
                b -> b.put((byte) 127).put((byte) 0).put((byte) -127).put((byte) 0), 0xFF8000);
        format(device, recorder, VertexFormat.USHORT2_NORM, "vec2", "vec3(a, 0.0)",
                b -> b.putShort((short) 13107).putShort((short) 52428), 0x33CC00);
        format(device, recorder, VertexFormat.USHORT4_NORM, "vec4", "a.gba",
                b -> b.putShort((short) 0).putShort((short) 13107).putShort((short) 26214).putShort((short) 52428), 0x3366CC);
        format(device, recorder, VertexFormat.SHORT2_NORM, "vec2", "vec3(a * 0.5 + 0.5, 0.0)",
                b -> b.putShort((short) 32767).putShort((short) -32767), 0xFF0000);
        format(device, recorder, VertexFormat.SHORT4_NORM, "vec4", "a.gba * 0.5 + 0.5",
                b -> b.putShort((short) 0).putShort((short) -32767).putShort((short) 0).putShort((short) 32767), 0x0080FF);
        format(device, recorder, VertexFormat.UBYTE4, "uvec4", "vec3(a.gba) / 255.0",
                b -> b.put((byte) 1).put((byte) 10).put((byte) 200).put((byte) 255), 0x0AC8FF);
        format(device, recorder, VertexFormat.USHORT2, "uvec2", "vec3(a.x - 40000u, a.y, 0u) / 255.0",
                b -> b.putShort((short) 40010).putShort((short) 20), 0x0A1400);
        format(device, recorder, VertexFormat.USHORT4, "uvec4", "vec3(a.gba) / 255.0",
                b -> b.putShort((short) 1).putShort((short) 10).putShort((short) 20).putShort((short) 30), 0x0A141E);
        format(device, recorder, VertexFormat.UINT1, "uint", "vec3((a >> 16) & 255u, (a >> 8) & 255u, a & 255u) / 255.0",
                b -> b.putInt(0x7F0A141E), 0x0A141E);
        format(device, recorder, VertexFormat.UINT2, "uvec2", "vec3(a.x - 3000000000u, a.y, 0u) / 255.0",
                b -> b.putInt((int) 3000000010L).putInt(20), 0x0A1400);
        format(device, recorder, VertexFormat.UINT3, "uvec3", "vec3(a) / 255.0",
                b -> b.putInt(10).putInt(20).putInt(30), 0x0A141E);
        format(device, recorder, VertexFormat.UINT4, "uvec4", "vec3(a.gba) / 255.0",
                b -> b.putInt(1).putInt(10).putInt(20).putInt(30), 0x0A141E);
        perInstance(device, recorder);
    }

    /**
     * A quad whose vertices carry the attribute under test first and the position after it, so a wrong size or offset
     * moves the position and nothing is drawn.
     */
    private static void format(GpuDevice device, GpuHarness.Recorder recorder, VertexFormat format, String glslType,
                               String toColor, Consumer<ByteBuffer> value, int expected) {
        recorder.guard("vertex format " + format, () -> {
            String vertex = """
                    #version 450
                    layout(location = 0) in %s a;
                    layout(location = 1) in vec2 position;
                    layout(location = 0) out vec3 vColor;
                    void main() { gl_Position = vec4(position, 0.0, 1.0); vColor = %s; }
                    """.formatted(glslType, toColor);
            VertexLayout layout = VertexLayout.of(format, VertexFormat.FLOAT2);
            ByteBuffer data = buffer(6 * layout.stride());
            for (float[] corner : corners()) {
                value.accept(data);
                data.putFloat(corner[0]).putFloat(corner[1]);
            }
            data.flip();
            try (Pipeline pipeline = device.createPipeline(PipelineDesc.of(vertex, COLOR_FRAGMENT, layout)
                    .withDepthTest(false).withCullBackFaces(false));
                 GpuBuffer vertices = device.createBuffer(BufferType.VERTEX, data)) {
                int got = draw(device, 8, pass -> {
                    pass.bindPipeline(pipeline);
                    pass.bindVertexBuffer(vertices);
                    pass.draw(6);
                }, 4)[0];
                expect(recorder, "vertex format " + format, got, expected);
            } finally {
                MemoryUtil.memFree(data);
            }
        });
    }

    private static final String COLOR_FRAGMENT = """
            #version 450
            layout(location = 0) in vec3 vColor;
            layout(location = 0) out vec4 outColor;
            void main() { outColor = vec4(vColor, 1.0); }
            """;

    /**
     * A compact per-instance attribute read from the second instance on, as a chunk's position would be.
     */
    private static void perInstance(GpuDevice device, GpuHarness.Recorder recorder) {
        String vertex = """
                #version 450
                layout(location = 0) in vec2 position;
                layout(location = 1) in uvec2 which;
                layout(location = 2) in vec4 color;
                layout(location = 0) out vec3 vColor;
                void main() { gl_Position = vec4(position, 0.0, 1.0); vColor = which.y == 7u ? color.rgb : vec3(0.0); }
                """;
        VertexLayout mesh = VertexLayout.of(VertexFormat.FLOAT2);
        VertexLayout instance = VertexLayout.of(1, VertexLayout.Rate.INSTANCE, VertexFormat.USHORT2, VertexFormat.UBYTE4_NORM);
        ByteBuffer quad = buffer(6 * mesh.stride());
        for (float[] corner : corners()) quad.putFloat(corner[0]).putFloat(corner[1]);
        quad.flip();
        ByteBuffer instances = buffer(2 * instance.stride());
        instances.putShort((short) 0).putShort((short) 0).putInt(0);
        instances.putShort((short) 1).putShort((short) 7).put((byte) 0).put((byte) 255).put((byte) 0).put((byte) 255);
        instances.flip();
        try (Pipeline pipeline = device.createPipeline(PipelineDesc.of(vertex, COLOR_FRAGMENT, mesh)
                .withExtraLayouts(instance).withDepthTest(false).withCullBackFaces(false));
             GpuBuffer vertices = device.createBuffer(BufferType.VERTEX, quad);
             GpuBuffer perInstance = device.createBuffer(BufferType.VERTEX, instances)) {
            int got = draw(device, 8, pass -> {
                pass.bindPipeline(pipeline);
                pass.bindVertexBuffer(0, vertices);
                pass.bindVertexBuffer(1, perInstance);
                pass.draw(6, 1, 1);
            }, 4)[0];
            expect(recorder, "compact per-instance attributes", got, GREEN);
        } finally {
            MemoryUtil.memFree(quad);
            MemoryUtil.memFree(instances);
        }
    }

    private static float[][] corners() {
        return new float[][]{{-1, -1}, {1, -1}, {1, 1}, {-1, -1}, {1, 1}, {-1, 1}};
    }

    /**
     * Draws the texture over the whole target, {@code u} running from {@code left} to {@code right}, and returns the
     * colours of the given pixels of the middle row.
     */
    private static int[] sample(GpuDevice device, String fragment, GpuTexture texture, int size, float left, float right,
                                int layer, float lod, int... xs) {
        VertexLayout layout = VertexLayout.of(VertexFormat.FLOAT2, VertexFormat.FLOAT3, VertexFormat.FLOAT1);
        ByteBuffer data = buffer(6 * layout.stride());
        for (float[] corner : corners()) {
            data.putFloat(corner[0]).putFloat(corner[1]);
            data.putFloat(corner[0] < 0 ? left : right).putFloat(0.5f - corner[1] * 0.1f).putFloat(layer);
            data.putFloat(lod);
        }
        data.flip();
        try (Pipeline pipeline = device.createPipeline(PipelineDesc.of(VERTEX, fragment, layout)
                .withDepthTest(false).withCullBackFaces(false));
             GpuBuffer vertices = device.createBuffer(BufferType.VERTEX, data)) {
            return draw(device, size, pass -> {
                pass.bindPipeline(pipeline);
                pass.bindTexture(0, texture);
                pass.bindVertexBuffer(vertices);
                pass.draw(6);
            }, xs);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static int[] draw(GpuDevice device, int size, Consumer<RenderPass> body, int... xs) {
        try (RenderTarget target = device.createRenderTarget(size, size, false)) {
            try (RenderPass pass = device.beginPass(target, 0.5f, 0f, 0.5f, 1f)) {
                body.accept(pass);
            }
            ByteBuffer pixels = target.readPixels();
            try {
                int[] colors = new int[xs.length];
                for (int i = 0; i < xs.length; i++) {
                    int at = (size / 2 * size + xs[i]) * 4;
                    colors[i] = (pixels.get(at) & 255) << 16 | (pixels.get(at + 1) & 255) << 8 | (pixels.get(at + 2) & 255);
                }
                return colors;
            } finally {
                MemoryUtil.memFree(pixels);
            }
        }
    }

    private static GpuTexture texture(GpuDevice device, int width, int height, TextureOptions options, int... colors) {
        ByteBuffer data = buffer(width * height * 4);
        for (int color : colors) put(data, color);
        data.flip();
        try {
            return device.createTexture(width, height, data, options);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static ByteBuffer solid(int width, int height, int color) {
        ByteBuffer data = buffer(width * height * 4);
        for (int i = 0; i < width * height; i++) put(data, color);
        return data.flip();
    }

    private static void put(ByteBuffer data, int color) {
        data.put((byte) (color >> 16)).put((byte) (color >> 8)).put((byte) color).put((byte) 255);
    }

    private static ByteBuffer buffer(int size) {
        return MemoryUtil.memAlloc(size).order(ByteOrder.nativeOrder());
    }

    private static int red(int color) {
        return color >> 16 & 255;
    }

    private static int blue(int color) {
        return color & 255;
    }

    private static boolean near(int a, int b) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs((a >> shift & 255) - (b >> shift & 255)) > 3) return false;
        }
        return true;
    }

    private static String hex(int color) {
        return String.format("#%06X", color);
    }

    private static void expect(GpuHarness.Recorder recorder, String name, int got, int wanted) {
        recorder.check(name, near(got, wanted), "got " + hex(got) + ", wanted " + hex(wanted));
    }

    private static void expectThrows(GpuHarness.Recorder recorder, String name, Class<? extends Exception> type, Runnable body) {
        try {
            body.run();
            recorder.check(name, false, "nothing was thrown");
        } catch (Exception e) {
            recorder.check(name, type.isInstance(e), e.toString());
        }
    }
}
