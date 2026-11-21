package me.piitex.engine.game;

import me.piitex.engine.utils.flags.GeneratedClass;
import org.lwjgl.glfw.GLFW;

/**
 * The pointer as a {@link Scene}'s pointer hooks and its {@link PickLayer} see it.
 *
 * @param x       the world point under the pointer: the window point turned through the scene's
 *                {@link Scene#getCamera() camera}, or the window point itself when the scene has none
 * @param y       see {@code x}
 * @param screenX the pointer in window coordinates
 * @param screenY see {@code screenX}
 * @param deltaX  how far the pointer moved since the last event, in window points; 0 for a press or release. To pan
 *                a camera by a drag, pass these to {@link me.piitex.engine.graphics.Camera#pan}
 * @param deltaY  see {@code deltaX}
 * @param button  the button pressed or released ({@code GLFW_MOUSE_BUTTON_*}), or -1 for a move or a wheel turn
 * @param buttons the buttons held, bit n for button n
 * @param mods    the modifier keys held ({@code GLFW_MOD_*})
 * @param scrollX the wheel offsets of a wheel turn, 0 for anything else
 * @param scrollY see {@code scrollX}
 */
@GeneratedClass(prompter = "piitex", model = "Claude Opus 5.5", reviewed = false)
public record PointerEvent(float x, float y, float screenX, float screenY, float deltaX, float deltaY,
                           int button, int buttons, int mods, double scrollX, double scrollY) {

    /**
     * Whether {@code button} is held.
     */
    public boolean isDown(int button) {
        return button >= 0 && button < 31 && (buttons & (1 << button)) != 0;
    }

    /**
     * Whether this is a press or release of the left button.
     */
    public boolean isLeft() {
        return button == GLFW.GLFW_MOUSE_BUTTON_LEFT;
    }

    /**
     * Whether this is a press or release of the right button.
     */
    public boolean isRight() {
        return button == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
    }

    /**
     * Whether this is a press or release of the middle button.
     */
    public boolean isMiddle() {
        return button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
    }

    /**
     * The same event with the world point set to ({@code worldX}, {@code worldY}).
     */
    PointerEvent atWorld(float worldX, float worldY) {
        return new PointerEvent(worldX, worldY, screenX, screenY, deltaX, deltaY, button, buttons, mods, scrollX, scrollY);
    }
}
