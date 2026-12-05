package me.piitex.engine.ui.menu;

import me.piitex.engine.gl.renderer.OffscreenRenderer;
import me.piitex.engine.ui.color.BoxShadow;
import me.piitex.engine.ui.color.Color;
import me.piitex.engine.ui.theme.BaseTheme;
import me.piitex.engine.ui.theme.ThemeFile;
import org.jetbrains.skia.Bitmap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The shape settings of popup menus, section headers and the soft shadow. */
class PopupMenuLookTest {
    @Test
    void aHeaderIsNeverSelectable() {
        MenuItem header = MenuItem.header("Recent");
        assertTrue(header.isHeader());
        assertFalse(header.isEnabled());
        header.setEnabled(true);
        assertFalse(header.isEnabled());
    }

    @Test
    void theCornerRadiusIsTheThemesUntilPinned() {
        PopupMenu menu = new PopupMenu();
        assertEquals(12f, menu.getCornerRadius());
        menu.setCornerRadius(3f);
        assertEquals(3f, menu.getCornerRadius());
        menu.setCornerRadius(-1f);
        assertEquals(12f, menu.getCornerRadius());
    }

    @Test
    void aSquareThemeKeepsSquarePopups() {
        BaseTheme theme = new BaseTheme();
        theme.setCornerRadius(0f);
        assertEquals(0f, theme.getPopupCornerRadius());
        assertEquals(0f, theme.getTooltipCornerRadius());
        assertEquals(0f, ThemeFile.copy(theme).getPopupCornerRadius());
    }

    @Test
    void aShadowDarkensAroundTheBoxButNotInsideIt() {
        try (OffscreenRenderer renderer = new OffscreenRenderer(100, 100, 1f)) {
            renderer.clear(1f, 1f, 1f, 1f);
            renderer.begin();
            renderer.drawShadow(30f, 30f, 40f, 40f, 8f, BoxShadow.SOFT);
            renderer.end();
            try (Bitmap pixels = Bitmap.Companion.makeFromImage(renderer.makeImage())) {
                assertTrue(red(pixels, 50, 74) < 240, "shaded just below the box");
                assertEquals(255, red(pixels, 50, 50), "the box itself is left alone");
                assertEquals(255, red(pixels, 2, 2), "and so is what is far from it");
            }
        }
    }

    @Test
    void noShadowDrawsNothing() {
        assertFalse(BoxShadow.NONE.isVisible());
        assertEquals(0f, BoxShadow.NONE.reach());
        try (OffscreenRenderer renderer = new OffscreenRenderer(20, 20, 1f)) {
            renderer.clear(1f, 1f, 1f, 1f);
            renderer.begin();
            renderer.drawShadow(5f, 5f, 10f, 10f, 0f, 4f, 2f, Color.TRANSPARENT);
            renderer.end();
            try (Bitmap pixels = Bitmap.Companion.makeFromImage(renderer.makeImage())) {
                assertEquals(255, red(pixels, 10, 16));
            }
        }
    }

    private static int red(Bitmap bitmap, int x, int y) {
        return (bitmap.getColor(x, y) >> 16) & 0xFF;
    }
}
