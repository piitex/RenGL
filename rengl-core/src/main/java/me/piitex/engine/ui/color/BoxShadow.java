package me.piitex.engine.ui.color;

import me.piitex.engine.ui.theme.Theme;

/**
 * A soft shadow under a box: what floats a menu, a list, a tooltip, a toast or a dialog panel above the window. Give one
 * to an element with {@link Styling#setShadow}, or draw one yourself with
 * {@link me.piitex.engine.gl.renderer.Renderer#drawShadow}. It is only paint: it takes no clicks and adds nothing to the
 * element's size.
 *
 * @param color   the shadow's color; its alpha is how dark it is
 * @param blur    how far the edge is softened, in points; 0 is a hard edge
 * @param offsetY how far below the box it falls, in points
 */
public record BoxShadow(Color color, float blur, float offsetY) {
    /** No shadow, for turning one off where null would mean "use the theme's". */
    public static final BoxShadow NONE = new BoxShadow(Color.TRANSPARENT, 0f, 0f);

    /** The shadow of a floating panel: blur 18, 6 points down, 30% black. */
    public static final BoxShadow SOFT = new BoxShadow(new Color(0f, 0f, 0f, 0.30f), 18f, 6f);

    public BoxShadow {
        if (color == null) color = Color.TRANSPARENT;
        blur = Math.max(0f, blur);
    }

    /** The shadow {@code theme} gives its popups. */
    public static BoxShadow of(Theme theme) {
        return new BoxShadow(theme.getShadowColor(), theme.getShadowBlur(), theme.getShadowOffsetY());
    }

    public boolean isVisible() {
        return color.getA() > 0f;
    }

    /** How far past the box's edges the shadow can reach, in points. */
    public float reach() {
        return isVisible() ? blur * 1.5f + Math.abs(offsetY) : 0f;
    }
}
