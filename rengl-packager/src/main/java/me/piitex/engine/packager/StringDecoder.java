package me.piitex.engine.packager;

import java.lang.invoke.MethodHandles;

/**
 * Decrypts the strings of an app packaged with {@code --encrypt-strings}. {@link StringEncryptor} copies this class into
 * the app's jar under another name, so it must stay self-contained: no other classes of the packager, no nested classes
 * and no lambdas.
 */
public final class StringDecoder {
    private StringDecoder() {
    }

    /**
     * The bootstrap of an encrypted constant. The JVM calls it the first time a constant is used and keeps the result, so
     * each string is decrypted once.
     */
    public static String decode(MethodHandles.Lookup lookup, String name, Class<?> type, long seed, String... chunks) {
        int length = 0;
        for (String chunk : chunks) length += chunk.length();
        char[] text = new char[length];
        int at = 0;
        for (String chunk : chunks) {
            chunk.getChars(0, chunk.length(), text, at);
            at += chunk.length();
        }
        scramble(seed, text);
        // Literals are interned, and code may compare them with ==.
        return new String(text).intern();
    }

    /** XORs the text with a stream made from the seed (SplitMix64). Done twice, it gives the text back. */
    static void scramble(long seed, char[] text) {
        long state = seed;
        long block = 0;
        for (int i = 0; i < text.length; i++) {
            if ((i & 3) == 0) {
                state += 0x9E3779B97F4A7C15L;
                long z = state;
                z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
                z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
                block = z ^ (z >>> 31);
            }
            text[i] ^= (char) (block >>> ((i & 3) * 16));
        }
    }
}
