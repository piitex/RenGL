package me.piitex.engine.packager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Installing a new version over an old one with the Windows setup, silently and for the current user, with made-up app ids.
 * No desktop shortcuts are made, and the Apps &amp; features entries are removed again.
 */
@EnabledOnOs(OS.WINDOWS)
class WindowsUpgradeTest {
    private static final String APP_ID = "me.rengl.test.upgrade";
    private static final String OTHER_ID = "me.rengl.test.upgrade.other";

    @TempDir
    Path dir;

    @Test
    void anUpgradeRemovesWhatTheNewVersionNoLongerHas() throws Exception {
        Path first = setup(APP_ID, "1.0.0", "RenglUp.exe", "app/up-1.0.jar", "app/shared.jar", "app/Case.txt", "gone/deeper/old.dat");
        Path second = setup(APP_ID, "1.1.0", "RenglUp.exe", "app/up-1.1.jar", "app/shared.jar", "app/case.txt");
        Path install = dir.resolve("installed");
        try {
            install(first, install);
            Path own = Files.writeString(install.resolve("app").resolve("made-by-the-app.txt"), "keep me");

            install(second, install);

            assertFalse(Files.exists(install.resolve("app/up-1.0.jar")), "the old version's jar goes");
            assertFalse(Files.exists(install.resolve("gone")), "and the folders it leaves empty");
            assertTrue(Files.exists(install.resolve("app/up-1.1.jar")));
            assertTrue(Files.exists(install.resolve("app/shared.jar")));
            assertTrue(Files.exists(install.resolve("app/case.txt")), "a name that only changed its case is the same file");
            assertTrue(Files.exists(own), "a file the setup did not write stays");
            String list = list(install);
            assertFalse(list.contains("up-1.0.jar"), list);
            assertTrue(list.contains("file=app\\up-1.1.jar\n"), list);

            uninstall(install);
            assertFalse(Files.exists(install.resolve("app/up-1.1.jar")));
            assertFalse(Files.exists(install.resolve("app/shared.jar")));
            assertTrue(Files.exists(own));
        } finally {
            forget(APP_ID);
        }
    }

    @Test
    void anOldFileThatIsInUseStaysOnTheListForTheUninstaller() throws Exception {
        Path first = setup(APP_ID, "1.0.0", "RenglUp.exe", "app/up-1.0.jar");
        Path second = setup(APP_ID, "1.1.0", "RenglUp.exe", "app/up-1.1.jar");
        Path install = dir.resolve("installed");
        Path old = install.resolve("app/up-1.0.jar");
        try {
            install(first, install);
            try (FileInputStream held = new FileInputStream(old.toFile())) {   // Java does not share a file for deleting
                install(second, install);
                assertTrue(Files.exists(old));
                assertTrue(list(install).contains("file=app\\up-1.0.jar\n"), list(install));
            }
            uninstall(install);
            assertFalse(Files.exists(old));
        } finally {
            forget(APP_ID);
        }
    }

    // The shortcuts here are stand-ins named in the list by hand, so the desktop and Start menu are left alone.
    @Test
    void anEarlierShortcutNotMadeAgainStaysOnTheListForTheUninstaller() throws Exception {
        Path first = setup(APP_ID, "1.0.0", "RenglUp.exe", "app/up-1.0.jar");
        Path second = setup(APP_ID, "1.1.0", "RenglUp.exe", "app/up-1.1.jar");
        Path install = dir.resolve("installed");
        Path desktop = Files.writeString(dir.resolve("desktop.lnk"), "stand-in");
        Path menu = Files.writeString(dir.resolve("menu.lnk"), "stand-in");
        try {
            install(first, install);
            nameShortcuts(install, desktop, menu);

            install(second, install);

            assertTrue(Files.exists(desktop), "leaving the box unticked does not delete a shortcut");
            assertTrue(list(install).contains("desktop=" + desktop + "\n"), list(install));
            assertTrue(list(install).contains("startmenu=" + menu + "\n"), list(install));
            uninstall(install);
            assertFalse(Files.exists(desktop), "but the uninstaller still takes it");
            assertFalse(Files.exists(menu));
        } finally {
            forget(APP_ID);
        }
    }

    // This one does make a real Start menu shortcut, which the uninstaller removes again.
    @Test
    void aShortcutMadeUnderAnotherPathReplacesTheEarlierOne() throws Exception {
        Path first = setup(APP_ID, "1.0.0", "RenglUp.exe", "app/up-1.0.jar");
        Path second = setup(APP_ID, "1.1.0", "RenglUp.exe", "app/up-1.1.jar");
        Path install = dir.resolve("installed");
        Path earlier = Files.writeString(dir.resolve("earlier.lnk"), "stand-in");
        Path made = null;
        try {
            install(first, install);
            nameShortcuts(install, dir.resolve("none.lnk"), earlier);

            assertEquals(0, run(second.toString(), "/S", "/DIR=" + install, "/DESKTOP=0", "/STARTMENU=1"));

            made = Path.of(list(install).lines().filter(l -> l.startsWith("startmenu=")).findFirst().orElseThrow().substring(10));
            assertTrue(made.endsWith("RenglUp.lnk") && Files.exists(made), made.toString());
            assertFalse(Files.exists(earlier), "the earlier shortcut was replaced");
            uninstall(install);
            assertFalse(Files.exists(made));
        } finally {
            if (made != null && made.endsWith("RenglUp.lnk")) Files.deleteIfExists(made);
            forget(APP_ID);
        }
    }

    @Test
    void aShortcutThatIsGoneIsNotListedAgain() throws Exception {
        Path first = setup(APP_ID, "1.0.0", "RenglUp.exe", "app/up-1.0.jar");
        Path second = setup(APP_ID, "1.1.0", "RenglUp.exe", "app/up-1.1.jar");
        Path install = dir.resolve("installed");
        try {
            install(first, install);
            nameShortcuts(install, dir.resolve("deleted.lnk"), dir.resolve("deleted-too.lnk"));

            install(second, install);

            assertTrue(list(install).contains("desktop=\n"), list(install));
            assertTrue(list(install).contains("startmenu=\n"), list(install));
        } finally {
            forget(APP_ID);
        }
    }

    // This one makes a real Start menu shortcut too.
    @Test
    void aSilentUpgradeWithoutShortcutSwitchesKeepsTheEarlierChoices() throws Exception {
        Path first = setup(APP_ID, "1.0.0", "RenglUp.exe", "app/up-1.0.jar");
        Path second = setup(APP_ID, "1.1.0", "RenglUp.exe", "app/up-1.1.jar");
        Path install = dir.resolve("installed");
        Path made = null;
        try {
            assertEquals(0, run(first.toString(), "/S", "/DIR=" + install, "/DESKTOP=0", "/STARTMENU=1"));
            made = Path.of(list(install).lines().filter(l -> l.startsWith("startmenu=")).findFirst().orElseThrow().substring(10));
            assertTrue(Files.exists(made), made.toString());

            assertEquals(0, run(second.toString(), "/S", "/DIR=" + install));

            assertTrue(list(install).contains("desktop=\n"), "no desktop shortcut before, none now: " + list(install));
            assertTrue(list(install).contains("startmenu=" + made + "\n"), list(install));
            assertTrue(Files.exists(made));
            uninstall(install);
            assertFalse(Files.exists(made));
        } finally {
            if (made != null && made.endsWith("RenglUp.lnk")) Files.deleteIfExists(made);
            forget(APP_ID);
        }
    }

    @Test
    void anotherAppsFilesInTheSameFolderAreLeftAlone() throws Exception {
        Path other = setup(OTHER_ID, "1.0.0", "Other.exe", "other/other.jar");
        Path app = setup(APP_ID, "1.0.0", "RenglUp.exe", "app/up-1.0.jar");
        Path install = dir.resolve("installed");
        try {
            install(other, install);
            install(app, install);
            assertTrue(Files.exists(install.resolve("other/other.jar")));
            assertTrue(Files.exists(install.resolve("Other.exe")));
        } finally {
            forget(APP_ID);
            forget(OTHER_ID);
        }
    }

    private Path setup(String id, String version, String... files) throws IOException {
        Path image = Files.createTempDirectory(dir, "image");
        for (String file : files) {
            Path path = image.resolve(file);
            Files.createDirectories(path.getParent());
            Files.writeString(path, version);
        }
        AppSpec app = new AppSpec("RenglUp", version, "Test", "Test", id, dir, "app.jar", "Main", List.of(), Map.of(),
                List.of(), List.of(), List.of(), "");
        return WindowsSetup.build(app, Platform.WINDOWS_X64, image, null, Files.createTempDirectory(dir, "out"));
    }

    private static void install(Path setup, Path folder) throws Exception {
        assertEquals(0, run(setup.toString(), "/S", "/DIR=" + folder, "/DESKTOP=0", "/STARTMENU=0"));
    }

    // The uninstaller hands the work to a copy in the temp folder, which removes the list last but for itself.
    private static void uninstall(Path folder) throws Exception {
        run(folder.resolve("uninstall.exe").toString(), "/S");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (Files.exists(folder.resolve("uninstall.exe")) && System.nanoTime() < deadline) Thread.sleep(100);
        assertFalse(Files.exists(folder.resolve("uninstall.exe")), "the uninstaller did not finish");
    }

    private static String list(Path folder) throws IOException {
        return Files.readString(folder.resolve("uninstall.dat"), StandardCharsets.UTF_8);
    }

    // Makes the list of an install without shortcuts name two.
    private static void nameShortcuts(Path folder, Path desktop, Path menu) throws IOException {
        String list = list(folder);
        assertTrue(list.contains("desktop=\n") && list.contains("startmenu=\n"), list);
        Files.writeString(folder.resolve("uninstall.dat"),
                list.replace("desktop=\n", "desktop=" + desktop + "\n").replace("startmenu=\n", "startmenu=" + menu + "\n"),
                StandardCharsets.UTF_8);
    }

    private static void forget(String id) throws Exception {
        run("reg", "delete", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\" + id, "/f");
    }

    private static int run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        process.getInputStream().transferTo(OutputStream.nullOutputStream());
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException(command[0] + " did not finish");
        }
        return process.exitValue();
    }
}
