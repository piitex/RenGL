package me.piitex.engine.packager;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Renames the classes, methods and fields of an app's jars with ProGuard, which is a program of its own (GPL-2.0): it is
 * not part of RenGL, but downloaded the first time it is needed and run in a Java of its own. Nothing is removed or
 * optimized, so the only way renaming changes an app is through code that looks something up by name. The rules written
 * here keep the names the JDK and RenGL look up; an app's own rules file adds to them.
 */
final class Obfuscator {
    static final String VERSION = "7.10.0";
    private static final String DOWNLOAD = "https://github.com/Guardsquare/proguard/releases/download/v" + VERSION + "/proguard-" + VERSION + ".zip";
    /** The release's checksum: what is downloaded is run, so nothing else is accepted. */
    private static final String SHA_256 = "5aa88c434766a057a2ead3412acc01022bb444f9f1bfbae690a1d48b2006b242";
    private static final String PROGRAM = "proguard.jar";

    /**
     * What every app needs kept. {@code -dontnote} drops ProGuard's remarks about the libraries, which are not rewritten;
     * its warnings, about references it cannot follow, still stop the build.
     */
    private static final List<String> RULES = List.of(
            "-dontshrink",
            "-dontoptimize",
            "-dontnote",
            "-dontusemixedcaseclassnames",
            // Local variable names are left out on purpose. Line numbers stay, so retrace can read a stack trace.
            "-keepattributes Signature,Exceptions,*Annotation*,InnerClasses,EnclosingMethod,Record,PermittedSubclasses,NestHost,NestMembers,SourceFile,LineNumberTable",
            "-renamesourcefileattribute SourceFile",
            "-adaptclassstrings",
            "-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }",
            "-keepclassmembers enum * { public static **[] values(); public static ** valueOf(java.lang.String); }",
            "-keepclassmembers class * implements java.io.Serializable { static final long serialVersionUID; "
                    + "private static final java.io.ObjectStreamField[] serialPersistentFields; "
                    + "private void writeObject(java.io.ObjectOutputStream); private void readObject(java.io.ObjectInputStream); "
                    + "java.lang.Object writeReplace(); java.lang.Object readResolve(); }",
            // RenGL saves a component by its class name and a property by its field's name.
            "-keepnames class * extends me.piitex.engine.entity.Component",
            "-keepclassmembernames class * { @me.piitex.engine.property.Property <fields>; }");

    private Obfuscator() {
    }

    /**
     * The ProGuard to run: the one given (its {@code proguard.jar}, or the folder it was unpacked into), else the copy in
     * {@code cache}, downloaded if it is not there yet.
     */
    static Path program(Path given, Path cache) throws IOException, InterruptedException {
        if (given != null) {
            for (Path candidate : List.of(given, given.resolve("lib").resolve(PROGRAM), given.resolve(PROGRAM))) {
                if (Files.isRegularFile(candidate)) return candidate;
            }
            throw new IllegalArgumentException("--proguard-path " + given + " is not proguard.jar or a ProGuard folder");
        }
        Path dir = cache.resolve(VERSION);
        Path program = dir.resolve("lib").resolve(PROGRAM);
        if (!Files.isRegularFile(program)) download(dir);
        return program;
    }

    private static void download(Path dir) throws IOException, InterruptedException {
        System.out.println("  Downloading ProGuard " + VERSION + " (GPL-2.0) from " + DOWNLOAD);
        Files.createDirectories(dir.resolve("lib"));
        Path archive = Files.createTempFile(dir, "download-", ".zip");
        try {
            HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpResponse<Path> response = client.send(HttpRequest.newBuilder(URI.create(DOWNLOAD)).GET().build(), HttpResponse.BodyHandlers.ofFile(archive,
                    java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING));
            if (response.statusCode() != 200) {
                throw new IOException("Could not download " + DOWNLOAD + " (HTTP " + response.statusCode() + "). Unpack ProGuard yourself and pass --proguard <folder>.");
            }
            unpack(archive, SHA_256, dir.resolve("lib"));
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    /** Writes the jars of the release's {@code lib} folder into {@code lib}, after checking that the release is the expected one. */
    static void unpack(Path archive, String sha256, Path lib) throws IOException {
        String found = sha256(archive);
        if (!found.equals(sha256)) {
            throw new IOException("The downloaded ProGuard is not the expected file (SHA-256 " + found + ", expected " + sha256 + "), so it is not used.");
        }
        Path program = null;
        try (InputStream file = Files.newInputStream(archive); ZipInputStream zip = new ZipInputStream(file)) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String[] parts = entry.getName().split("/");
                String name = parts[parts.length - 1];
                if (entry.isDirectory() || parts.length < 2 || !parts[parts.length - 2].equals("lib") || !name.endsWith(".jar")) continue;
                Path partial = lib.resolve(name + ".partial");
                Files.copy(zip, partial, StandardCopyOption.REPLACE_EXISTING);
                if (name.equals(PROGRAM)) program = partial;
                else Files.move(partial, lib.resolve(name), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        if (program == null) throw new IOException("The ProGuard download holds no lib/" + PROGRAM);
        // Last, because its being there is what says the download is complete.
        Files.move(program, lib.resolve(PROGRAM), StandardCopyOption.REPLACE_EXISTING);
    }

    /** Also used by {@link Aidsfuscator}, which is checked against a GitHub release's own published digest the same way. */
    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * What one run of ProGuard works on.
     *
     * @param jars      the jars to rename in, each with the file its renamed copy is written to
     * @param libraries the app's other jars, which are read but not changed
     * @param jmods     the folder of the JDK's modules
     * @param mainClass the class the launcher starts, which keeps its name
     * @param rules     the app's own rules files, added after the packager's
     * @param mapping   where to write which new name stands for which old one
     */
    record Job(Map<Path, Path> jars, List<Path> libraries, Path jmods, String mainClass, List<Path> rules, Path mapping) {
        Job {
            jars = new LinkedHashMap<>(jars);
        }
    }

    /** Runs ProGuard, writing its configuration into {@code work}. */
    static void run(Path proguard, Job job, Path work) throws IOException, InterruptedException {
        Path configuration = Files.writeString(work.resolve("obfuscate.pro"), String.join("\n", configuration(job)) + "\n", StandardCharsets.UTF_8);
        Files.createDirectories(job.mapping().getParent());
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process process = new ProcessBuilder(java, "-jar", proguard.toAbsolutePath().toString(), "@" + configuration.getFileName())
                .directory(work.toFile()).inheritIO().start();
        if (process.waitFor() != 0) {
            throw new IOException("ProGuard failed (see its output above). For warnings about classes it cannot find that your app "
                    + "never uses, add -dontwarn lines to a rules file (--proguard-rules, or proguardRules= in the project's settings).");
        }
    }

    static List<String> configuration(Job job) throws IOException {
        List<String> lines = new ArrayList<>();
        for (var jar : job.jars().entrySet()) {
            refuseSigned(jar.getKey());
            // The app runs from the class path, where module-info says nothing, and its names would no longer match.
            lines.add("-injars " + quoted(jar.getKey()) + "(!module-info.class)");
            lines.add("-outjars " + quoted(jar.getValue()));
        }
        try (Stream<Path> modules = Files.list(job.jmods())) {
            for (Path module : modules.filter(m -> m.toString().endsWith(".jmod")).sorted().toList()) {
                lines.add("-libraryjars " + quoted(module) + "(!**.jar;!module-info.class)");
            }
        }
        for (Path library : job.libraries()) lines.add("-libraryjars " + quoted(library) + "(!module-info.class,!META-INF/versions/**)");
        lines.addAll(RULES);
        lines.add("-printmapping " + quoted(job.mapping()));
        lines.add("-keep class " + job.mainClass() + " { <init>(); void main(); void main(java.lang.String[]); }");

        Set<String> resourcePackages = new TreeSet<>();
        Set<String> services = new TreeSet<>();
        for (Path jar : job.jars().keySet()) read(jar, resourcePackages, services);
        // A class finds a resource beside it by its package's name, and renaming the package would not move the resource.
        if (!resourcePackages.isEmpty()) lines.add("-keeppackagenames " + String.join(",", resourcePackages));
        lines.addAll(services);
        for (Path rules : job.rules()) lines.add("-include " + quoted(rules));
        return lines;
    }

    /** Finds the packages that hold files other than classes, and the rules that keep what META-INF/services names. */
    private static void read(Path jar, Set<String> resourcePackages, Set<String> services) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                String name = entry.getName();
                if (entry.isDirectory()) continue;
                if (name.startsWith("META-INF/services/")) {
                    String service = name.substring("META-INF/services/".length());
                    services.add("-keepnames class " + service);
                    try (InputStream in = zip.getInputStream(entry)) {
                        new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                                .map(line -> line.replaceFirst("#.*", "").strip())
                                .filter(line -> !line.isEmpty())
                                .forEach(provider -> services.add("-keep class " + provider + " { public <init>(); public static ** provider(); }"));
                    }
                } else if (!name.startsWith("META-INF/") && !name.toLowerCase(Locale.ROOT).endsWith(".class")) {
                    // The package and every package above it, since "images/logo.png" is looked for from the parent.
                    for (int slash = name.lastIndexOf('/'); slash > 0; slash = name.lastIndexOf('/', slash - 1)) {
                        String folder = name.substring(0, slash);
                        if (folder.matches("[\\p{javaJavaIdentifierPart}/]+")) resourcePackages.add(folder.replace('/', '.'));
                    }
                }
            }
        }
    }

    private static void refuseSigned(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            if (zip.stream().map(entry -> entry.getName().toUpperCase(Locale.ROOT)).anyMatch(name -> name.startsWith("META-INF/") && name.endsWith(".SF"))) {
                throw new IOException(jar.getFileName() + " is signed, and renaming its classes would break the signature. Package an unsigned jar.");
            }
        }
    }

    private static String quoted(Path path) {
        String text = path.toAbsolutePath().toString();
        return text.contains("\"") ? "'" + text + "'" : "\"" + text + "\"";
    }
}
