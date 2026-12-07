package me.piitex.engine.render3d;

import java.util.Objects;

/**
 * How a texture is sampled, for {@link GpuDevice#createTexture(int, int, java.nio.ByteBuffer, TextureOptions)} and
 * {@link GpuDevice#createTextureArray(int, int, java.nio.ByteBuffer[], TextureOptions)}. Textures made without options
 * stay as they always were: {@link #linear} with or without mipmaps.
 *
 * @param minFilter   how a texel is picked when the texture is drawn smaller than it is
 * @param magFilter   how a texel is picked when it is drawn larger
 * @param mipFilter   whether there are smaller versions of the picture, and how they are chosen between
 * @param wrap        what a texture coordinate outside 0 to 1 reads
 * @param anisotropic keep detail in a surface seen at a slant, at the level of {@link GpuDevice#maxAnisotropy()}. Only
 *                    with mipmaps. Drivers may smooth a texture's pixels together where it applies
 */
public record TextureOptions(Filter minFilter, Filter magFilter, MipFilter mipFilter, Wrap wrap, boolean anisotropic) {

    public enum Filter {
        /**
         * The one closest texel: hard edged pixels.
         */
        NEAREST,
        /**
         * A blend of the four closest texels.
         */
        LINEAR
    }

    public enum MipFilter {
        /**
         * No mipmaps.
         */
        NONE,
        /**
         * Mipmaps, reading the one closest level.
         */
        NEAREST,
        /**
         * Mipmaps, blending the two closest levels.
         */
        LINEAR
    }

    public enum Wrap {
        REPEAT,
        MIRRORED_REPEAT,
        /**
         * The edge texel carries on outwards.
         */
        CLAMP_TO_EDGE
    }

    public TextureOptions {
        Objects.requireNonNull(minFilter);
        Objects.requireNonNull(magFilter);
        Objects.requireNonNull(mipFilter);
        Objects.requireNonNull(wrap);
    }

    /**
     * Smooth filtering and repeat wrapping: what a texture made without options gets.
     */
    public static TextureOptions linear(boolean mipmaps) {
        return new TextureOptions(Filter.LINEAR, Filter.LINEAR, mipmaps ? MipFilter.LINEAR : MipFilter.NONE,
                Wrap.REPEAT, mipmaps);
    }

    /**
     * Hard edged pixels up close and far away, repeat wrapping. With mipmaps the two closest levels are still blended,
     * so a distant surface neither shimmers nor changes level in a visible line.
     */
    public static TextureOptions nearest(boolean mipmaps) {
        return new TextureOptions(Filter.NEAREST, Filter.NEAREST, mipmaps ? MipFilter.LINEAR : MipFilter.NONE,
                Wrap.REPEAT, false);
    }

    public boolean mipmaps() {
        return mipFilter != MipFilter.NONE;
    }

    public TextureOptions withMinFilter(Filter filter) {
        return new TextureOptions(filter, magFilter, mipFilter, wrap, anisotropic);
    }

    public TextureOptions withMagFilter(Filter filter) {
        return new TextureOptions(minFilter, filter, mipFilter, wrap, anisotropic);
    }

    public TextureOptions withMipFilter(MipFilter filter) {
        return new TextureOptions(minFilter, magFilter, filter, wrap, anisotropic);
    }

    public TextureOptions withWrap(Wrap wrap) {
        return new TextureOptions(minFilter, magFilter, mipFilter, wrap, anisotropic);
    }

    public TextureOptions withAnisotropic(boolean anisotropic) {
        return new TextureOptions(minFilter, magFilter, mipFilter, wrap, anisotropic);
    }
}
