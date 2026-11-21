package me.piitex.engine.utils;

import me.piitex.engine.utils.flags.GeneratedClass;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mints unique {@link FormID}s for one {@link Namespace}: a category per distinct
 * category key, then sequential local IDs within that category.
 * <p>
 * Every category is tracked under two strings: a collision-safe key (a Class's fully
 * qualified name, when {@link #generate(Class)} is used), and a short display label
 * (that Class's simple name) used only to build {@link FormID#getLabel()}.
 * <p>
 * <b>Stable between runs.</b> A category's code is a hash of its key, not the order it
 * was first seen in, so {@code Goblin.class} gets the same code on every run. Renaming
 * or moving the class changes the key and so the code; {@link #pinCategory} fixes a
 * code by hand when that must not happen. Two keys whose hashes clash in one registry
 * fail loudly the first time both are used, and pinning one of them resolves it.
 * <p>
 * Local IDs count up from 1 per category, so generated IDs only repeat across runs when
 * objects are created in the same order. For a save file, store {@link FormID#rawValue()}
 * and, when loading, rebuild each object's ID with {@link #restore(long)} instead of
 * {@link #generate}. Restored IDs are reserved: {@link #generate} never hands them out
 * again, so objects made after a load never collide with loaded ones. Call
 * {@link #reset()} before loading a second save in the same run.
 */
@GeneratedClass(
        prompter = "piitex",
        model = "Claude Opus 5.5",
        reviewed = false
)
public final class FormIDRegistry {
    private final Namespace namespace;

    private final Map<String, Category> byKey = new ConcurrentHashMap<>();
    private final Map<Integer, Category> byCode = new ConcurrentHashMap<>();

    public FormIDRegistry(Namespace namespace) {
        this.namespace = namespace;
    }

    public Namespace getNamespace() {
        return namespace;
    }

    /**
     * Registers a category key if it isn't known yet and returns its code, the same on every run for the same key. displayLabel is only stored the first time a key is seen.
     *
     * @throws IllegalStateException if another key in this registry already has the code this key hashes to; {@link #pinCategory} one of them
     */
    public int getOrRegisterCategory(String categoryKey, String displayLabel) {
        Category known = byKey.get(categoryKey);
        if (known != null) return known.code;
        return register(categoryKey, displayLabel, hash(categoryKey), false).code;
    }

    /**
     * Registers a class's category ahead of time, so IDs {@link #restore restored} before any {@link #generate} of that class get its readable label.
     */
    public int register(Class<?> type) {
        return getOrRegisterCategory(type.getName(), labelOf(type));
    }

    /**
     * Gives a category key a fixed code instead of its hash, so its IDs survive renaming or moving the class, or so two keys whose hashes clash can live side by side. Call it before the key is used; pinning a key again to the same code does nothing.
     *
     * @param code 0 to 16,777,215
     * @throws IllegalStateException if the key already has a different code, or another key has this one
     */
    public synchronized int pinCategory(String categoryKey, String displayLabel, int code) {
        if (code < 0 || code > FormID.MAX_CATEGORY) {
            throw new IllegalArgumentException("Category code must be 0 to " + FormID.MAX_CATEGORY + ": " + code);
        }
        Category known = byKey.get(categoryKey);
        if (known != null) {
            if (known.code == code) return code;
            throw new IllegalStateException("Category '" + categoryKey + "' already has code " + hex(known.code) + "; pin it before its first use");
        }
        return register(categoryKey, displayLabel, code, true).code;
    }

    /**
     * {@link #pinCategory(String, String, int)} keyed by the class's fully qualified name.
     */
    public int pinCategory(Class<?> type, int code) {
        return pinCategory(type.getName(), labelOf(type), code);
    }

    /**
     * Generates a unique FormID for a category key, using that key as both the collision-safe key and the display label. Prefer {@link #generate(Class)} when you have a Class.
     */
    public FormID generate(String categoryKey) {
        return generate(categoryKey, categoryKey);
    }

    /**
     * Generates a unique FormID using the class's fully qualified name as the category key and its simple name as the label, so {@code me.piitex.engine.ui.overlays.TextOverlay} gets the label "TextOverlay".
     */
    public FormID generate(Class<?> type) {
        return generate(type.getName(), labelOf(type));
    }

    private FormID generate(String categoryKey, String displayLabel) {
        Category category = category(categoryKey, displayLabel);
        return mint(category, category.next());
    }

    /**
     * Mints the FormID with this exact local ID, for games that number their objects themselves. {@link #generate} skips it from then on.
     *
     * @param localId 1 to {@link Integer#MAX_VALUE}
     * @throws IllegalStateException if this registry already handed out that ID in this run
     */
    public FormID claim(Class<?> type, int localId) {
        return claim(type.getName(), labelOf(type), localId);
    }

    /**
     * {@link #claim(Class, int)} for a plain string category key.
     */
    public FormID claim(String categoryKey, int localId) {
        return claim(categoryKey, categoryKey, localId);
    }

    private FormID claim(String categoryKey, String displayLabel, int localId) {
        Category category = category(categoryKey, displayLabel);
        category.claim(localId);
        return mint(category, localId);
    }

    /**
     * Rebuilds a FormID from a {@link FormID#rawValue()} read back from a save, and reserves it so {@link #generate} never hands it out again. The label uses the category's simple name when its class has been seen this run (through {@link #generate}, {@link #register} or {@link #pinCategory}), otherwise the category's hex code.
     *
     * @throws IllegalArgumentException if the value belongs to another namespace or has no valid local ID
     * @throws IllegalStateException    if this ID was already handed out in this run; call {@link #reset()} before loading a second save
     */
    public FormID restore(long rawValue) {
        if (FormID.namespaceOf(rawValue) != namespace.value()) {
            throw new IllegalArgumentException("FormID " + String.format("0x%016X", rawValue) + " is in namespace " + FormID.namespaceOf(rawValue) + ", not " + namespace + " (" + namespace.value() + ")");
        }
        int code = FormID.categoryOf(rawValue);
        Category category = byCode.get(code);
        if (category == null) category = placeholder(code);
        int localId = FormID.localIdOf(rawValue);
        category.claim(localId);
        return mint(category, localId);
    }

    /**
     * Forgets every ID handed out so far, so numbering starts again at 1 and saved IDs can be restored again. Categories and pins stay. Only call it when nothing holding an old ID from this registry is still in use, such as right before loading a save.
     */
    public void reset() {
        for (Category category : byCode.values()) category.reset();
    }

    private Category category(String categoryKey, String displayLabel) {
        Category known = byKey.get(categoryKey);
        if (known != null) return known;
        return register(categoryKey, displayLabel, hash(categoryKey), false);
    }

    private synchronized Category register(String key, String label, int code, boolean pinned) {
        Category known = byKey.get(key);
        if (known != null) return known;
        Category holder = byCode.get(code);
        if (holder != null) {
            if (holder.key != null) {
                throw new IllegalStateException("Category keys '" + holder.key + "' and '" + key + "' both " + (pinned ? "use" : "hash to") + " code " + hex(code)
                        + " in namespace " + namespace + "; give one of them a fixed code with pinCategory before either is used");
            }
            // IDs with this code were restored before their class was seen; this key owns them now.
            holder.key = key;
            holder.label = label;
            byKey.put(key, holder);
            return holder;
        }
        Category category = new Category(code, key, label);
        byCode.put(code, category);
        byKey.put(key, category);
        return category;
    }

    private synchronized Category placeholder(int code) {
        return byCode.computeIfAbsent(code, c -> new Category(c, null, null));
    }

    private FormID mint(Category category, int localId) {
        String shown = category.label != null ? category.label : hex(category.code);
        return FormID.create(namespace.value(), category.code, localId, namespace.name() + ":" + shown + "#" + localId);
    }

    private static String labelOf(Class<?> type) {
        String simpleName = type.getSimpleName();
        // Anonymous classes return "" from getSimpleName(), so fall back to the full name.
        return simpleName.isEmpty() ? type.getName() : simpleName;
    }

    private static String hex(int code) {
        return String.format("0x%06X", code);
    }

    /**
     * FNV-1a over the key's UTF-8 bytes, folded to 24 bits. Fixed here rather than String.hashCode so the codes are this class's own contract.
     */
    static int hash(String key) {
        int h = 0x811C9DC5;
        for (byte b : key.getBytes(StandardCharsets.UTF_8)) {
            h ^= b & 0xFF;
            h *= 0x01000193;
        }
        return (h >>> 24) ^ (h & FormID.MAX_CATEGORY);
    }

    private static final class Category {
        final int code;
        volatile String key;
        volatile String label;
        // Every local ID below next has been handed out. Claimed IDs at or above next wait here until next passes them.
        private long next = 1;
        private final Set<Integer> claimed = new HashSet<>();

        Category(int code, String key, String label) {
            this.code = code;
            this.key = key;
            this.label = label;
        }

        synchronized int next() {
            while (claimed.remove((int) next)) next++;
            if (next > Integer.MAX_VALUE) {
                throw new IllegalStateException("Maximum ID limit (" + Integer.MAX_VALUE + ") for category '" + key + "' exceeded.");
            }
            return (int) next++;
        }

        synchronized void claim(int localId) {
            if (localId < 1) throw new IllegalArgumentException("Local ID must be 1 or more: " + localId);
            if (localId < next || !claimed.add(localId)) {
                throw new IllegalStateException("FormID " + (label != null ? label : hex(code)) + "#" + localId + " was already handed out in this run");
            }
        }

        synchronized void reset() {
            next = 1;
            claimed.clear();
        }
    }
}
