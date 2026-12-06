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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The rules the packager gives ProGuard, and, where ProGuard has been downloaded, an app renamed with them and run. */
class ObfuscatorTest {
    /** Stand-ins for the two engine types the rules name, as a library the app is compiled against. */
    private static final Map<String, String> ENGINE = Map.of(
            "me/piitex/engine/property/Property.java", """
                    package me.piitex.engine.property;

                    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                    public @interface Property {
                    }
                    """,
            "me/piitex/engine/entity/Component.java", """
                    package me.piitex.engine.entity;

                    public abstract class Component {
                    }
                    """);

    private static final Map<String, String> APP = Map.of(
            "sample/app/Main.java", """
                    package sample.app;

                    import sample.hidden.LicenseChecker;

                    public class Main {
                        public static void main(String[] args) {
                        }

                        public static String run() throws Exception {
                            StringBuilder out = new StringBuilder(new LicenseChecker().checkExpiry());
                            out.append(Mode.valueOf("FAST")).append(new Health().maximum);
                            out.append(Class.forName("sample.hidden.LicenseChecker").getDeclaredConstructor().newInstance() != null);
                            for (Greeter greeter : java.util.ServiceLoader.load(Greeter.class, Main.class.getClassLoader())) out.append(greeter.greet());
                            try (var in = Banner.class.getResourceAsStream("banner.txt")) {
                                out.append(new String(in.readAllBytes()));
                            }
                            return out.toString();
                        }

                        enum Mode { FAST, SLOW }
                    }
                    """,
            "sample/app/Greeter.java", "package sample.app; public interface Greeter { String greet(); }",
            "sample/app/Hello.java", "package sample.app; public class Hello implements Greeter { public String greet() { return \"hello\"; } }",
            "sample/app/Banner.java", "package sample.app; public class Banner { }",
            "sample/app/Health.java", """
                    package sample.app;

                    public class Health extends me.piitex.engine.entity.Component {
                        @me.piitex.engine.property.Property public int maximum = 100;
                        private int secretCounter = 3;

                        public int secretTotal() {
                            return maximum + secretCounter;
                        }
                    }
                    """,
            "sample/hidden/LicenseChecker.java", """
                    package sample.hidden;

                    public class LicenseChecker {
                        public String checkExpiry() {
                            int daysRemaining = 30;
                            return "days " + daysRemaining;
                        }
                    }
                    """);

    private static final Map<String, String> RESOURCES = Map.of(
            "sample/app/banner.txt", "banner",
            "META-INF/services/sample.app.Greeter", "# greets\nsample.app.Hello\n");

    private static Path jar(Path root, String name, Map<String, String> sources, Map<String, String> resources, Path... classpath) throws IOException {
        Path classes = Files.createDirectories(root.resolve(name + "-classes"));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-encoding", "UTF-8", "-g"));
        if (classpath.length > 0) args.addAll(List.of("-cp", classpath[0].toString()));
        for (var source : sources.entrySet()) {
            Path file = root.resolve(name + "-src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            args.add(Files.writeString(file, source.getValue()).toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));
        for (var resource : resources.entrySet()) {
            Path file = classes.resolve(resource.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, resource.getValue());
        }

        Path jar = root.resolve(name + ".jar");
        try (OutputStream file = Files.newOutputStream(jar); ZipOutputStream out = new ZipOutputStream(file); Stream<Path> walk = Files.walk(classes)) {
            for (Path path : (Iterable<Path>) walk.filter(Files::isRegularFile).sorted()::iterator) {
                out.putNextEntry(new ZipEntry(classes.relativize(path).toString().replace('\\', '/')));
                out.write(Files.readAllBytes(path));
            }
        }
        return jar;
    }

    private static Obfuscator.Job job(Path root, Path app, Path engine, List<Path> rules) {
        return new Obfuscator.Job(Map.of(app, root.resolve("renamed.jar")), List.of(engine), Path.of(System.getProperty("java.home"), "jmods"),
                "sample.app.Main", rules, root.resolve("mapping").resolve("App-1.0.0.txt"));
    }

    private static String call(Path jar, Path engine, String type) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL(), engine.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            return (String) loader.loadClass(type).getMethod("run").invoke(null);
        }
    }

    private static List<String> names(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return zip.stream().map(ZipEntry::getName).toList();
        }
    }

    @Test
    void theRulesKeepWhatIsLookedUpByName(@TempDir Path root) throws Exception {
        assumeTrue(Files.isDirectory(Path.of(System.getProperty("java.home"), "jmods")), "the JDK has no jmods");
        Path engine = jar(root, "engine", ENGINE, Map.of());
        Path app = jar(root, "app", APP, RESOURCES, engine);
        Path own = Files.writeString(root.resolve("my rules.pro"), "-dontwarn nothing.**\n");

        List<String> lines = Obfuscator.configuration(job(root, app, engine, List.of(own)));

        assertTrue(lines.getFirst().startsWith("-injars \"" + app), lines.getFirst());
        assertTrue(lines.get(1).startsWith("-outjars "), lines.get(1));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("-libraryjars \"" + engine)), lines.toString());
        assertTrue(lines.contains("-keeppackagenames sample,sample.app"), lines.toString());
        assertTrue(lines.contains("-keepnames class sample.app.Greeter"), lines.toString());
        assertTrue(lines.contains("-keep class sample.app.Hello { public <init>(); public static ** provider(); }"), lines.toString());
        assertEquals("-include \"" + own + "\"", lines.getLast(), "the app's rules come after the packager's");
    }

    @Test
    void onlyTheExpectedDownloadIsUnpacked(@TempDir Path root) throws Exception {
        Path archive = root.resolve("release.zip");
        try (OutputStream file = Files.newOutputStream(archive); ZipOutputStream out = new ZipOutputStream(file)) {
            for (String name : List.of("proguard-1/lib/proguard.jar", "proguard-1/lib/retrace.jar", "proguard-1/bin/proguard.sh", "proguard-1/docs/x.jar")) {
                out.putNextEntry(new ZipEntry(name));
                out.write(name.getBytes(StandardCharsets.UTF_8));
            }
        }
        Path lib = Files.createDirectories(root.resolve("lib"));

        IOException refused = assertThrows(IOException.class, () -> Obfuscator.unpack(archive, "0".repeat(64), lib));
        assertTrue(refused.getMessage().contains("SHA-256"), refused.getMessage());
        assertEquals(0, lib.toFile().list().length);

        Obfuscator.unpack(archive, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive))), lib);

        try (Stream<Path> files = Files.list(lib)) {
            assertEquals(List.of("proguard.jar", "retrace.jar"), files.map(f -> f.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void aRenamedAppBehavesTheSameAndItsNamesAreGone(@TempDir Path root) throws Exception {
        Path proguard = Path.of(System.getProperty("user.home"), ".rengl", "proguard", Obfuscator.VERSION, "lib", "proguard.jar");
        assumeTrue(Files.isRegularFile(proguard), "ProGuard has not been downloaded");
        Path engine = jar(root, "engine", ENGINE, Map.of());
        Path app = jar(root, "app", APP, RESOURCES, engine);
        // The test looks run() up by name, as an app's own reflection might, so it says so in a rules file.
        Path own = Files.writeString(root.resolve("my rules.pro"), "-keepclassmembers class sample.app.Main { public static java.lang.String run(); }\n");
        Obfuscator.Job job = job(root, app, engine, List.of(own));
        Path renamed = root.resolve("renamed.jar");
        Path work = Files.createDirectories(root.resolve("work folder"));

        Obfuscator.run(proguard, job, work);

        assertEquals(call(app, engine, "sample.app.Main"), call(renamed, engine, "sample.app.Main"));
        List<String> names = names(renamed);
        assertFalse(names.stream().anyMatch(name -> name.contains("LicenseChecker") || name.startsWith("sample/hidden/")), names.toString());
        assertTrue(names.containsAll(List.of("sample/app/Main.class", "sample/app/Health.class", "sample/app/Hello.class", "sample/app/banner.txt")), names.toString());
        try (ZipFile zip = new ZipFile(renamed.toFile())) {
            String health = new String(zip.getInputStream(zip.getEntry("sample/app/Health.class")).readAllBytes(), StandardCharsets.ISO_8859_1);
            assertTrue(health.contains("maximum"), "a property is saved under its field's name");
            assertFalse(health.contains("secretCounter"), health);
            assertFalse(health.contains("secretTotal"), health);
        }
        String mapping = Files.readString(job.mapping());
        assertTrue(mapping.contains("sample.hidden.LicenseChecker -> "), mapping);

        Path encrypted = root.resolve("encrypted.jar");
        StringEncryptor.encrypt(renamed, encrypted, List.of(renamed, engine));
        assertEquals(call(app, engine, "sample.app.Main"), call(encrypted, engine, "sample.app.Main"));
    }

    @Test
    void obfuscationSettingsNeedObfuscate(@TempDir Path root) throws Exception {
        Path input = Files.createDirectories(root.resolve("input"));
        Files.createFile(input.resolve("app.jar"));
        Map<String, String> needing = new LinkedHashMap<>();
        needing.put("--proguard-jar", "app.jar");
        needing.put("--proguard-rules", "rules.pro");
        needing.put("--proguard-path", "proguard.jar");
        for (var option : needing.entrySet()) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> Packager.run(new String[]{
                    "--name", "App", "--input", input.toString(), "--main-jar", "app.jar", "--main-class", "sample.app.Main",
                    "--modules", "java.base", "--output", root.resolve("out").toString(), option.getKey(), option.getValue()}));
            assertTrue(refused.getMessage().contains("needs --proguard"), refused.getMessage());
        }
    }
}
