package me.piitex.engine;

/**
 * How a window covers the screen while it is fullscreen. Set it with {@link WindowOptions#setFullscreenMode} or
 * {@link Window#setFullscreenMode}. It is separate from the {@link WindowStyle}, so a window with a title bar can go
 * borderless fullscreen and get its title bar back when it leaves.
 */
public enum FullscreenMode {

    /**
     * A window with no frame the size of the monitor. The display keeps its resolution, so going in and out is quick
     * and other windows can show over it.
     */
    BORDERLESS,

    /**
     * Takes the monitor for the window alone, at the monitor's current video mode. On macOS this is the same as
     * {@link #BORDERLESS}.
     */
    EXCLUSIVE
}
