package me.piitex.engine.ui.color;

import me.piitex.engine.ui.theme.Overridable;

/**
 * An Element's background/border/hover colors and border/corner geometry. Every field
 * is backed by an {@link Overridable}, so a {@link me.piitex.engine.ui.theme.Theme} can
 * drive it as a baseline (via the {@code applyThemeXxx} methods below, called from a
 * {@link me.piitex.engine.ui.theme.Themeable#applyTheme}) while any explicit {@code
 * setXxx} call from application code pins it against every future theme switch. See
 * {@link Overridable}'s own docs for the exact rule. The {@code resetXxx} methods undo a
 * {@code setXxx}, and {@link #followTheme()} undoes them all.
 */
public class Styling {
    /**
     * A paint that is safe to give one element or window when it came from a theme that gives it to many: a
     * {@link ScrollingGradient} is copied, as its scroll position is state and every element that uses one advances it, so
     * sharing it would make them scroll in step and faster the more there are. Anything else is shared as it is, as a
     * {@link Color} and a {@link RainbowColor} (which reads a clock) have no such state.
     */
    public static Paint ownCopy(Paint paint) {
        if (paint instanceof ScrollingGradient scrolling) {
            return new ScrollingGradient(scrolling.getColors(), scrolling.getAngle(), scrolling.getSpeed());
        }
        return paint;
    }


    private final Overridable<Paint> borderColor = new Overridable<>(Color.TRANSPARENT);
    private final Overridable<Paint> backgroundColor = new Overridable<>(Color.TRANSPARENT);
    private final Overridable<Paint> hoverColor = new Overridable<>(Color.TRANSPARENT);
    private boolean hoverFollowsBackground;
    private boolean themeHoverFollowsBackground; // what a reset of the hover color goes back to
    private Paint textHoverColor;
    private BoxShadow shadow;
    private final Overridable<Float> borderThickness = new Overridable<>(1f);
    private final Overridable<Float> cornerRadius = new Overridable<>(0.0f);

    public Paint getBorderColor() {
        return borderColor.get();
    }

    public void setBorderColor(Paint borderColor) {
        this.borderColor.set(borderColor);
    }

    /**
     * Theme-facing counterpart to {@link #setBorderColor}. It is a no-op once that setter has pinned this property. See {@link Overridable}.
     */
    public void applyThemeBorderColor(Paint borderColor) {
        this.borderColor.applyTheme(borderColor);
    }

    /**
     * Undoes {@link #setBorderColor}: the border color follows the theme again, starting now.
     */
    public void resetBorderColor() {
        borderColor.clearExplicit();
    }

    public Paint getBackgroundColor() {
        return backgroundColor.get();
    }

    public void setBackgroundColor(Paint backgroundColor) {
        this.backgroundColor.set(backgroundColor);
    }

    /**
     * Theme-facing counterpart to {@link #setBackgroundColor}. It is a no-op once that setter has pinned this property. See {@link Overridable}.
     */
    public void applyThemeBackgroundColor(Paint backgroundColor) {
        this.backgroundColor.applyTheme(backgroundColor);
    }

    /**
     * Undoes {@link #setBackgroundColor}: the background follows the theme again, starting now.
     */
    public void resetBackgroundColor() {
        backgroundColor.clearExplicit();
    }

    /**
     * The color used while hovered. While {@link #setHoverFollowsBackground following the background} it is the background.
     */
    public Paint getHoverColor() {
        return hoverFollowsBackground ? backgroundColor.get() : hoverColor.get();
    }

    public void setHoverColor(Paint hoverColor) {
        this.hoverFollowsBackground = false;
        this.hoverColor.set(hoverColor);
    }

    /**
     * Makes the hover color track the background color, so an element given only a background color does not
     * switch to the separate hover color when the mouse passes over it. Containers start this way. Any explicit {@link #setHoverColor}
     * or theme hover color ends it.
     */
    public void setHoverFollowsBackground(boolean follows) {
        this.hoverFollowsBackground = follows;
        this.themeHoverFollowsBackground = follows;
    }

    /** Whether the hover color is the background itself. See {@link #setHoverFollowsBackground}. */
    public boolean isHoverFollowsBackground() {
        return hoverFollowsBackground;
    }

    /**
     * Theme-facing counterpart to {@link #setHoverColor}. It is a no-op once that setter has pinned this property. See {@link Overridable}.
     */
    public void applyThemeHoverColor(Paint hoverColor) {
        this.hoverFollowsBackground = false;
        this.themeHoverFollowsBackground = false;
        this.hoverColor.applyTheme(hoverColor);
    }

    /**
     * Undoes {@link #setHoverColor}: the hover color follows the theme again, starting now. On an element whose
     * hover was {@link #setHoverFollowsBackground following the background}, it follows the background again.
     */
    public void resetHoverColor() {
        hoverColor.clearExplicit();
        hoverFollowsBackground = themeHoverFollowsBackground;
    }

    /**
     * The text color used while hovered, or null (the default) to keep the normal text color. Independent of {@link #getHoverColor()}, which paints the background.
     */
    public Paint getTextHoverColor() {
        return textHoverColor;
    }

    /**
     * Sets the text color shown while the element is hovered. Pass null to go back to the normal text color.
     */
    public void setTextHoverColor(Paint textHoverColor) {
        this.textHoverColor = textHoverColor;
    }

    /**
     * The soft shadow drawn under the element's box, or null (the default) for none.
     */
    public BoxShadow getShadow() {
        return shadow;
    }

    /**
     * Sets a shadow under the element's box, such as {@link BoxShadow#SOFT} on a dialog panel; null for none. It is
     * drawn by every element that paints its box through {@link me.piitex.engine.ui.Element#render}, containers
     * included, takes no clicks and adds nothing to the element's size. A parent that clips its children clips it too.
     * Themes leave it alone.
     */
    public void setShadow(BoxShadow shadow) {
        this.shadow = shadow;
    }

    public float getBorderThickness() {
        return borderThickness.get();
    }

    public void setBorderThickness(float borderThickness) {
        this.borderThickness.set(borderThickness);
    }

    /**
     * Theme-facing counterpart to {@link #setBorderThickness}. It is a no-op once that setter has pinned this property. See {@link Overridable}.
     */
    public void applyThemeBorderThickness(float borderThickness) {
        this.borderThickness.applyTheme(borderThickness);
    }

    /**
     * Undoes {@link #setBorderThickness}: the border thickness follows the theme again, starting now.
     */
    public void resetBorderThickness() {
        borderThickness.clearExplicit();
    }

    public float getCornerRadius() {
        return cornerRadius.get();
    }

    public void setCornerRadius(float cornerRadius) {
        this.cornerRadius.set(cornerRadius);
    }

    /**
     * Theme-facing counterpart to {@link #setCornerRadius}. It is a no-op once that setter has pinned this property. See {@link Overridable}.
     */
    public void applyThemeCornerRadius(float cornerRadius) {
        this.cornerRadius.applyTheme(cornerRadius);
    }

    /**
     * Undoes {@link #setCornerRadius}: the corner radius follows the theme again, starting now.
     */
    public void resetCornerRadius() {
        cornerRadius.clearExplicit();
    }

    /**
     * Undoes every {@code setXxx} above at once, so all of these follow the theme again. The text hover color is
     * not themed and is left as it is.
     */
    public void followTheme() {
        resetBackgroundColor();
        resetHoverColor();
        resetBorderColor();
        resetBorderThickness();
        resetCornerRadius();
    }
}
