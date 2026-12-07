package me.piitex.engine.render3d;

/**
 * The type of one vertex attribute. Every format is a multiple of four bytes long, so the attributes of a
 * {@link VertexLayout} stay aligned however they are mixed.
 * <p>
 * The shader's type follows the format: {@code float} and {@code vec} for the floats and the normalized ones,
 * {@code uint} and {@code uvec} for the other whole numbers. Byte and short attributes are read in the machine's byte
 * order, which is what a {@link java.nio.ByteBuffer} in {@link java.nio.ByteOrder#nativeOrder()} writes.
 */
public enum VertexFormat {
    FLOAT1(1, Type.FLOAT, false),
    FLOAT2(2, Type.FLOAT, false),
    FLOAT3(3, Type.FLOAT, false),
    FLOAT4(4, Type.FLOAT, false),
    /**
     * Four bytes read as 0 to 1: a colour.
     */
    UBYTE4_NORM(4, Type.UNSIGNED_BYTE, true),
    /**
     * Four bytes read as -1 to 1: a normal or tangent.
     */
    BYTE4_NORM(4, Type.BYTE, true),
    /**
     * Two unsigned shorts read as 0 to 1: a texture coordinate.
     */
    USHORT2_NORM(2, Type.UNSIGNED_SHORT, true),
    USHORT4_NORM(4, Type.UNSIGNED_SHORT, true),
    /**
     * Two shorts read as -1 to 1.
     */
    SHORT2_NORM(2, Type.SHORT, true),
    SHORT4_NORM(4, Type.SHORT, true),
    /**
     * Four bytes read as whole numbers, 0 to 255.
     */
    UBYTE4(4, Type.UNSIGNED_BYTE, false),
    /**
     * Two shorts read as whole numbers, 0 to 65535.
     */
    USHORT2(2, Type.UNSIGNED_SHORT, false),
    USHORT4(4, Type.UNSIGNED_SHORT, false),
    /**
     * One 32-bit unsigned number, for packing several values into: a {@code uint} in the shader.
     */
    UINT1(1, Type.UNSIGNED_INT, false),
    UINT2(2, Type.UNSIGNED_INT, false),
    UINT3(3, Type.UNSIGNED_INT, false),
    UINT4(4, Type.UNSIGNED_INT, false);

    /**
     * What each component is stored as.
     */
    public enum Type {
        FLOAT(4), BYTE(1), UNSIGNED_BYTE(1), SHORT(2), UNSIGNED_SHORT(2), UNSIGNED_INT(4);

        public final int byteSize;

        Type(int byteSize) {
            this.byteSize = byteSize;
        }
    }

    public final int components;
    public final Type type;
    /**
     * Whether whole numbers are scaled to 0..1 (unsigned) or -1..1 (signed) when the shader reads them.
     */
    public final boolean normalized;

    VertexFormat(int components, Type type, boolean normalized) {
        this.components = components;
        this.type = type;
        this.normalized = normalized;
    }

    /**
     * Whether the shader reads whole numbers: {@code uint} or {@code uvec}.
     */
    public boolean integer() {
        return type != Type.FLOAT && !normalized;
    }

    public int byteSize() {
        return components * type.byteSize;
    }
}
