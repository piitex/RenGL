package me.piitex.engine.packager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Where a build's files go: a folder of the output per version. */
class VersionFolderTest {
    @Test
    void eachVersionHasAFolderOfItsOwn(@TempDir Path root) throws Exception {
        Platform host = Platform.host();
        assumeTrue(host != null);
        Path input = input(root);
        Path output = root.resolve("out");

        for (String version : List.of("1.1.0", "1.2.0")) Packager.run(args(input, output, version));

        assertEquals(List.of("1.1.0", "1.2.0"), names(output));
        for (String version : List.of("1.1.0", "1.2.0")) {
            List<String> built = names(output.resolve(version));
            assertEquals(2, built.size(), built.toString());
            assertTrue(built.contains(host.id()), built.toString());
            assertTrue(built.stream().anyMatch(name -> name.startsWith("App-" + version + "-" + host.id() + ".")), built.toString());
        }
    }

    @Test
    void aVersionThatCannotNameAFolderIsRefused(@TempDir Path root) throws Exception {
        Path input = input(root);
        for (String version : List.of("..", ".", "1.0/2", "1.0\\2", "1:0", "1.0.", " ")) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> Packager.run(args(input, root.resolve("out"), version)), version);
            assertTrue(refused.getMessage().contains("cannot name a folder"), refused.getMessage());
        }
        assertEquals(List.of("input"), names(root));
    }

    private static Path input(Path root) throws Exception {
        Path input = Files.createDirectories(root.resolve("input"));
        try (OutputStream out = Files.newOutputStream(input.resolve("app.jar")); JarOutputStream jar = new JarOutputStream(out)) {
            jar.putNextEntry(new JarEntry("readme.txt"));
        }
        return input;
    }

    private static String[] args(Path input, Path output, String version) {
        return new String[]{"--name", "App", "--input", input.toString(), "--main-jar", "app.jar", "--main-class", "sample.app.Main",
                "--modules", "java.base", "--output", output.toString(), "--app-version", version};
    }

    private static List<String> names(Path dir) throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }
}
