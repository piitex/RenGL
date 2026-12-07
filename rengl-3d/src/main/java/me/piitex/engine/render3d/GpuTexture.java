package me.piitex.engine.render3d;

/**
 * A texture on the GPU. One made from RGBA8 pixels is sampled with linear filtering and repeat wrapping, and trilinear
 * filtering when it has mipmaps, unless it was made with other {@link TextureOptions}.
 */
public interface GpuTexture extends AutoCloseable {
    int width();

    int height();

    /**
     * The number of levels of detail: 1 for a texture without mipmaps, otherwise down to one pixel.
     */
    int mipLevels();

    /**
     * The number of pictures in a texture made with {@link GpuDevice#createTextureArray}, and 1 for any other.
     */
    default int layers() {
        return 1;
    }

    /**
     * Replaces one layer of an array texture, and rebuilds that layer's mipmaps if it has them: an animated tile. The
     * other layers keep their pictures. As safe to call as {@link #update}, which is the same thing as layer 0 of an
     * ordinary texture.
     *
     * @param rgba {@code width * height * 4} bytes of tightly packed RGBA8, top row first, from the buffer's position
     * @throws UnsupportedOperationException for a texture that can not be written
     * @throws IndexOutOfBoundsException     for a layer the texture does not have
     */
    default void updateLayer(int layer, java.nio.ByteBuffer rgba) {
        java.util.Objects.checkIndex(layer, layers());
        update(rgba);
    }

    /**
     * Replaces the whole picture, same size and format as it was made with, and rebuilds the mipmaps if it has them.
     * Meant for a texture that changes every frame, such as a screen: it costs one copy of the picture, not a new
     * texture. Safe to call while earlier frames are still on the GPU, and the next draw sees the new picture.
     *
     * @param rgba {@code width * height * 4} bytes of tightly packed RGBA8, top row first, from the buffer's position
     * @throws UnsupportedOperationException for a texture that can not be written (a render target's, a cube map, a
     *                                       floating point one) or an array texture, which takes
     *                                       {@link #updateLayer}
     */
    default void update(java.nio.ByteBuffer rgba) {
        throw new UnsupportedOperationException("This texture can not be updated");
    }

    @Override
    void close();
}
