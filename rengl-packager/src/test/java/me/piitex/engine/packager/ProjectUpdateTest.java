package me.piitex.engine.packager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Updating a project that an earlier version of the packager set up: -Update, and -Init run a second time. */
class ProjectUpdateTest {
    private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    private static final String LAUNCHER = WINDOWS ? "package.cmd" : "package.sh";
    private static final String SCRIPT = WINDOWS ? "package-app.ps1" : "package-app.sh";

    /** The settings file 0.1.x wrote, with a setting the user filled in. */
    private static final List<String> OLD_SETTINGS = List.of(
            "# RenGL packaging settings for this project. Build with package.cmd, in this folder.",
            "name=MyApp",
            "mainClass=com.example.Main",
            "version=2.3.0",
            "platform=windows-x64",
            "installer=true",
            "",
            "# icon=MyApp.ico,MyApp.png,icns=MyApp-1024.png",
            "vendor=Someone",
            "# description=One line about the app",
            "# content=assets",
            "# addModules=java.logging,java.prefs");

    private static Path renglFolder(Path root) throws IOException {
        Path home = root.resolve("New RenGL");
        Files.createDirectories(home.resolve("rengl-packager"));
        Files.writeString(home.resolve("rengl-packager").resolve(SCRIPT), "");
        return home;
    }

    private static Path project(Path root) throws IOException {
        Path project = Files.createDirectories(root.resolve("MyApp"));
        Files.writeString(project.resolve("pom.xml"), "<project><artifactId>MyApp</artifactId><version>1.0.0</version></project>");
        return project;
    }

    private static String oldLauncher(Path folder) {
        Path script = folder.resolve("rengl-packager").resolve(SCRIPT);
        return WINDOWS
                ? "@echo off\r\nrem Parameters pass through: package.cmd -Installer\r\nset JAVA_HOME=C:\\jdk\r\npowershell -NoProfile -ExecutionPolicy Bypass -File \"" + script + "\" %*\r\nexit /b %errorlevel%\r\n"
                : "#!/bin/sh\n# Parameters pass through: ./package.sh -Installer true\nexport JAVA_HOME=/jdk\nexec sh '" + script + "' \"$@\"\n";
    }

    @Test
    void aSecondInitUpdatesTheProjectAndKeepsItsSettings(@TempDir Path root) throws Exception {
        Path home = renglFolder(root);
        Path project = project(root);
        Path config = Files.writeString(project.resolve("rengl-package.properties"), String.join("\r\n", OLD_SETTINGS) + "\r\n");
        Path launcher = Files.writeString(project.resolve(LAUNCHER), oldLauncher(root.resolve("Old RenGL")));

        for (String command : List.of("-Init", "-Update")) {
            ProjectBuild.run(new String[]{command, "-Project", project.toString(), "-RenglHome", home.toString()});

            String settings = Files.readString(config);
            assertTrue(settings.startsWith(String.join("\r\n", OLD_SETTINGS) + "\r\n"), settings);
            assertTrue(settings.endsWith("# aidsfuscate=true\r\n"), settings);
            assertEquals(1, settings.split("# encryptStrings=true", -1).length - 1, "added once: " + settings);
            assertEquals(1, settings.split("# aidsfuscate=true", -1).length - 1, "added once: " + settings);
            assertEquals(oldLauncher(home), Files.readString(launcher), "only the script's path changes");
        }
    }

    @Test
    void aNewProjectsFilesNeedNoUpdate(@TempDir Path root) throws Exception {
        Path home = renglFolder(root);
        Path project = project(root);
        String[] init = {"-Init", "-Project", project.toString(), "-RenglHome", home.toString()};
        ProjectBuild.run(init);
        String settings = Files.readString(project.resolve("rengl-package.properties"));
        String launcher = Files.readString(project.resolve(LAUNCHER));

        ProjectBuild.run(init);

        assertEquals(settings, Files.readString(project.resolve("rengl-package.properties")));
        assertEquals(launcher, Files.readString(project.resolve(LAUNCHER)));
    }

    @Test
    void updatingAProjectWithoutSettingsSaysToInit(@TempDir Path root) throws Exception {
        Path project = project(root);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> ProjectBuild.run(new String[]{"-Update", "-Project", project.toString(), "-RenglHome", renglFolder(root).toString()}));

        assertTrue(refused.getMessage().contains("-Init"), refused.getMessage());
    }

    @Test
    void theRemovedInstallerUiSettingIsReplaced() {
        List<String> changes = new ArrayList<>();

        List<String> lines = ProjectBuild.upgrade(List.of("name=MyApp", "installer=true", "installerUi=false"), changes);

        assertEquals("installer=plain", lines.get(1));
        assertTrue(lines.get(2).startsWith("#"), lines.get(2));
        assertEquals(3, changes.size(), changes.toString());

        lines = ProjectBuild.upgrade(List.of("installer=true", "installerUi=true"), new ArrayList<>());
        assertEquals("installer=true", lines.get(0));
        assertTrue(lines.get(1).startsWith("#"), lines.get(1));
    }

    @Test
    void launchersAreRepointedOnlyWhereTheyStartThePackager(@TempDir Path root) throws Exception {
        Path home = renglFolder(root);
        Path project = project(root);
        Path ps1 = Files.writeString(home.resolve("rengl-packager").resolve("package-app.ps1"), "");
        Path sh = Files.writeString(home.resolve("rengl-packager").resolve("package-app.sh"), "");
        Path jar = Files.writeString(root.resolve("rengl-packager-9.jar"), "");

        // A launcher written with no RenGL folder known starts one version's jar.
        assertEquals("@echo off\r\npowershell -NoProfile -ExecutionPolicy Bypass -File \"" + ps1 + "\" %*\r\n",
                ProjectBuild.repoint("@echo off\r\njava -jar \"C:\\old\\rengl-packager-0.1.0.jar\" project %*\r\n", project, home, jar, true));
        assertEquals("java -jar \"" + jar + "\" project -Platform all %*",
                ProjectBuild.repoint("java -jar \"C:\\old\\rengl-packager-0.1.0.jar\" project -Platform all %*", project, null, jar, true));
        assertEquals("#!/bin/sh\nexec sh '" + sh + "' \"$@\"\n",
                ProjectBuild.repoint("#!/bin/sh\nexec java -jar '/old/it'\\''s/rengl-packager-0.1.0.jar' project \"$@\"\n", project, home, jar, false));
        assertEquals("exec sh '" + sh + "' \"$@\"",
                ProjectBuild.repoint("exec sh '/old/it'\\''s/rengl-packager/package-app.sh' \"$@\"", project, home, jar, false));

        // Paths written with variables are the user's own.
        String portable = "powershell -File \"%~dp0..\\RenGL\\rengl-packager\\package-app.ps1\" %*";
        assertEquals(portable, ProjectBuild.repoint(portable, project, home, jar, true));
        portable = "exec sh \"$HOME/RenGL/rengl-packager/package-app.sh\" \"$@\"";
        assertEquals(portable, ProjectBuild.repoint(portable, project, home, jar, false));

        assertNull(ProjectBuild.repoint("@echo off\r\nmvn package\r\n", project, home, jar, true));
        assertNull(ProjectBuild.repoint("# sh old/package-app.sh\nmake\n", project, home, jar, false));
    }
}
