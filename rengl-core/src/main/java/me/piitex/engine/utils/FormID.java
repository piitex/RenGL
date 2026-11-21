package me.piitex.engine.utils;

import me.piitex.engine.utils.flags.GeneratedClass;
import me.piitex.engine.utils.flags.GeneratedFragments;

/**
 * An identifier with two faces: a packed numeric value for fast equality/hashing
 * (namespace + category + local ID, bit-packed into one long), and a human-readable
 * {@link #getLabel() label} such as {@code "ELEMENT:Button#42"} for anything a person
 * reads, including logs, debuggers, and crash reports.
 * <p>
 * The two use different granularities. The packed numeric form uses a class's fully
 * qualified name as its category key (see {@link FormIDRegistry}) so it stays
 * collision-safe across two classes with the same simple name in different packages.
 * The label uses the short simple name instead, which keeps a log line readable rather
 * than printing {@code me.piitex.engine.ui.overlays.TextOverlay} every time.
 * <p>
 * The packed value is the same on every run for the same category key and local ID, so
 * {@link #rawValue()} is the form to write to a save file. Read it back with
 * {@link FormIDRegistry#restore(long)}. The label is for people only: two classes with
 * the same simple name share a label, so never use it as a key.
 * <p>
 * Layout: namespace in bits 56-63, category in bits 32-55 (24 bits, derived from the
 * category key, see {@link FormIDRegistry}), local ID in bits 0-31 (1 to
 * {@link Integer#MAX_VALUE}).
 * <p>
 * Instances are minted only by {@link FormIDRegistry}. {@link #create} below is
 * package-private to enforce that.
 */
@GeneratedClass(
        prompter = "piitex",
        model = "Gemini 3.1",
        reviewed = true
)
@GeneratedFragments(prompter = "piitex", model = "Claude Opus 5.5", reviewed = false)
public final class FormID {
    static final int MAX_CATEGORY = 0xFFFFFF;

    private final long id;
    private final String label;

    private FormID(long id, String label) {
        this.id = id;
        this.label = label;
    }

    /**
     * Package-private on purpose: only {@link FormIDRegistry} should ever call this.
     */
    static FormID create(int namespace, int category, int localId, String label) {
        return new FormID(pack(namespace, category, localId), label);
    }

    static long pack(int namespace, int category, int localId) {
        return ((long) (namespace & 0xFF) << 56)
                | ((long) (category & MAX_CATEGORY) << 32)
                | (localId & 0xFFFFFFFFL);
    }

    static int namespaceOf(long raw) {
        return (int) ((raw >>> 56) & 0xFF);
    }

    static int categoryOf(long raw) {
        return (int) ((raw >>> 32) & MAX_CATEGORY);
    }

    static int localIdOf(long raw) {
        return (int) raw;
    }

    /**
     * The packed numeric value: namespace in bits 56-63, category in bits 32-55, and local ID in bits 0-31. It is the same on every run, so it is the value to store in a save file; {@link FormIDRegistry#restore(long)} turns it back into a FormID.
     */
    public long rawValue() {
        return id;
    }

    public int getNamespace() {
        return namespaceOf(id);
    }

    public int getCategory() {
        return categoryOf(id);
    }

    public int getLocalId() {
        return localIdOf(id);
    }

    /**
     * A human-readable form such as {@code "ELEMENT:Button#42"}, made up of the namespace name, the class's simple name rather than its fully qualified one, and a decimal local ID. Not unique (two classes can share a simple name), so never store it as a key.
     */
    public String getLabel() {
        return label;
    }

    /**
     * The packed numeric value as zero-padded hex, such as {@code "0x00A3F2C10000002A"}. {@link Long#decode} reads it back.
     */
    public String toHexString() {
        return String.format("0x%016X", id);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        FormID formID = (FormID) o;
        return id == formID.id;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(id);
    }

    /**
     * Returns {@link #getLabel()}. The human-readable form is the default for anything printing a FormID, such as a log line or a debugger's toString. Use {@link #toHexString()} for the raw packed bits.
     */
    @Override
    public String toString() {
        return label;
    }
}
