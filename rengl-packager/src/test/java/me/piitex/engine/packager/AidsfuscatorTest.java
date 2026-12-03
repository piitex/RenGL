package me.piitex.engine.packager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The configuration the packager gives Aidsfuscator, and, where it has been downloaded, an app hardened with it and run. */
class AidsfuscatorTest {
    /** A library the app is compiled against, so renaming is not the only way its call would break. */
    private static final Map<String, String> LIB = Map.of(
            "lib/Runner.java", """
                    package lib;
                    public interface Runner {
                        String run(int x);
                    }
                    """);

    private static final Map<String, String> APP = Map.of(
            "app/Impl.java", """
                    package app;

                    public class Impl implements lib.Runner {
                        public String run(int x) {
                            return greeting() + x + "-" + Mode.FAST;
                        }

                        private String greeting() {
                            return "hello ";
                        }

                        enum Mode { FAST, SLOW }
                    }
                    """,
            "app/Main.java", """
                    package app;

                    public class Main {
                        public static String run() {
                            return new Impl().run(7);
                        }

                        public static void main(String[] args) {
                        }
                    }
                    """);

    private static Path jar(Path root, String name, Map<String, String> sources, Path... classpath) throws IOException {
        Path classes = Files.createDirectories(root.resolve(name + "-classes"));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-encoding", "UTF-8", "-g"));
        if (classpath.length > 0) args.addAll(List.of("-cp", classpath[0].toString()));
        for (var source : sources.entrySet()) {
            Path file = root.resolve(name + "-src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            args.add(Files.writeString(file, source.getValue()).toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));

        Path jar = root.resolve(name + ".jar");
        try (OutputStream file = Files.newOutputStream(jar); ZipOutputStream out = new ZipOutputStream(file); Stream<Path> walk = Files.walk(classes)) {
            for (Path path : (Iterable<Path>) walk.filter(Files::isRegularFile).sorted()::iterator) {
                out.putNextEntry(new ZipEntry(classes.relativize(path).toString().replace('\\', '/')));
                out.write(Files.readAllBytes(path));
            }
        }
        return jar;
    }

    private static String call(Path jar, Path lib) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL(), lib.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            return (String) loader.loadClass("app.Main").getMethod("run").invoke(null);
        }
    }

    @Test
    void theConfigurationNeverRenamesOrTrims(@TempDir Path root) {
        Path in = root.resolve("app.jar");
        Path out = root.resolve("hardened.jar");
        Path libs = root.resolve("libs");

        String config = Aidsfuscator.config(in, out, libs);

        assertTrue(config.contains("\"in\": \"" + in.toString().replace('\\', '/') + "\""), config);
        assertTrue(config.contains("\"out\": \"" + out.toString().replace('\\', '/') + "\""), config);
        assertTrue(config.contains("\"libs\": \"" + libs.toString().replace('\\', '/') + "\""), config);
        // Off because they change a name, a signature or a modifier, which something outside this run may rely on.
        for (String off : List.of("trim", "renameFields", "renameMethods", "renameClasses", "methodSalting", "classSalting")) {
            assertTrue(config.contains("\"" + off + "\": { \"enabled\": false"), off + " should be off: " + config);
        }
        for (String on : List.of("fixConstants", "integerEncrypt", "encryptStrings",
                "flowInts", "controlFlowFlatten", "controlFlowShuffle", "cleanDeadCode", "referenceObfuscate", "hashIntegrity")) {
            assertTrue(config.contains("\"" + on + "\": { \"enabled\": true"), on + " should be on: " + config);
        }
    }

    @Test
    void onlyTheExpectedDownloadIsUnpacked(@TempDir Path root) throws Exception {
        Path archive = root.resolve("release.zip");
        try (OutputStream file = Files.newOutputStream(archive); ZipOutputStream out = new ZipOutputStream(file)) {
            for (String name : List.of("v" + Aidsfuscator.VERSION + "/aidsfuscator.jar", "v" + Aidsfuscator.VERSION + "/aidsfuscator-api.jar",
                    "v" + Aidsfuscator.VERSION + "/workspace/config.json")) {
                out.putNextEntry(new ZipEntry(name));
                out.write(name.getBytes(StandardCharsets.UTF_8));
            }
        }
        Path dir = Files.createDirectories(root.resolve("dir"));

        // unpack() checks against Aidsfuscator.SHA_256 (a field, not a parameter), so a mismatching archive is refused here too.
        IOException refused = assertThrows(IOException.class, () -> Aidsfuscator.unpack(archive, dir));
        assertTrue(refused.getMessage().contains("SHA-256"), refused.getMessage());
        assertEquals(0, dir.toFile().list().length);
    }

    @Test
    void anUnpackedProgramIsFoundByItsFolder(@TempDir Path root) throws Exception {
        Path folder = Files.createDirectories(root.resolve("unpacked"));
        Path program = Files.writeString(folder.resolve("aidsfuscator.jar"), "not really a jar");

        assertEquals(program, Aidsfuscator.program(folder, root.resolve("unused-cache")));
        assertEquals(program, Aidsfuscator.program(program, root.resolve("unused-cache")));

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> Aidsfuscator.program(root.resolve("empty"), root.resolve("unused-cache")));
        assertTrue(refused.getMessage().contains("--aidsfuscator"), refused.getMessage());
    }

    @Test
    void aHardenedAppBehavesTheSameAndIsNotJustTheInput(@TempDir Path root) throws Exception {
        Path cache = Path.of(System.getProperty("user.home"), ".rengl", "aidsfuscator", Aidsfuscator.VERSION, "aidsfuscator.jar");
        assumeTrue(Files.isRegularFile(cache), "Aidsfuscator has not been downloaded");

        Path lib = jar(root, "lib", LIB);
        Path app = jar(root, "app", APP, lib);
        String before = call(app, lib);

        Path libs = Files.createDirectories(root.resolve("libs"));
        Files.copy(lib, libs.resolve(lib.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        Path hardened = root.resolve("hardened.jar");
        Path work = Files.createDirectories(root.resolve("work"));

        Aidsfuscator.run(cache, app, hardened, libs, work);

        assertEquals(before, call(hardened, lib), "app.Main.run() must return what it did before hardening");
        assertFalse(Files.size(hardened) == Files.size(app), "the hardened jar should not be the same size as the input jar");
        assertTrue(Files.isRegularFile(work.resolve("workspace").resolve("config.json")));
    }

    /**
     * Run after {@link StringEncryptor}, which turns some strings into a dynamic constant: a real build hit this, since
     * {@code translateConcat} tried to read every piece of {@code app.Impl.run}'s string concatenation as a literal.
     */
    @Test
    void aHardenedAppBehavesTheSameAfterItsStringsAreAlreadyEncrypted(@TempDir Path root) throws Exception {
        Path cache = Path.of(System.getProperty("user.home"), ".rengl", "aidsfuscator", Aidsfuscator.VERSION, "aidsfuscator.jar");
        assumeTrue(Files.isRegularFile(cache), "Aidsfuscator has not been downloaded");

        Path lib = jar(root, "lib", LIB);
        Path app = jar(root, "app", APP, lib);
        String before = call(app, lib);

        Path encrypted = root.resolve("encrypted.jar");
        StringEncryptor.encrypt(app, encrypted, List.of(app, lib));
        assertEquals(before, call(encrypted, lib), "encrypting strings alone must not change what run() returns");

        Path libs = Files.createDirectories(root.resolve("libs"));
        Files.copy(lib, libs.resolve(lib.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        Path hardened = root.resolve("hardened.jar");
        Path work = Files.createDirectories(root.resolve("work"));

        Aidsfuscator.run(cache, encrypted, hardened, libs, work);

        assertEquals(before, call(hardened, lib), "app.Main.run() must still return what it did before either pass");
    }
}
