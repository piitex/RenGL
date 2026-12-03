# Changelog

## Unreleased

- `MarkdownFormatPreset` reads tables written with pipes, and `FormattedTextOverlay` draws them as a grid: a bold header, columns aligned by the colons in the line of dashes, inline marks and links in the cells, and text that wraps when the table is wider than the page. `FormattedBlock` has a new `table` component (`TextTable`). See [Tables](docs/overlays/formatted-text-overlay.md#tables).
- `FormattedTextOverlay.setLinkHandler(null)` now keeps links turned off after `setSource` or `setPreset`, which used to let them open in the browser again.

## 0.2.0

- RenGL is now open source under the Apache License, Version 2.0, replacing the RenGL Open-Source-Game License 1.0. Closed-source and commercial use are allowed. 0.1.1 and earlier stay under the license they were released with. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
- `rengl-3d`: levels of detail. `Mesh.generateLods` makes simpler levels with meshoptimizer, hand-made ones come from `Mesh.addLod`, `_LODn` node names or glTF `MSFT_lod`, and the scene picks one per node and instance by its error on screen, with a dithered change of level and picture cards for the far distance. On Vulkan, virtual geometry picks clusters of a dense mesh on the GPU. See [Levels of detail](docs/3d/lod.md).
- `TableView` columns can show live controls in their cells (`Column.setCellWidget`), and `ListBox` rows can too (`ListBox.setRowWidget`). See [Controls in cells](docs/containers/table-view.md#controls-in-cells).
- `TreeTableView`, a `TableView` whose rows form a tree, with rows that can be dragged to reorder or reparent them. See [Tree tables](docs/containers/table-view.md#tree-tables).
- Windows now open centered on the primary monitor, counting the title bar and borders. `WindowOptions.setCentered(false)` leaves the placing to the OS as before.
- A light scene with vsync on no longer gets stuck at 60 fps, and a window throttled in the background or minimized no longer spins a CPU core while it waits.
- Physics: a box dropped flat bounces flat, stacks of small or bouncy boxes stay standing instead of shaking apart, and slow bodies that nothing holds keep moving.
- `rengl-packager`: projects can be packaged from macOS and Linux (`package-app.sh`, `install-natives.sh`), the project build having moved into the packager jar. `package-app.ps1` now puts the other platforms' natives where the build looks for them, and finds the engine's version more reliably. See [Packaging](docs/reference/packaging.md).
- The ray tracing shader path and the MetalFX upscaler have now run on an Apple M5.
- `rengl-webview`: with the WKWebView backend (macOS, opt-in), the page now sees the pointer move and hover.
- A menu opened from the keyboard no longer gets taken over by a mouse pointer resting where it appears; the pointer takes over again once it moves.

- Keyboard use and accessibility. `ButtonOverlay`, `CheckBoxOverlay`, `RadioButtonOverlay`, `LinkOverlay` and `SliderOverlay` are now Tab stops: Space or Enter (a gamepad's A) uses them, the arrows, Home and End move a slider, and a focus ring shows where focus is when Tab brought it there. They do not take focus from a click and leave every other key to the game, so a button on a HUD does not break WASD (`Activatable`, and `Focusable.grabsKeyboard()` and `handlesKey()`). Tab scrolls a `ScrollContainer` so the focused control is in view (`ScrollContainer.scrollIntoView`). Apps that took Tab for their own use are unaffected while nothing has focus; one with buttons now gets those as Tab stops.
- Every element has an accessible role, name, description and value (`Element.setAccessibleName`, `setLabelledBy`, `setAccessibleRole`, `setAccessibleHidden`), and `AccessibilityTree.snapshot(window)` reads a window into a tree of `AccessibleNode`s. `Window.setAccessibilityHost` takes an `AccessibilityHost` that hears focus moves, value changes and `Window.announce(...)`; toasts announce themselves.
- `rengl-accessibility`: self-voicing, `Accessibility.enable(window)` speaks each control as Tab lands on it, through SAPI on Windows, `say` on macOS and `spd-say` or `espeak-ng` on Linux. See [Accessibility](docs/input/accessibility.md).
- `rengl-accessibility`: on Windows, NVDA, JAWS and Narrator can read a RenGL window through UI Automation (`UiaHost`, switched on with `Accessibility.enable(window)` together with the self-voicing, which stays quiet while a screen reader runs). The window's controls, their names, roles and values, focus changes, value changes and `Window.announce` text reach the screen reader, and it can press, toggle, select, set a slider and set text. Checked with the Windows UI Automation client interfaces; not yet with NVDA, JAWS or Narrator themselves. macOS (NSAccessibility) and Linux (AT-SPI) are not done.
- Snapshots include 3D. `takeSnapshot` and `takeSnapshotAsync` on a `Viewport3D`, on a container holding one, or on a window with viewports or a `Background3D` now draw the picture the viewport last showed, copied back from the GPU on OpenGL and Vulkan, where they used to leave it out. It is the finished picture as on screen: upscaled to the viewport's size, anti-aliased and tone mapped. A viewport not yet drawn in a window, or in a Metal window, is still left out. See [Snapshots](docs/core/snapshots.md#3d).
- `Window.runOnMainThread`, `SliderOverlay.setValueByUser`, `TextFieldOverlay.setTextByUser` and `TextAreaOverlay.setTextByUser` (a change by assistive technology runs the control's change listeners as a user's would). `ToggleSwitchOverlay` is now an `Activatable`: Tab reaches it, Space or Enter flips it, and it no longer takes every key when focused. `rengl-examples` has an `AccessibilityDemo`.
- `FullscreenMode` (`WindowOptions.setFullscreenMode`, `Window.setFullscreenMode`) picks borderless or exclusive fullscreen apart from the window's frame, so a window with a title bar can go borderless fullscreen and get its title bar back. Until it is set fullscreen follows the style as before. Fullscreen now covers the monitor the window is mostly on instead of always the primary one, and a maximized window going fullscreen comes back maximized at its normal size behind it. See [Fullscreen](docs/core/window.md#fullscreen).
- The mouse in a scene's world. `Scene.setCamera` hands a scene its camera, whose viewport then follows the window, and the new pointer hooks (`onPointerPress`, `onPointerDrag`, `onPointerRelease`, `onPointerMove`, `onPointerExit`, `onPointerScroll`) get presses, drags and wheel turns the interface leaves, in world coordinates, with the pointer held by the scene that took a press until it is released. `Scene.getPickLayer()` hit tests `Pickable`s for it: topmost by z, hover, click told from drag, cursors. `Camera.pan` and `Camera.zoomAt` move the view with the mouse, and `EntityScene.entityAt` finds the entity under a point. A press or wheel turn a scene takes no longer reaches the polled `Input`; nothing changes for scenes that don't use the hooks. See [The pointer in the world](docs/game/pointer.md).
- Interface elements in a scene's world. `Scene.getWorldContainer()` (a `WorldContainer`) holds elements placed in world units and drawn through the scene's camera, so they pan and zoom with the world and work under the mouse at any zoom: clicks, hover, sliders, dragging containers, text fields, scrolling, and dropdowns, menus and pickers that open in the world beside them. `Element.getPointerX()`/`getPointerY()` give the pointer in an element's own space, which widgets now use instead of the window's. See [The interface in the world](docs/game/pointer.md#the-interface-in-the-world).
- `FormID`s are stable between runs, so they can go in a save file. A category's code is now a hash of its class name instead of the order classes were first seen. `FormIDRegistry.restore(long)` rebuilds a saved id and reserves it so `generate` never hands it out again; `claim`, `register`, `pinCategory` and `reset` go with it. The packed layout changed (category 24 bits, local id 32 bits), so `rawValue()` and `toHexString()` differ from 0.1.1. See [Saving FormIDs](docs/reference/utilities.md#saving-formids).

## 0.1.1

- The natives are now `rengl-natives-<platform>` artifacts (`rengl-natives-windows`, `-windows-arm64`, `-linux`, `-linux-arm64`, `-macos`, `-macos-arm64`): a jar with the Skiko runtime and a pom that depends on LWJGL's natives on Maven Central. The per-module and `RenGL` `natives-<platform>` classifier jars are gone, which cuts the Central upload from about 260 MB to about 60 MB. Depend on `rengl-natives-<platform>` where you depended on `RenGL:natives-<platform>`. See [Modules](docs/modules.md#native-libraries).
- `rengl-physx`: NVIDIA PhysX 5 as the solver behind `PhysicsWorld`, switched on with `PhysX.install()` or `world.setBackend(new PhysXBackend())`. Bodies, joints, characters, queries and listeners stay as they are. See [PhysX](docs/3d/physx.md).
- `PhysicsBackend` and `PhysicsBridge` in `rengl-3d`, the interface a solver other than the built-in one plugs into.
- Rich text areas no longer run past the edge on a line that needs shaping (non-Latin text mixed with Latin): every piece of such a line is now shaped, so the pieces add up to the width the line was measured at.
- `PhysicsDemo` and `FastBodiesDemo` use the PhysX backend when it is available.

## 0.1.0

First public release.

- Window, UI toolkit, input and 2D game framework (`rengl-core`).
- Optional modules: audio, video, web views, Vulkan, 3D (including ray tracing), upscaling bindings (FSR, DLSS, MetalFX), spell checking, tile maps, entities, charts, downloads and UI files.
- `RenGL`, the all-in-one artifact that pulls in the modules above except the vendor upscalers, and `rengl-bom` for matching versions.
- `rengl-packager`, which turns an app into a Windows, macOS or Linux installer.
- On Maven Central as `io.github.piitex`. Natives jars for Windows, Linux and macOS (x86-64 and arm64) are published with `RenGL`.
- Released under the RenGL Open-Source-Game License 1.0. See [LICENSE](LICENSE).

Known gaps are listed in [known limitations](docs/reference/known-limitations.md), and the configurations nobody has run yet are tracked in the issue tracker.
