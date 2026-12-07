package me.piitex.engine.render3d.gl;

import me.piitex.engine.render3d.GpuTexture;
import me.piitex.engine.render3d.TextureOptions;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.util.Objects;

import static org.lwjgl.opengl.GL11C.*;
import static org.lwjgl.opengl.GL12C.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL12C.GL_UNPACK_IMAGE_HEIGHT;
import static org.lwjgl.opengl.GL12C.glTexImage3D;
import static org.lwjgl.opengl.GL12C.glTexSubImage3D;
import static org.lwjgl.opengl.GL13C.*;
import static org.lwjgl.opengl.GL14C.GL_MIRRORED_REPEAT;
import static org.lwjgl.opengl.GL30C.*;

final class GlTexture implements GpuTexture {
    private final int width, height, mipLevels;
    private int layers = 1;
    /**
     * {@code GL_TEXTURE_2D}, {@code GL_TEXTURE_2D_ARRAY} or {@code GL_TEXTURE_CUBE_MAP}.
     */
    final int target;
    private final boolean owned;
    private boolean floatPixels;
    int id;

    /**
     * A 2D texture.
     */
    GlTexture(int width, int height, ByteBuffer rgba, TextureOptions options, float anisotropy) {
        if (rgba.remaining() < width * height * 4) throw new IllegalArgumentException("Not enough pixel data");
        this.width = width;
        this.height = height;
        this.target = GL_TEXTURE_2D;
        this.owned = true;
        this.mipLevels = options.mipmaps() ? 32 - Integer.numberOfLeadingZeros(Math.max(width, height)) : 1;
        id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        if (options.mipmaps()) glGenerateMipmap(GL_TEXTURE_2D);
        applyOptions(GL_TEXTURE_2D, options, anisotropy);
        glBindTexture(GL_TEXTURE_2D, 0);
    }

    /**
     * A 2D array texture, one buffer for each layer.
     */
    GlTexture(int width, int height, ByteBuffer[] pictures, TextureOptions options, float anisotropy) {
        for (ByteBuffer picture : pictures) {
            if (picture.remaining() < width * height * 4) throw new IllegalArgumentException("Not enough pixel data");
        }
        this.width = width;
        this.height = height;
        this.layers = pictures.length;
        this.target = GL_TEXTURE_2D_ARRAY;
        this.owned = true;
        this.mipLevels = options.mipmaps() ? 32 - Integer.numberOfLeadingZeros(Math.max(width, height)) : 1;
        id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D_ARRAY, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, 0);
        glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, GL_RGBA8, width, height, layers, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        for (int layer = 0; layer < layers; layer++) {
            glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, layer, width, height, 1, GL_RGBA, GL_UNSIGNED_BYTE, pictures[layer]);
        }
        if (options.mipmaps()) glGenerateMipmap(GL_TEXTURE_2D_ARRAY);
        applyOptions(GL_TEXTURE_2D_ARRAY, options, anisotropy);
        glBindTexture(GL_TEXTURE_2D_ARRAY, 0);
    }

    private static void applyOptions(int target, TextureOptions options, float anisotropy) {
        boolean linearMin = options.minFilter() == TextureOptions.Filter.LINEAR;
        int min = switch (options.mipFilter()) {
            case NONE -> linearMin ? GL_LINEAR : GL_NEAREST;
            case NEAREST -> linearMin ? GL_LINEAR_MIPMAP_NEAREST : GL_NEAREST_MIPMAP_NEAREST;
            case LINEAR -> linearMin ? GL_LINEAR_MIPMAP_LINEAR : GL_NEAREST_MIPMAP_LINEAR;
        };
        int wrap = switch (options.wrap()) {
            case REPEAT -> GL_REPEAT;
            case MIRRORED_REPEAT -> GL_MIRRORED_REPEAT;
            case CLAMP_TO_EDGE -> GL_CLAMP_TO_EDGE;
        };
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, min);
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, options.magFilter() == TextureOptions.Filter.LINEAR ? GL_LINEAR : GL_NEAREST);
        glTexParameteri(target, GL_TEXTURE_WRAP_S, wrap);
        glTexParameteri(target, GL_TEXTURE_WRAP_T, wrap);
        if (options.mipmaps() && options.anisotropic()) applyAnisotropy(target, anisotropy);
    }

    /**
     * A 2D texture of 16-bit floats, with repeat wrapping.
     */
    GlTexture(int width, int height, java.nio.FloatBuffer rgba, boolean mipmaps, float anisotropy) {
        if (rgba.remaining() < width * height * 4) throw new IllegalArgumentException("Not enough pixel data");
        this.width = width;
        this.height = height;
        this.target = GL_TEXTURE_2D;
        this.owned = true;
        this.floatPixels = true;
        this.mipLevels = mipmaps ? 32 - Integer.numberOfLeadingZeros(Math.max(width, height)) : 1;
        id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glTexImage2D(GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL30C.GL_RGBA16F, width, height, 0, GL_RGBA, GL_FLOAT, rgba);
        if (mipmaps) glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, mipmaps ? GL_LINEAR_MIPMAP_LINEAR : GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
        if (mipmaps) applyAnisotropy(GL_TEXTURE_2D, anisotropy);
        glBindTexture(GL_TEXTURE_2D, 0);
    }

    /**
     * A cube texture with edge clamping.
     */
    GlTexture(int size, ByteBuffer[] faces, boolean mipmaps, float anisotropy) {
        if (faces.length != 6) throw new IllegalArgumentException("A cube texture needs six faces");
        this.width = size;
        this.height = size;
        this.target = GL_TEXTURE_CUBE_MAP;
        this.owned = true;
        this.mipLevels = mipmaps ? 32 - Integer.numberOfLeadingZeros(size) : 1;
        id = glGenTextures();
        glBindTexture(GL_TEXTURE_CUBE_MAP, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        for (int face = 0; face < 6; face++) {
            if (faces[face].remaining() < size * size * 4) throw new IllegalArgumentException("Not enough pixel data in face " + face);
            glTexImage2D(GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, 0, GL_RGBA8, size, size, 0, GL_RGBA, GL_UNSIGNED_BYTE, faces[face]);
        }
        if (mipmaps) glGenerateMipmap(GL_TEXTURE_CUBE_MAP);
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MIN_FILTER, mipmaps ? GL_LINEAR_MIPMAP_LINEAR : GL_LINEAR);
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_CUBE_MAP, org.lwjgl.opengl.GL12C.GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);
        if (mipmaps) applyAnisotropy(GL_TEXTURE_CUBE_MAP, anisotropy);
        glBindTexture(GL_TEXTURE_CUBE_MAP, 0);
    }

    /**
     * Another name for a texture someone else owns, such as a render target's colour image. Closing it frees nothing.
     */
    GlTexture(int existing, int width, int height) {
        this.width = width;
        this.height = height;
        this.target = GL_TEXTURE_2D;
        this.owned = false;
        this.mipLevels = 1;
        this.id = existing;
    }

    @Override
    public void update(ByteBuffer rgba) {
        if (!owned || target != GL_TEXTURE_2D || floatPixels) throw new UnsupportedOperationException("This texture can not be updated");
        if (rgba.remaining() < width * height * 4) throw new IllegalArgumentException("Not enough pixel data");
        // A pass binds its textures as it goes and this runs between two of them, so put back what the active unit had.
        int previous = glGetInteger(GL_TEXTURE_BINDING_2D);
        glBindTexture(GL_TEXTURE_2D, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        if (mipLevels > 1) glGenerateMipmap(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, previous);
    }

    @Override
    public void updateLayer(int layer, ByteBuffer rgba) {
        Objects.checkIndex(layer, layers);
        if (target != GL_TEXTURE_2D_ARRAY) {
            update(rgba);
            return;
        }
        if (id == 0) throw new IllegalStateException("The texture is closed");
        if (rgba.remaining() < width * height * 4) throw new IllegalArgumentException("Not enough pixel data");
        int previous = glGetInteger(GL_TEXTURE_BINDING_2D_ARRAY);
        glBindTexture(GL_TEXTURE_2D_ARRAY, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, 0);
        glTexSubImage3D(GL_TEXTURE_2D_ARRAY, 0, 0, 0, layer, width, height, 1, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        glBindTexture(GL_TEXTURE_2D_ARRAY, previous);
        if (mipLevels > 1) shrinkLayer(layer);
    }

    /**
     * Remakes one layer's smaller levels by shrinking each into the next. {@code glGenerateMipmap} would redo every
     * layer of the array.
     */
    private void shrinkLayer(int layer) {
        int previousRead = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int previousDraw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor = glIsEnabled(GL_SCISSOR_TEST); // a blit is clipped by it
        glDisable(GL_SCISSOR_TEST);
        int read = glGenFramebuffers(), draw = glGenFramebuffers();
        glBindFramebuffer(GL_READ_FRAMEBUFFER, read);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, draw);
        int w = width, h = height;
        for (int level = 1; level < mipLevels; level++) {
            int nextW = Math.max(1, w / 2), nextH = Math.max(1, h / 2);
            glFramebufferTextureLayer(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, id, level - 1, layer);
            glFramebufferTextureLayer(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, id, level, layer);
            glBlitFramebuffer(0, 0, w, h, 0, 0, nextW, nextH, GL_COLOR_BUFFER_BIT, GL_LINEAR);
            w = nextW;
            h = nextH;
        }
        glBindFramebuffer(GL_READ_FRAMEBUFFER, previousRead);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousDraw);
        glDeleteFramebuffers(read);
        glDeleteFramebuffers(draw);
        if (scissor) glEnable(GL_SCISSOR_TEST);
    }

    @Override
    public int layers() {
        return layers;
    }

    static void applyAnisotropy(int target, float level) {
        if (level > 1f && GL.getCapabilities().GL_EXT_texture_filter_anisotropic) {
            glTexParameterf(target, EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT, level);
        }
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public int mipLevels() {
        return mipLevels;
    }

    @Override
    public void close() {
        if (owned && id != 0) glDeleteTextures(id);
        id = 0;
    }
}
