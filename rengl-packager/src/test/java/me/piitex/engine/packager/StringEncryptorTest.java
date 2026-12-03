package me.piitex.engine.packager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.classfile.ClassFile;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A small app is compiled, run, encrypted and run again: it must say the same, and its jar must not hold its strings. */
class StringEncryptorTest {
    private static final String APP = """
            package sample;

            import java.util.function.Supplier;

            public class App {
                public static final String SERVER = "https://secret-constant.example.com/api";
                static final String NUL = "secret-nul\\0after";
                static final String WIDE = "secret-wide \\u00e9\\u4e2d\\ud83d\\ude00 \\ud800";
                final String instance = "secret-instance-field";
                static String assigned;
                static {
                    assigned = SERVER + "/secret-from-static-block";
                }

                interface Licensed {
                    String KEY = "secret-interface-constant";
                    Object COMPUTED = new StringBuilder("secret-interface-initializer").toString();
                }

                record Pair(String left, int right) {}

                enum Colour { RED, GREEN }

                static String choose(String value) {
                    switch (value) {
                        case "secret-case-one": return "first";
                        case "secret-case-two": return "second";
                        default: return "other";
                    }
                }

                static String match(Object value) {
                    return switch (value) {
                        case String s when s.equals("secret-guard") -> "guarded";
                        case Integer i -> "number " + i;
                        default -> "unmatched";
                    };
                }

                public static String run() {
                    StringBuilder out = new StringBuilder();
                    int n = Integer.parseInt("42");
                    out.append(SERVER).append('|').append(NUL).append('|').append(WIDE).append('|');
                    out.append(new App().instance).append('|').append(assigned).append('|');
                    out.append(Licensed.KEY).append('|').append(Licensed.COMPUTED).append('|');
                    out.append("secret-prefix " + n + " secret-middle " + SERVER + n + "\\u0001\\u0002secret-tagged").append('|');
                    out.append(choose("secret-case-two")).append(choose("nope")).append('|');
                    out.append(match("secret-guard")).append(match(7)).append('|');
                    out.append(new Pair("secret-record", n)).append(Colour.GREEN).append(Colour.valueOf("RED")).append('|');
                    Supplier<String> later = () -> "secret-lambda";
                    for (int i = 0; i < 3; i++) out.append(later.get());
                    String a = "secret-identity";
                    out.append('|').append(a == "secret-identity").append(a == other()).append('|');
                    out.append("".isEmpty()).append('|');
                    try {
                        throw new IllegalStateException("secret-exception " + n);
                    } catch (IllegalStateException e) {
                        out.append(e.getMessage());
                    }
                    return out.toString();
                }

                static String other() {
                    return "secret-identity";
                }
            }
            """;

    private static Path compile(Path root, Map<String, String> sources, String... options) throws IOException {
        Path classes = Files.createDirectories(root.resolve("classes"));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-encoding", "UTF-8"));
        args.addAll(List.of(options));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = root.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            args.add(Files.writeString(file, source.getValue()).toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));

        Path jar = root.resolve("app.jar");
        try (OutputStream file = Files.newOutputStream(jar); ZipOutputStream out = new ZipOutputStream(file); Stream<Path> walk = Files.walk(classes)) {
            for (Path path : (Iterable<Path>) walk.filter(Files::isRegularFile).sorted()::iterator) {
                out.putNextEntry(new ZipEntry(classes.relativize(path).toString().replace('\\', '/')));
                out.write(Files.readAllBytes(path));
            }
        }
        return jar;
    }

    private static String call(Path jar, String type) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            return (String) loader.loadClass(type).getMethod("run").invoke(null);
        }
    }

    private static Map<String, byte[]> entries(Path jar) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) entries.put(entry.getName(), zip.getInputStream(entry).readAllBytes());
        }
        return entries;
    }

    @Test
    void theAppSaysTheSameAndItsStringsAreGone(@TempDir Path root) throws Exception {
        Path jar = compile(root, Map.of("sample/App.java", APP));
        Path encrypted = root.resolve("encrypted.jar");

        StringEncryptor.Result result = StringEncryptor.encrypt(jar, encrypted, List.of(jar));

        assertTrue(result.strings() > 15, result.toString());
        assertEquals(call(jar, "sample.App"), call(encrypted, "sample.App"));
        for (Map.Entry<String, byte[]> entry : entries(encrypted).entrySet()) {
            String content = new String(entry.getValue(), StandardCharsets.ISO_8859_1);
            assertFalse(content.contains("secret-"), entry.getKey() + " still holds a string");
            if (entry.getKey().endsWith(".class")) assertEquals(List.of(), ClassFile.of().verify(entry.getValue()), entry.getKey());
        }
    }

    @Test
    void theDecoderIsAddedInTheAppsPackageWithoutItsOwnName(@TempDir Path root) throws Exception {
        Path jar = compile(root, Map.of("sample/App.java", APP));
        Path encrypted = root.resolve("encrypted.jar");

        StringEncryptor.encrypt(jar, encrypted, List.of(jar));

        List<String> added = new ArrayList<>(entries(encrypted).keySet());
        added.removeAll(entries(jar).keySet());
        assertEquals(1, added.size(), added.toString());
        assertTrue(added.getFirst().matches("sample/S[0-9a-f]{8}\\.class"), added.getFirst());
        assertFalse(new String(entries(encrypted).get(added.getFirst()), StandardCharsets.ISO_8859_1).contains("StringDecoder"));
    }

    @Test
    void theLongestStringsFit(@TempDir Path root) throws Exception {
        // 65534 characters is the longest literal javac takes; encrypted, it takes several constants.
        String source = "public class Long { public static String run() { return \"" + "x".repeat(65534) + "\"; } }";
        Path jar = compile(root, Map.of("Long.java", source));
        Path encrypted = root.resolve("encrypted.jar");

        StringEncryptor.encrypt(jar, encrypted, List.of(jar));

        assertEquals("x".repeat(65534), call(encrypted, "Long"));
    }

    @Test
    void classesOlderThanDynamicConstantsAreReported(@TempDir Path root) throws Exception {
        Path jar = compile(root, Map.of("Old.java", "public class Old { public static String run() { return \"plain\"; } }"), "--release", "8");
        Path encrypted = root.resolve("encrypted.jar");

        StringEncryptor.Result result = StringEncryptor.encrypt(jar, encrypted, List.of(jar));

        assertEquals(List.of("Old.class"), result.tooOld());
        assertEquals(0, result.classes());
        assertEquals("plain", call(encrypted, "Old"));
    }

    @Test
    void aSignedJarIsRefused(@TempDir Path root) throws Exception {
        Path jar = root.resolve("signed.jar");
        try (OutputStream file = Files.newOutputStream(jar); ZipOutputStream out = new ZipOutputStream(file)) {
            out.putNextEntry(new ZipEntry("META-INF/APP.SF"));
        }

        IOException refused = assertThrows(IOException.class, () -> StringEncryptor.encrypt(jar, root.resolve("encrypted.jar"), List.of()));
        assertTrue(refused.getMessage().contains("signed"), refused.getMessage());
    }
}
