package me.piitex.engine.packager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Hardens an app's jars further with Aidsfuscator, a program of its own: not part of RenGL, not bundled, but
 * downloaded the first time it is needed and run in a Java of its own, the same way as {@link Obfuscator}. No
 * license is published for it, only a public GitHub release meant to be downloaded and run as it is here.
 * <p>
 * Unlike ProGuard, Aidsfuscator cannot be told to keep a name by what a class extends, implements or is annotated
 * with, so this never asks it to rename or trim a class, field or method: that stays ProGuard's job (run first, see
 * {@code --obfuscate}). Method and class salting are off too: salting a method neither this run nor ProGuard's can see
 * called from outside (a native caller, reflection, serialization) adds a parameter to it, changing its signature
 * with nothing to warn the caller. What it adds instead, with every name, signature and modifier untouched: control
 * flow flattening and shuffling, its own string and integer encryption, reference obfuscation, and a class-hash
 * integrity check that breaks its own constants if the class is later edited.
 */
final class Aidsfuscator {
    static final String VERSION = "2.10.0";
    private static final String DOWNLOAD = "https://github.com/LvStrnggg/aidsfuscator/releases/download/v" + VERSION + "/v" + VERSION + ".zip";
    /** The release asset's own digest, published by GitHub next to it: what is downloaded is run, so nothing else is accepted. */
    private static final String SHA_256 = "c0acb385ec2533900c1a9a7d39c8dea0aee65247fc48d1ccc44bc72f29f2539f";
    private static final String PROGRAM = "aidsfuscator.jar";

    private Aidsfuscator() {
    }

    /** The Aidsfuscator to run: the one given (its {@code aidsfuscator.jar}, or the folder it was unpacked into), else the copy in {@code cache}, downloaded if it is not there yet. */
    static Path program(Path given, Path cache) throws IOException, InterruptedException {
        if (given != null) {
            for (Path candidate : List.of(given, given.resolve(PROGRAM))) {
                if (Files.isRegularFile(candidate)) return candidate;
            }
            throw new IllegalArgumentException("--aidsfuscator " + given + " is not aidsfuscator.jar or the folder it was unpacked into");
        }
        Path dir = cache.resolve(VERSION);
        Path program = dir.resolve(PROGRAM);
        if (!Files.isRegularFile(program)) download(dir);
        return program;
    }

    private static void download(Path dir) throws IOException, InterruptedException {
        System.out.println("  Downloading Aidsfuscator " + VERSION + " from " + DOWNLOAD);
        Files.createDirectories(dir);
        Path archive = Files.createTempFile(dir, "download-", ".zip");
        try {
            HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpResponse<Path> response = client.send(HttpRequest.newBuilder(URI.create(DOWNLOAD)).GET().build(), HttpResponse.BodyHandlers.ofFile(archive,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING));
            if (response.statusCode() != 200) {
                throw new IOException("Could not download " + DOWNLOAD + " (HTTP " + response.statusCode() + "). Unpack Aidsfuscator yourself and pass --aidsfuscator <folder>.");
            }
            unpack(archive, dir);
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    /** Writes the release's {@code aidsfuscator.jar} into {@code dir}, after checking that the release is the expected one. */
    static void unpack(Path archive, Path dir) throws IOException {
        String found = Obfuscator.sha256(archive);
        if (!found.equals(SHA_256)) {
            throw new IOException("The downloaded Aidsfuscator is not the expected file (SHA-256 " + found + ", expected " + SHA_256 + "), so it is not used.");
        }
        String entryName = "v" + VERSION + "/" + PROGRAM;
        Path partial = dir.resolve(PROGRAM + ".partial");
        boolean found_ = false;
        try (InputStream file = Files.newInputStream(archive); ZipInputStream zip = new ZipInputStream(file)) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals(entryName)) {
                    Files.copy(zip, partial, StandardCopyOption.REPLACE_EXISTING);
                    found_ = true;
                    break;
                }
            }
        }
        if (!found_) throw new IOException("The Aidsfuscator download holds no " + entryName);
        // Last, because its being there is what says the download is complete.
        Files.move(partial, dir.resolve(PROGRAM), StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Copies a library jar for Aidsfuscator's {@code libs} folder, leaving out {@code module-info.class} (the app runs
     * from the class path, where it says nothing) and {@code META-INF/versions/**} (a multi-release jar's classes for a
     * newer Java than this one is running, which Aidsfuscator reads whether or not the running Java would ever load
     * them, and refuses if its own ASM is older still). The same jar goes to ProGuard unfiltered the same way, see
     * {@link Obfuscator#configuration}.
     */
    static void copyLibrary(Path source, Path dest) throws IOException {
        try (ZipFile in = new ZipFile(source.toFile()); OutputStream file = Files.newOutputStream(dest); ZipOutputStream out = new ZipOutputStream(file)) {
            for (ZipEntry entry : in.stream().toList()) {
                String name = entry.getName();
                if (name.equals("module-info.class") || name.startsWith("META-INF/versions/")) continue;
                ZipEntry copy = new ZipEntry(name);
                if (entry.getTime() >= 0) copy.setTime(entry.getTime());
                out.putNextEntry(copy);
                try (InputStream data = in.getInputStream(entry)) {
                    data.transferTo(out);
                }
                out.closeEntry();
            }
        }
    }

    /**
     * Runs Aidsfuscator on one jar, writing its configuration into {@code work}'s {@code workspace} folder.
     *
     * @param input  the jar to harden
     * @param output where to write the hardened copy
     * @param libs   a folder of the app's other jars, for the frames and overrides Aidsfuscator's transformers must not break
     * @param work   a folder of this run's own, for its generated configuration
     */
    static void run(Path program, Path input, Path output, Path libs, Path work) throws IOException, InterruptedException {
        Path workspace = work.resolve("workspace");
        Files.createDirectories(workspace);
        if (output.getParent() != null) Files.createDirectories(output.getParent());
        Files.writeString(workspace.resolve("config.json"), config(input, output, libs), StandardCharsets.UTF_8);
        // Nothing is excluded by name: renaming and trimming, the only transformers a name-based rule would matter to, are off.
        Files.writeString(workspace.resolve("exclusions.json"), "{}\n", StandardCharsets.UTF_8);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process process = new ProcessBuilder(java, "-jar", program.toAbsolutePath().toString(), "--config=config.json", "--exclusions=exclusions.json")
                .directory(work.toFile()).inheritIO().start();
        if (process.waitFor() != 0) {
            throw new IOException("Aidsfuscator failed (see its output above).");
        }
    }

    /**
     * {@code encryptStrings.translateConcat} is off: it rewrites a Java 9+ string concatenation, assuming every piece
     * {@code invokedynamic} gives it is a literal string. {@link StringEncryptor} turns some of an app's own strings
     * into a dynamic constant first, and a dynamic constant in that same concatenation crashes it (a class cast,
     * {@code ConstantDynamic} to {@code String}) rather than being left alone. Plain string literals still go through
     * {@code encryptStrings} itself, so StringEncryptor and this still each encrypt what the other leaves.
     */
    static String config(Path input, Path output, Path libs) {
        return """
                {
                  "in": %s,
                  "out": %s,
                  "libs": %s,
                  "dictionary": "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ",
                  "computeFrames": true,
                  "watermark": "",
                  "aggressiveOverload": true,
                  "exclusionPresets": [],
                  "transformers": {
                    "trim": { "enabled": false, "classes": true, "fields": true, "methods": true },
                    "renameFields": { "enabled": false, "preserveRecordNames": true, "keepSerializableNames": false, "prefix": "", "shuffle": true },
                    "renameMethods": { "enabled": false, "prefix": "", "shuffle": true },
                    "renameClasses": { "enabled": false, "prefix": "", "mixinPrefix": "b.", "renameSourceFile": true, "randomize": true },
                    "localNames": { "enabled": true },
                    "lineNumbers": { "enabled": false, "remove": false },
                    "methodSalting": { "enabled": false },
                    "classSalting": { "enabled": false, "unifyAccess": false },
                    "fixConstants": { "enabled": true },
                    "integerEncrypt": { "enabled": true, "excludeLowSignificant": true },
                    "encryptStrings": { "enabled": true, "translateConcat": false, "minLength": 2, "useDefault": false, "usePoly1": false, "usePoly2": true },
                    "flowInts": { "enabled": true, "obfuscateLongs": true, "separateBlocks": true, "confuseFlow": true },
                    "controlFlowFlatten": { "enabled": true, "obfuscateValues": true },
                    "controlFlowShuffle": { "enabled": true },
                    "cleanDeadCode": { "enabled": true },
                    "referenceObfuscate": { "enabled": true },
                    "hashIntegrity": { "enabled": true }
                  }
                }
                """.formatted(quoted(input), quoted(output), quoted(libs));
    }

    /** A path as a JSON string: Aidsfuscator takes it as it is, so a Windows backslash goes in as a slash instead of an escape. */
    private static String quoted(Path path) {
        String text = path.toAbsolutePath().toString().replace('\\', '/');
        return "\"" + text.replace("\"", "\\\"") + "\"";
    }
}
