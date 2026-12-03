# Getting started

[Documentation](README.md)

## Requirements

- **JDK 25.** The project compiles with `maven.compiler.source/target = 25`.
- **Maven.** IntelliJ ships one, or install your own.
- **A GPU/driver that supports OpenGL 3.3 core** (Windows/Linux) or **Metal** (macOS). Vulkan 1.1 is an optional alternative on any of them, see [Rendering APIs](core/rendering-apis.md). The optional [3D layer](3d/README.md) needs OpenGL or Vulkan, so on macOS a 3D program asks for Vulkan.

## Dependencies

RenGL is a set of Maven modules. Start with `rengl-core` and add the others when you need them (audio, video, Vulkan,
3D, spell checking, ...), or depend on `io.github.piitex:RenGL` for all of them. [Modules](modules.md) lists them.

```xml
<dependency>
    <groupId>io.github.piitex</groupId>
    <artifactId>rengl-core</artifactId>
    <version>0.2.0</version>
</dependency>
```

That is the Java side. The native libraries (LWJGL's and Skiko's) are a separate artifact per platform,
`rengl-natives-<platform>`, so a project also needs the one for the platform it runs on. [Setting up a Maven project](#setting-up-a-maven-project) shows how.

## Setting up a Maven project

RenGL is on Maven Central, so a project only needs a `pom.xml` that picks the natives for each platform.

### Using an unreleased build

Skip this to use a release. To build against the source instead, put the engine in your local Maven repository, in the
folder you cloned RenGL into (`mvnw.cmd` on Windows), and give your pom the version the clone has:

```bash
./mvnw install -DskipTests
```

This installs every module into `~/.m2`. The native libraries of the six platforms come as separate artifacts,
`rengl-natives-<platform>`, which are not part of that command. Install them with:

```bash
./mvnw -q -f rengl-natives/pom.xml -DskipTests -Dmaven.javadoc.skip=true install
```

Each one holds the Skiko runtime of its platform and depends on LWJGL's natives for it, which Maven downloads from
Maven Central, so this needs the internet but no other operating system. The platforms are `windows`, `windows-arm64`,
`linux`, `linux-arm64`, `macos` and `macos-arm64`. `rengl-packager\install-natives.ps1` (Windows) and
`rengl-packager/install-natives.sh` (macOS, Linux) run the same command for you.
(`./mvnw install -DskipTests -Dnatives.platform=all` installs the engine and the natives artifacts in one go.) Repeat
all of it when you update the engine.

### The pom

A project depends on the engine twice: the engine jars, and the `rengl-natives-<platform>` artifact, which brings the
native libraries. The platform comes from a property that one profile per platform sets, so the same `pom.xml` builds
on Windows, Linux and macOS:

```xml
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <groupId>com.example</groupId>
    <artifactId>myapp</artifactId>
    <version>1.0</version>

    <properties>
        <maven.compiler.source>25</maven.compiler.source>
        <maven.compiler.target>25</maven.compiler.target>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <rengl.version>0.2.0</rengl.version>
        <!-- JVM flags for running the app. The macOS profiles below add -XstartOnFirstThread. -->
        <rengl.jvmargs>--enable-native-access=ALL-UNNAMED</rengl.jvmargs>
    </properties>

    <dependencies>
        <dependency>
            <groupId>io.github.piitex</groupId>
            <artifactId>RenGL</artifactId>
            <version>${rengl.version}</version>
        </dependency>
        <!-- The native libraries (LWJGL and Skiko) of the platform the profiles below pick. -->
        <dependency>
            <groupId>io.github.piitex</groupId>
            <artifactId>rengl-natives-${rengl.natives}</artifactId>
            <version>${rengl.version}</version>
        </dependency>
    </dependencies>

    <profiles>
        <profile>
            <id>rengl-windows-x64</id>
            <activation><os><family>windows</family><arch>amd64</arch></os></activation>
            <properties><rengl.natives>windows</rengl.natives></properties>
        </profile>
        <profile>
            <id>rengl-windows-arm64</id>
            <activation><os><family>windows</family><arch>aarch64</arch></os></activation>
            <properties><rengl.natives>windows-arm64</rengl.natives></properties>
        </profile>
        <profile>
            <id>rengl-linux-x64</id>
            <activation><os><family>unix</family><name>linux</name><arch>amd64</arch></os></activation>
            <properties><rengl.natives>linux</rengl.natives></properties>
        </profile>
        <profile>
            <id>rengl-linux-arm64</id>
            <activation><os><family>unix</family><name>linux</name><arch>aarch64</arch></os></activation>
            <properties><rengl.natives>linux-arm64</rengl.natives></properties>
        </profile>
        <profile>
            <id>rengl-macos-x64</id>
            <activation><os><family>mac</family><arch>x86_64</arch></os></activation>
            <properties>
                <rengl.natives>macos</rengl.natives>
                <rengl.jvmargs>-XstartOnFirstThread --enable-native-access=ALL-UNNAMED</rengl.jvmargs>
            </properties>
        </profile>
        <profile>
            <id>rengl-macos-arm64</id>
            <activation><os><family>mac</family><arch>aarch64</arch></os></activation>
            <properties>
                <rengl.natives>macos-arm64</rengl.natives>
                <rengl.jvmargs>-XstartOnFirstThread --enable-native-access=ALL-UNNAMED</rengl.jvmargs>
            </properties>
        </profile>
    </profiles>

    <build>
        <plugins>
            <!-- mvn compile exec:exec runs the app with the right flags for the platform. -->
            <plugin>
                <groupId>org.codehaus.mojo</groupId>
                <artifactId>exec-maven-plugin</artifactId>
                <version>3.5.0</version>
                <configuration>
                    <executable>java</executable>
                    <arguments>
                        <argument>${rengl.jvmargs}</argument>
                        <argument>-classpath</argument>
                        <classpath/>
                        <argument>com.example.Main</argument>
                    </arguments>
                </configuration>
            </plugin>
        </plugins>
    </build>
</project>
```

Maven picks the profile that matches the computer it runs on:

| Computer | Profile | `rengl.natives` | Artifact |
|---|---|---|---|
| Windows, x86-64 | `rengl-windows-x64` | `windows` | `rengl-natives-windows` |
| Windows, arm64 | `rengl-windows-arm64` | `windows-arm64` | `rengl-natives-windows-arm64` |
| Linux, x86-64 | `rengl-linux-x64` | `linux` | `rengl-natives-linux` |
| Linux, arm64 | `rengl-linux-arm64` | `linux-arm64` | `rengl-natives-linux-arm64` |
| macOS, Intel | `rengl-macos-x64` | `macos` | `rengl-natives-macos` |
| macOS, Apple silicon | `rengl-macos-arm64` | `macos-arm64` | `rengl-natives-macos-arm64` |

The names are LWJGL's, so `macos` is the Intel Mac, and `linux` and `windows` are x86-64. The Skiko runtime is inside the
natives artifact's jar, so a program cannot start without it, even on its own platform. The artifact's pom pulls in the
LWJGL natives the engine's modules use (GLFW, OpenGL, stb, OpenAL, Opus, assimp, shaderc and the rest), whichever modules
you take.

To build for a platform other than the one you are on, name it yourself instead of letting a profile pick it:
`mvn -Drengl.natives=linux package`.

Run `mvn help:active-profiles` to see which profile Maven picked. If a build against an unreleased version says it cannot
find `rengl-natives-...`, that platform's [natives artifact was not installed](#using-an-unreleased-build).

### Taking only some modules

A project that depends on individual modules adds the same single natives artifact; it does not depend on which modules
you take. Import the [BOM](modules.md#using-them) so the versions agree:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.piitex</groupId>
            <artifactId>rengl-bom</artifactId>
            <version>${rengl.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.piitex</groupId>
        <artifactId>rengl-core</artifactId>
    </dependency>
    <dependency>
        <groupId>io.github.piitex</groupId>
        <artifactId>rengl-audio</artifactId>
    </dependency>
    <dependency>
        <groupId>io.github.piitex</groupId>
        <artifactId>rengl-natives-${rengl.natives}</artifactId>
    </dependency>
</dependencies>
```

`rengl-vulkan` needs nothing extra on Windows and Linux (they use the system's Vulkan driver); on macOS the natives
artifact carries MoltenVK. [Modules](modules.md#native-libraries) has the list of what each module needs.

## Building the engine from source

To work on RenGL itself rather than use it:

```bash
mvn compile
```

The native libraries (LWJGL and Skiko) are picked automatically by OS and architecture through Maven
profiles (`lwjgl-natives-<os>-<arch>`). Supported: Linux, macOS and Windows, each on x86-64 and arm64.

To publish, `-Dnatives.platform=all` (or the `natives-bundle-all` profile) also builds the `rengl-natives-<platform>`
artifacts, six small jars that need the Skiko runtime of every platform:

```bash
./mvnw -DskipTests -Dnatives.platform=all package
```

## Running

Run the class that calls `Engine.start`. With the pom above, `mvn compile exec:exec` runs `com.example.Main` with the
right flags for your platform. To run it any other way, pass these JVM flags yourself (the demos use them):

```text
-XstartOnFirstThread --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=deny
```

- `-XstartOnFirstThread` matters on macOS, where windowing calls have to happen on the process's first thread. It is needed for Vulkan too.
- The other two flags reduce JVM warnings about native access.

The window uses the platform's usual graphics API (Metal on macOS, OpenGL elsewhere). To use Vulkan, or to see which one
you got, see [Rendering APIs](core/rendering-apis.md).

## Your first window

Every program follows the same four steps: create a [`Window`](core/window.md), put a [`Container`](containers/container.md) in it, put elements in the
container, then hand the window to an [`Engine`](core/engine.md).

```java
import me.piitex.engine.Engine;
import me.piitex.engine.Window;
import me.piitex.engine.WindowOptions;
import me.piitex.engine.ui.containers.Container;
import me.piitex.engine.ui.color.Color;
import me.piitex.engine.ui.overlays.TextOverlay;

public class Hello {
    public static void main(String[] args) {
        // 1. The window (title + size).
        Window window = new Window(new WindowOptions("Hello RenGL").setDimensions(1280, 720));

        // 2. A container that fills the window. Elements start transparent, so the
        // window's own background shows through it.
        Container root = new Container(1280, 720);
        window.addContainer(root);

        // 3. Elements. x/y is the top-left corner.
        TextOverlay title = new TextOverlay("Hello, RenGL!", 48f, Color.BLACK);
        title.setPosition(50, 50);
        root.addElement(title);

        // 4. Start the engine. This call blocks until the window is closed.
        new Engine().start(window);
    }
}
```

`Engine.start` does not return until the window closes, so build the whole UI *before* calling it.
Anything you need to do afterward, such as reacting to input, happens inside callbacks.

## A slightly bigger example

Widgets go inside a layout so you do not position each one by hand. This puts a themed panel in the middle
of the window with a text field and a button.

```java
import me.piitex.engine.*;
import me.piitex.engine.ui.containers.Container;
import me.piitex.engine.ui.layout.Layout;
import me.piitex.engine.ui.layout.VerticalLayout;
import me.piitex.engine.ui.overlays.*;
import me.piitex.engine.ui.theme.DarkTheme;
import me.piitex.engine.ui.theme.ThemeManager;

public class Form {
    public static void main(String[] args) {
        ThemeManager.setCurrent(new DarkTheme()); // before building, so everything starts dark
        Window window = new Window(new WindowOptions("Form").setDimensions(800, 600));

        Container root = new Container(800, 600);
        window.addContainer(root);

        VerticalLayout panel = new VerticalLayout(250, 150, 300, 300);
        panel.setSpacing(16);
        panel.setPadding(20);
        panel.setAlignment(Layout.Alignment.TOP_CENTER);
        panel.useTheme(); // opt this panel into theme colors
        root.addElement(panel);

        TextFieldOverlay name = new TextFieldOverlay(200, 28);
        name.setPlaceholder("Your name...");
        panel.addElement(name);

        ButtonOverlay submit = new ButtonOverlay("Submit", 200, 36);
        submit.onAction(() -> System.out.println("Hello, " + name.getText()));
        panel.addElement(submit);

        new Engine().start(window);
    }
}
```

## Where to go next

- How the pieces fit together: [Architecture](architecture.md).
- Positioning things automatically: [Layouts](layouts/README.md).
- A tour of every widget: [Overlay catalog](overlays/README.md).
- Colors, borders, and dark mode: [Styling](styling/styling.md) and [Theming](styling/theming.md).
- 3D inside your UI, which is optional: [3D](3d/README.md).
