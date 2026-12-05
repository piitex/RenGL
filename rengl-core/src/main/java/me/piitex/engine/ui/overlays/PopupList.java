package me.piitex.engine.ui.overlays;

import me.piitex.engine.gl.renderer.Renderer;
import me.piitex.engine.ui.PopupHost;
import me.piitex.engine.ui.color.BoxShadow;
import me.piitex.engine.ui.color.Paint;
import me.piitex.engine.ui.theme.Theme;
import me.piitex.engine.ui.theme.ThemeManager;

/**
 * The look and placement shared by the floating lists of {@link DropdownOverlay} and {@link ComboBoxOverlay}.
 */
final class PopupList {
    static final float GAP = 4f;       // between the field and the open list
    static final float PAD = 5f;       // between the list's edge and its rows
    static final float TEXT_PAD = 12f; // inside a row, before its label
    static final float CHECK_COL = 22f; // kept at the right of the chosen row for its tick

    private PopupList() {
    }

    /** The list's corner radius for a field rounded by {@code fieldRadius}: a square field keeps a square list. */
    static float radius(float fieldRadius) {
        return fieldRadius <= 0f ? 0f : Math.max(fieldRadius, ThemeManager.getCurrent().getPopupCornerRadius());
    }

    static float rowRadius(float listRadius) {
        return Math.max(0f, listRadius - PAD);
    }

    /**
     * Where the top of a list {@code height} tall goes for a field at {@code fieldTop}: below it, or above when there
     * is only room there.
     */
    static float top(PopupHost host, double fieldTop, double fieldHeight, float height) {
        double[] area = host.getPopupArea();
        double below = fieldTop + fieldHeight + GAP, above = fieldTop - GAP - height;
        return (float) (below + height > area[1] + area[3] && above >= area[1] ? above : below);
    }

    static void drawPanel(Renderer renderer, float x, float y, float w, float h, float radius, Paint background) {
        renderer.drawShadow(x, y, w, h, radius, BoxShadow.of(ThemeManager.getCurrent()));
        renderer.drawQuad(x, y, w, h, background, radius);
    }

    /** The tick of the chosen row, in the theme's accent, at the right end of the row. */
    static void drawCheck(Renderer renderer, float rowRight, float rowY, float rowHeight) {
        Theme theme = ThemeManager.getCurrent();
        float cx = rowRight - 13f, cy = rowY + rowHeight / 2f;
        renderer.drawLine(cx - 4f, cy, cx - 1f, cy + 3.5f, theme.getAccent(), 2f);
        renderer.drawLine(cx - 1f, cy + 3.5f, cx + 5f, cy - 4f, theme.getAccent(), 2f);
    }
}
