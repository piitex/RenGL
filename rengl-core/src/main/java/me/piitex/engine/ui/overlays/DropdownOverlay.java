package me.piitex.engine.ui.overlays;

import me.piitex.engine.ui.text.TextShaping;
import me.piitex.engine.ui.text.FontMetricsCompat;
import me.piitex.engine.ui.text.FontScalable;
import me.piitex.engine.ui.PopupHost;
import me.piitex.engine.gl.renderer.Renderer;
import me.piitex.engine.input.MouseTracker;
import me.piitex.engine.ui.containers.Container;
import me.piitex.engine.ui.CursorMode;
import me.piitex.engine.ui.Focusable;
import me.piitex.engine.ui.animation.PopupFade;
import me.piitex.engine.ui.scroll.ScrollBarStyle;
import me.piitex.engine.ui.scroll.Scrollable;
import me.piitex.engine.ui.color.Color;
import me.piitex.engine.ui.color.AnimatedPaint;
import me.piitex.engine.ui.color.Paint;
import me.piitex.engine.ui.text.Font;
import me.piitex.engine.ui.theme.Overridable;
import me.piitex.engine.ui.theme.Theme;
import me.piitex.engine.ui.theme.ThemeManager;
import me.piitex.engine.ui.theme.Themeable;
import org.jetbrains.skia.Typeface;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A closed box showing the current choice; clicking it opens a floating list of
 * {@code T} items above everything else, the same role JavaFX's {@code ComboBox}/
 * {@code ChoiceBox} plays. The list is shown through {@link Window#showPopup}, so it
 * paints over sibling Elements and Containers, dismisses on an outside click or Escape,
 * and isn't clipped by a parent {@link me.piitex.engine.ui.scroll.ScrollContainer}. It
 * follows the box if the box moves while it is open.
 * <p>
 * The box is themed like {@link TextFieldOverlay}'s field (field background/hover/border
 * tokens, text color from {@link Theme#getText()}); the open list reuses this
 * overlay's own {@link #getStyling()} colors, so pinning them here restyles both, with
 * the {@link Theme#getSelection()} color marking the selected row. Only a plain {@link
 * Color} background/border is honored for the list. A list with more items than
 * {@link #setMaxVisibleRows} shows a scrollbar along its right edge (see
 * {@link #getScrollBarStyle()}); the wheel scrolls it and its thumb can be dragged.
 * <p>
 * This overlay registers its own {@link #onMouseClick} handler to open and close the
 * list; replacing that handler stops the dropdown from opening, so use
 * {@link #onSelect} to react to choices. It is also {@link Focusable}: Tab to it, then
 * Up and Down change the selection and Enter or Space opens the list.
 */
public class DropdownOverlay<T> extends Overlay implements Themeable, Focusable, FontScalable {
    private final List<T> items = new ArrayList<>();
    private int selectedIndex = -1;
    private String placeholder = "Select...";
    private Function<T, String> labelProvider = item -> String.valueOf(item);
    private Consumer<T> onSelect;
    private int maxVisibleRows = 8;
    private float fontSize = 16f;
    private final Overridable<Paint> textColor = new Overridable<>(Color.BLACK);
    private final Overridable<Paint> placeholderColor = new Overridable<>(Color.LIGHT_GRAY);
    private final Overridable<Paint> selectionColor = new Overridable<>(new Color(0.60f, 0.78f, 1.0f, 0.55f));
    private ScrollBarStyle scrollBarStyle = new ScrollBarStyle();

    private org.jetbrains.skia.Font font;
    private Typeface fontTypeface;
    private ListPopup popup;

    public DropdownOverlay(double width, double height) {
        setWidth(width);
        setHeight(height);
        setCursorMode(CursorMode.POINTER);
        setFocusTraversable(true);
        setBuiltInClickListener(event -> toggleOpen());
        ThemeManager.register(this);
    }

    /* Items / selection */

    public void addItem(T item) {
        items.add(item);
    }

    /**
     * Replaces every item and clears the selection (without firing {@link #onSelect}).
     */
    public void setItems(Collection<? extends T> newItems) {
        close();
        items.clear();
        items.addAll(newItems);
        selectedIndex = -1;
    }

    public List<T> getItems() {
        return java.util.Collections.unmodifiableList(items);
    }

    /**
     * The chosen item, or null if nothing is selected.
     */
    public T getSelected() {
        return selectedIndex >= 0 && selectedIndex < items.size() ? items.get(selectedIndex) : null;
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    /**
     * Selects {@code item} (or clears with null / an unknown item) without firing {@link #onSelect}.
     */
    public void setSelected(T item) {
        selectedIndex = item == null ? -1 : items.indexOf(item);
    }

    /**
     * Selects by index, or clears if out of range, without firing {@link #onSelect}.
     */
    public void setSelectedIndex(int index) {
        selectedIndex = index >= 0 && index < items.size() ? index : -1;
    }

    /**
     * Fired with the new item whenever the USER picks one (click or keyboard), not on programmatic setSelected.
     */
    public void onSelect(Consumer<T> onSelect) {
        this.onSelect = onSelect;
    }

    /**
     * How each item is turned into text. Defaults to {@code String.valueOf}.
     */
    public void setLabelProvider(Function<T, String> labelProvider) {
        this.labelProvider = labelProvider == null ? String::valueOf : labelProvider;
    }

    /**
     * Text shown in the closed box while nothing is selected.
     */
    public void setPlaceholder(String placeholder) {
        this.placeholder = placeholder == null ? "" : placeholder;
    }

    /**
     * Rows shown before the open list scrolls. Default 8.
     */
    public void setMaxVisibleRows(int maxVisibleRows) {
        this.maxVisibleRows = Math.max(1, maxVisibleRows);
    }

    /**
     * The colors, thickness, and corner radius of the open list's scrollbar, shown when it has more items than
     * {@link #setMaxVisibleRows}. This is the same {@link ScrollBarStyle} class
     * {@link me.piitex.engine.ui.scroll.ScrollContainer} uses. Mutate it in place, or replace it wholesale.
     */
    public ScrollBarStyle getScrollBarStyle() {
        return scrollBarStyle;
    }

    public void setScrollBarStyle(ScrollBarStyle scrollBarStyle) {
        this.scrollBarStyle = scrollBarStyle == null ? new ScrollBarStyle() : scrollBarStyle;
    }

    public float getFontSize() {
        return fontSize;
    }

    public void setFontSize(float fontSize) {
        this.fontSize = fontSize;
        closeFont();
    }

    @Override
    public float[] getFontSizes() {
        return new float[]{fontSize};
    }

    @Override
    public void setFontSizes(float[] sizes) {
        setFontSize(sizes[0]);
    }

    public Paint getTextColor() {
        return textColor.get();
    }

    /**
     * Pins the text color against theme switches. See {@link Overridable}.
     */
    public void setTextColor(Paint color) {
        textColor.set(color);
    }

    /* Open / close */

    public boolean isOpen() {
        return popup != null;
    }

    public void toggleOpen() {
        if (isOpen()) close();
        else open();
    }

    public void open() {
        if (isOpen() || items.isEmpty()) return;
        PopupHost host = getPopupHost();
        if (host == null) return;

        ListPopup p = new ListPopup();
        float rowH = (float) getHeight();
        int rows = Math.min(items.size(), maxVisibleRows);
        float h = rows * rowH + 2 * PopupList.PAD;
        // The popup is a top-level container, so it is positioned in the host's coordinates.
        float y = PopupList.top(host, getAbsoluteY(), getHeight(), h); // upward when there is only room there
        p.upward = y < getAbsoluteY();
        p.setBounds(getAbsoluteX(), y, getWidth(), h);
        p.scrollToRevealSelected();
        popup = p;
        host.showPopup(p, this, () -> popup = null);
    }

    public void close() {
        if (popup == null) return;
        PopupHost host = getPopupHost();
        if (host != null) {
            host.closePopup(); // its dismiss callback clears `popup`
        }
        popup = null;
    }

    private void choose(int index) {
        selectedIndex = index;
        if (onSelect != null) onSelect.accept(getSelected());
        notifyAccessibleChange();
    }

    @Override
    public void update(float delta) {
        super.update(delta);
        scrollBarStyle.advance(delta);
        AnimatedPaint.advanceIfAnimated(textColor.get(), delta);
        AnimatedPaint.advanceIfAnimated(placeholderColor.get(), delta);
        AnimatedPaint.advanceIfAnimated(selectionColor.get(), delta);
    }

    /* Theming */

    @Override
    public void applyTheme(Theme theme) {
        getStyling().applyThemeBackgroundColor(theme.getFieldBackground());
        getStyling().applyThemeHoverColor(theme.getFieldHoverBackground());
        getStyling().applyThemeBorderColor(theme.getFieldBorder());
        getStyling().applyThemeBorderThickness(theme.getBorderThickness());
        getStyling().applyThemeCornerRadius(theme.getCornerRadius());
        textColor.applyTheme(theme.getText());
        placeholderColor.applyTheme(theme.getPlaceholderText());
        selectionColor.applyTheme(theme.getSelection());
        scrollBarStyle.applyThemeTrackColor(theme.getScrollTrack());
        scrollBarStyle.applyThemeThumbColor(theme.getScrollThumb());
    }

    @Override
    public void followTheme() {
        super.followTheme();
        textColor.clearExplicit();
        placeholderColor.clearExplicit();
        selectionColor.clearExplicit();
        scrollBarStyle.followTheme();
    }

    /* Rendering */

    private org.jetbrains.skia.Font getFont() {
        Typeface typeface = Font.getDefault();
        if (font == null || typeface != fontTypeface) {
            closeFont();
            font = new org.jetbrains.skia.Font(typeface, fontSize);
            fontTypeface = typeface;
        }
        return font;
    }

    private void closeFont() {
        if (font != null) {
            font.close();
            font = null;
        }
    }

    private void drawLabel(Renderer renderer, String text, float x, float y, float h, Paint color) {
        org.jetbrains.skia.Font f = getFont();
        float textH = FontMetricsCompat.of(f).getHeight();
        renderer.drawText(text, x, y + (h - textH) / 2f, f, color);
    }

    @Override
    public void render(Renderer renderer) {
        if (!isEnabled()) return;
        super.render(renderer);

        float x = (float) getX(), y = (float) getY(), w = (float) getWidth(), h = (float) getHeight();
        float pad = 8f;
        T selected = getSelected();
        org.jetbrains.skia.Font f = getFont();
        float maxTextW = w - pad * 2 - h * 0.6f;

        renderer.pushClip(x, y, w - h * 0.6f, h);
        if (selected != null) {
            String label = labelProvider.apply(selected);
            float shift = Math.max(0f, maxTextW - TextShaping.width(f, label)) * textAlignH(0f);
            drawLabel(renderer, label, x + pad + shift, y, h, resolveTextColor(textColor.get()));
        } else {
            drawLabel(renderer, placeholder, x + pad, y, h, placeholderColor.get());
        }
        renderer.popClip();

        // Chevron on the right: down when closed, up when open.
        float cx = x + w - h * 0.45f, cy = y + h / 2f, r = Math.min(h * 0.14f, 5f);
        float dy = isOpen() ? -r * 0.6f : r * 0.6f;
        renderer.drawLine(cx - r, cy - dy, cx, cy + dy, textColor.get(), 2f);
        renderer.drawLine(cx, cy + dy, cx + r, cy - dy, textColor.get(), 2f);
    }

    /* Keyboard */

    @Override
    public void onFocusGained() {
    }

    @Override
    public void onFocusLost() {
    }

    @Override
    public void onCharTyped(int codepoint) {
    }

    @Override
    public void onKeyPressed(int key, int action, int mods) {
        if (action == GLFW.GLFW_RELEASE) return;
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) {
            if (action == GLFW.GLFW_PRESS) toggleOpen();
        } else if ((key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_UP) && !items.isEmpty()) {
            int next = selectedIndex + (key == GLFW.GLFW_KEY_DOWN ? 1 : -1);
            if (next >= 0 && next < items.size()) choose(next);
        }
    }

    /**
     * The floating list. A Container (so {@link Window#showPopup} and the input
     * system's hit-testing treat it like any top-level Container) that draws and
     * hit-tests its rows itself rather than holding child Elements. When the rows do not
     * all fit it reserves a strip on its right edge for a scrollbar, whose thumb can be
     * dragged and whose track jumps to the pressed spot.
     */
    private class ListPopup extends Container implements Scrollable {
        private float scroll; // in rows' worth of pixels, 0 = top
        private boolean draggingThumb;
        private double dragAnchorMouseY, dragAnchorScroll;
        private final PopupFade fade = new PopupFade();
        private boolean upward;

        ListPopup() {
            super(0, 0);
            setCursorMode(CursorMode.POINTER);
            onMouseClick(event -> {
                if (onBar(event.getMouseX(), event.getMouseY())) return; // the scrollbar drag handles it
                int index = rowAt(event.getMouseY());
                if (index >= 0 && index < items.size()) {
                    choose(index);
                    close();
                }
            });
        }

        private float rowHeight() {
            return (float) DropdownOverlay.this.getHeight();
        }

        /** The height the rows show in: the list less the padding above and below them. */
        private float viewHeight() {
            return (float) getHeight() - 2 * PopupList.PAD;
        }

        private float maxScroll() {
            return Math.max(0f, items.size() * rowHeight() - viewHeight());
        }

        /** The row at {@code mouseY}, or -1 in the padding above and below the rows. */
        private int rowAt(double mouseY) {
            double local = mouseY - getY() - PopupList.PAD;
            if (local < 0 || local >= viewHeight()) return -1;
            return (int) Math.floor((local + scroll) / rowHeight());
        }

        /**
         * Width of the strip on the right edge the scrollbar takes, or 0 when every row fits.
         */
        private float barStrip() {
            if (maxScroll() <= 0f) return 0f;
            return scrollBarStyle.getThickness() + 2 * scrollBarStyle.getMargin(); // the list's own padding is outside it
        }

        private boolean onBar(double px, double py) {
            return barStrip() > 0f && px >= getX() + getWidth() - PopupList.PAD - barStrip() && contains(px, py);
        }

        private double trackX() {
            return getX() + getWidth() - PopupList.PAD / 2 - scrollBarStyle.getThickness() - scrollBarStyle.getMargin();
        }

        private double trackY() {
            return getY() + PopupList.PAD + scrollBarStyle.getMargin();
        }

        private double trackHeight() {
            return Math.max(0, viewHeight() - 2 * scrollBarStyle.getMargin());
        }

        private double thumbLength() {
            double trackH = trackHeight();
            double raw = trackH * viewHeight() / (items.size() * rowHeight());
            return Math.max(scrollBarStyle.getMinThumbLength(), Math.min(trackH, raw));
        }

        private double thumbY() {
            double travel = trackHeight() - thumbLength();
            if (maxScroll() <= 0f || travel <= 0) return trackY();
            return trackY() + travel * (scroll / maxScroll());
        }

        private void scrollToThumbY(double thumbTop) {
            double travel = trackHeight() - thumbLength();
            double ratio = travel > 0 ? (thumbTop - trackY()) / travel : 0;
            scroll = (float) Math.max(0, Math.min(ratio * maxScroll(), maxScroll()));
        }

        /**
         * A press on the scrollbar strip drags the thumb. Anywhere else the press picks a row, so nothing drags.
         */
        @Override
        public boolean canDrag(double x, double y) {
            return onBar(x, y);
        }

        @Override
        public void onDragStart(double x, double y) {
            double thumbTop = thumbY(), length = thumbLength();
            if (y < thumbTop || y > thumbTop + length) {
                scrollToThumbY(y - length / 2); // pressed the track: center the thumb on the pointer, then drag it
            }
            draggingThumb = true;
            dragAnchorMouseY = y;
            dragAnchorScroll = scroll;
        }

        @Override
        public void onDragUpdate(double x, double y) {
            if (!draggingThumb) return;
            double travel = trackHeight() - thumbLength();
            double ratio = travel > 0 ? (y - dragAnchorMouseY) / travel : 0;
            scroll = (float) Math.max(0, Math.min(dragAnchorScroll + ratio * maxScroll(), maxScroll()));
        }

        @Override
        public void onDragEnd(double x, double y) {
            draggingThumb = false;
        }

        void scrollToRevealSelected() {
            if (selectedIndex < 0) return;
            float top = selectedIndex * rowHeight();
            float bottom = top + rowHeight();
            if (top < scroll) scroll = top;
            else if (bottom > scroll + viewHeight()) scroll = bottom - viewHeight();
            scroll = Math.max(0f, Math.min(scroll, maxScroll()));
        }

        @Override
        public void onScroll(double deltaX, double deltaY) {
            scroll = Math.max(0f, Math.min(scroll - (float) deltaY * rowHeight(), maxScroll()));
        }

        @Override
        public void update(float delta) {
            super.update(delta);
            fade.advance(delta);
        }

        @Override
        public void render(Renderer renderer) {
            DropdownOverlay<T> owner = DropdownOverlay.this;
            float x = (float) getX(), y = (float) getY(), w = (float) getWidth(), h = (float) getHeight();
            float rowH = rowHeight();
            float radius = PopupList.radius(owner.getStyling().getCornerRadius());
            float rowRadius = PopupList.rowRadius(radius);
            Paint bg = owner.getStyling().getBackgroundColor();
            Paint hoverPaint = owner.getStyling().getHoverColor();
            Paint border = owner.getStyling().getBorderColor();

            fade.begin(renderer, ThemeManager.getCurrent().getPopupFadeSeconds(), x, upward ? y + h : y);
            PopupList.drawPanel(renderer, x, y, w, h, radius, bg);

            float strip = barStrip();
            float rowX = x + PopupList.PAD, rowW = w - 2 * PopupList.PAD - strip; // rows stop short of the scrollbar
            float viewY = y + PopupList.PAD, viewH = viewHeight();
            renderer.pushClip(rowX, viewY, rowW, viewH, rowRadius);
            double mx = getPointerX(), my = getPointerY();
            int hoverRow = MouseTracker.isInWindow() && contains(mx, my) && !onBar(mx, my) ? rowAt(my) : -1;
            int first = Math.max(0, (int) (scroll / rowH));
            for (int i = first; i < items.size(); i++) {
                float rowY = viewY + i * rowH - scroll;
                if (rowY >= viewY + viewH) break;
                boolean chosen = i == selectedIndex;
                if (chosen) {
                    renderer.drawQuad(rowX, rowY, rowW, rowH, owner.selectionColor.get(), rowRadius);
                } else if (i == hoverRow) {
                    renderer.drawQuad(rowX, rowY, rowW, rowH, hoverPaint, rowRadius);
                }
                float labelW = rowW - PopupList.TEXT_PAD - (chosen ? PopupList.CHECK_COL : 0f);
                renderer.pushClip(rowX, rowY, PopupList.TEXT_PAD + labelW, rowH);
                owner.drawLabel(renderer, owner.labelProvider.apply(items.get(i)), rowX + PopupList.TEXT_PAD, rowY, rowH, owner.textColor.get());
                renderer.popClip();
                if (chosen) PopupList.drawCheck(renderer, rowX + rowW, rowY, rowH);
            }
            renderer.popClip();

            if (strip > 0f) {
                float thickness = scrollBarStyle.getThickness(), barRadius = scrollBarStyle.getCornerRadius();
                Paint track = scrollBarStyle.getTrackColor();
                if (track != null) {
                    renderer.drawQuad((float) trackX(), (float) trackY(), thickness, (float) trackHeight(), track, barRadius);
                }
                Paint thumb = draggingThumb ? scrollBarStyle.getThumbActiveColor() : scrollBarStyle.getThumbColor();
                if (thumb != null) {
                    renderer.drawQuad((float) trackX(), (float) thumbY(), thickness, (float) thumbLength(), thumb, barRadius);
                }
            }

            renderer.drawBorder(x, y, w, h, border, owner.getStyling().getBorderThickness(), radius);
            fade.end(renderer);
        }
    }

    @Override
    protected me.piitex.engine.access.AccessibleRole defaultAccessibleRole() {
        return me.piitex.engine.access.AccessibleRole.COMBO_BOX;
    }

    @Override
    public String getAccessibleValue() {
        T chosen = getSelected();
        return chosen == null ? null : String.valueOf(chosen);
    }
}
