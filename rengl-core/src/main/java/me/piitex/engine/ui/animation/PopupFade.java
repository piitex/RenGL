package me.piitex.engine.ui.animation;

import me.piitex.engine.gl.renderer.Renderer;

/**
 * The short entrance of a popup: it fades in while growing from 97% to full size out of the point it opened from. Only
 * what is drawn changes, so the popup takes input from its first frame. Used by the engine's menus and dropdown lists.
 * <p>
 * Call {@link #advance} from update, and put the drawing between {@link #begin} and {@link #end}.
 */
public final class PopupFade {
    private static final float START_SCALE = 0.97f;

    private float elapsed;
    private boolean faded, scaled;

    public void advance(float delta) {
        elapsed += Math.max(0f, delta);
    }

    /**
     * How far in it is, from 0 to 1, eased out, for a fade lasting {@code seconds}. 1 at once if that is 0 or less.
     */
    public float progress(float seconds) {
        if (seconds <= 0f || elapsed >= seconds) return 1f;
        float left = 1f - elapsed / seconds;
        return 1f - left * left * left;
    }

    /**
     * Starts drawing the popup as it is partway in, scaled about ({@code originX}, {@code originY}).
     */
    public void begin(Renderer renderer, float seconds, float originX, float originY) {
        float t = progress(seconds);
        faded = scaled = t < 1f;
        if (!faded) return;
        renderer.pushScale(START_SCALE + (1f - START_SCALE) * t, originX, originY);
        renderer.pushAlpha(t);
    }

    /** Ends what {@link #begin} started. */
    public void end(Renderer renderer) {
        if (faded) renderer.popAlpha();
        if (scaled) renderer.popScale();
        faded = scaled = false;
    }
}
