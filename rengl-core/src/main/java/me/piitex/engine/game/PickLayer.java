package me.piitex.engine.game;

import me.piitex.engine.ui.CursorMode;
import me.piitex.engine.utils.flags.GeneratedClass;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * The {@link Pickable}s of a scene, tested against the pointer for it. Every scene has one, made on first use by
 * {@link Scene#getPickLayer()}; the engine feeds it the pointer in world coordinates, so the game only adds what can be
 * picked and says what happens.
 * <ul>
 *   <li><b>Topmost wins.</b> Where pickables overlap, the one with the highest {@link Pickable#setZ z} gets the press
 *       and the hover, and among equal ones the one added last. A port above its node gets the press on the port.</li>
 *   <li><b>Presses.</b> A press goes to the topmost pickable under the pointer that {@link Pickable#setButtons takes
 *       the button} and listens for a press, click or drag. One that only listens for hover lets the press through.
 *       If none takes it, the press goes on to the scene's {@link Scene#onPointerPress}.</li>
 *   <li><b>Click or drag.</b> The pickable pressed keeps the pointer until that button is released. If the pointer
 *       moves less than the {@link #setDragThreshold drag threshold} before then, the release is a click; past it, a
 *       drag starts, and no click follows.</li>
 *   <li><b>Hover</b> is the topmost enabled pickable under the pointer. It is updated on every move, during drags too,
 *       and cleared when the pointer goes over the interface or out of the window.</li>
 *   <li><b>The interface comes first.</b> The layer only sees what no element of the interface took: a press on a HUD
 *       button never reaches a pickable below it.</li>
 * </ul>
 * Pickables are tested one by one, topmost first, which is quick for hundreds. Callbacks may add and remove pickables.
 * Render thread only.
 */
@GeneratedClass(prompter = "piitex", model = "Claude Opus 5.5", reviewed = false)
public final class PickLayer {
    private static final Comparator<Pickable> BOTTOM_FIRST = Comparator.<Pickable>comparingInt(Pickable::getZ)
            .thenComparingLong(p -> p.order);

    private final List<Pickable> pickables = new ArrayList<>();
    private boolean sorted = true;
    private long nextOrder;
    private Pickable hovered;
    private Pickable pressed;
    private int pressButton = -1;
    private boolean dragging;
    private float pressX, pressY, pressScreenX, pressScreenY;
    private float dragThreshold = 4f;
    private boolean enabled = true;

    /**
     * Adds {@code pickable} above the others with the same z, and returns it.
     *
     * @throws IllegalArgumentException if it is in another layer
     */
    public Pickable add(Pickable pickable) {
        if (pickable == null) throw new IllegalArgumentException("pickable must not be null");
        if (pickable.layer == this) return pickable;
        if (pickable.layer != null) throw new IllegalArgumentException("pickable is in another layer");
        pickable.layer = this;
        pickable.order = nextOrder++;
        pickables.add(pickable);
        sorted = false;
        return pickable;
    }

    /**
     * Removes {@code pickable}. If it is pressed or hovered it stops being so, and hears nothing more: no release, no
     * hover exit. Returns false if it is not in this layer.
     */
    public boolean remove(Pickable pickable) {
        if (pickable == null || pickable.layer != this) return false;
        pickables.remove(pickable);
        pickable.layer = null;
        if (hovered == pickable) hovered = null;
        if (pressed == pickable) endPress();
        return true;
    }

    /**
     * Removes every pickable, as {@link #remove} does.
     */
    public void clear() {
        for (Pickable pickable : pickables) pickable.layer = null;
        pickables.clear();
        hovered = null;
        endPress();
    }

    /**
     * The pickables, bottom first: in order of z, and of adding among equal z. Read-only.
     */
    public List<Pickable> getPickables() {
        sort();
        return Collections.unmodifiableList(pickables);
    }

    public int size() {
        return pickables.size();
    }

    /**
     * The topmost enabled pickable containing the world point, or null.
     */
    public Pickable pick(float x, float y) {
        return pick(x, y, null);
    }

    /**
     * The topmost enabled pickable containing the world point that {@code filter} accepts, or null. A null filter
     * accepts any. For finding a drop target under a dragged pickable: {@code pick(e.x(), e.y(), p -> p != dragged)}.
     */
    public Pickable pick(float x, float y, Predicate<? super Pickable> filter) {
        sort();
        for (int i = pickables.size() - 1; i >= 0; i--) {
            Pickable pickable = pickables.get(i);
            if (pickable.isEnabled() && (filter == null || filter.test(pickable)) && pickable.contains(x, y)) return pickable;
        }
        return null;
    }

    /**
     * Every enabled pickable containing the world point, topmost first.
     */
    public List<Pickable> pickAll(float x, float y) {
        sort();
        List<Pickable> found = new ArrayList<>();
        for (int i = pickables.size() - 1; i >= 0; i--) {
            Pickable pickable = pickables.get(i);
            if (pickable.isEnabled() && pickable.contains(x, y)) found.add(pickable);
        }
        return found;
    }

    /**
     * The pickable the pointer is over, or null.
     */
    public Pickable getHovered() {
        return hovered;
    }

    /**
     * The pickable whose press is held, or null.
     */
    public Pickable getPressed() {
        return pressed;
    }

    /**
     * Whether the {@link #getPressed() pressed} pickable is being dragged.
     */
    public boolean isDragging() {
        return dragging;
    }

    /**
     * The world point where the held press was, for working out how far a drag has come.
     */
    public float getPressX() {
        return pressX;
    }

    public float getPressY() {
        return pressY;
    }

    public float getDragThreshold() {
        return dragThreshold;
    }

    /**
     * How far, in window points, the pointer has to move with the button held before a press becomes a drag: 4 by
     * default, the same as the interface's. 0 starts a drag on the first move.
     */
    public void setDragThreshold(float points) {
        if (!(points >= 0f)) throw new IllegalArgumentException("threshold must not be negative: " + points);
        this.dragThreshold = points;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * A disabled layer picks nothing: presses go straight to the scene's hooks and nothing is hovered. Disabling it
     * clears the hover, and a held press still ends.
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) clearHover(null);
    }

    /**
     * The cursor the pressed pickable asks for, or else the hovered one; null if neither asks for one.
     */
    public CursorMode getCursor() {
        if (pressed != null && pressed.getCursor() != null) return pressed.getCursor();
        return hovered == null ? null : hovered.getCursor();
    }

    void markUnsorted() {
        sorted = false;
    }

    private void sort() {
        if (sorted) return;
        pickables.sort(BOTTOM_FIRST);
        sorted = true;
    }

    /**
     * A press over the scene. Returns whether a pickable took it.
     */
    boolean press(PointerEvent e) {
        if (!enabled || pressed != null) return false;
        sort();
        Pickable target = null;
        for (int i = pickables.size() - 1; i >= 0; i--) {
            Pickable pickable = pickables.get(i);
            if (pickable.takesPress(e.button()) && pickable.contains(e.x(), e.y())) {
                target = pickable;
                break;
            }
        }
        if (target == null) return false;
        pressed = target;
        pressButton = e.button();
        dragging = false;
        pressX = e.x();
        pressY = e.y();
        pressScreenX = e.screenX();
        pressScreenY = e.screenY();
        target.firePress(e);
        return true;
    }

    /**
     * A move over the scene: the hover, then the held press, if any. Returns whether the pointer is over a pickable.
     */
    boolean move(PointerEvent e) {
        updateHover(e);
        Pickable held = pressed;
        if (held != null) {
            if (!dragging && Math.hypot(e.screenX() - pressScreenX, e.screenY() - pressScreenY) >= dragThreshold) {
                dragging = true;
                held.fireDragStart(e);
            }
            if (dragging && pressed == held) held.fireDrag(e);
        }
        return hovered != null;
    }

    /**
     * A release. Ends the held press if it is that press's button.
     */
    void release(PointerEvent e) {
        Pickable held = pressed;
        if (held == null || e.button() != pressButton) return;
        boolean dragged = dragging;
        endPress();
        held.fireRelease(e);
        if (dragged) {
            held.fireDragEnd(e);
        } else if (held.isEnabled() && held.layer == this && held.contains(e.x(), e.y())) {
            held.fireClick(e);
        }
    }

    boolean holdsPress() {
        return pressed != null;
    }

    /**
     * The pointer left the scene: over the interface, out of the window, or away to another scene.
     */
    void clearHover(PointerEvent e) {
        Pickable old = hovered;
        if (old == null) return;
        hovered = null;
        old.fireHoverExit(e);
    }

    /**
     * Forgets the press and the hover without calling anyone, as when the scene leaves the stack.
     */
    void reset() {
        hovered = null;
        endPress();
    }

    private void endPress() {
        pressed = null;
        pressButton = -1;
        dragging = false;
    }

    private void updateHover(PointerEvent e) {
        Pickable now = enabled ? pick(e.x(), e.y()) : null;
        Pickable old = hovered;
        if (now == old) return;
        hovered = now;
        if (old != null) old.fireHoverExit(e);
        if (now != null && hovered == now) now.fireHoverEnter(e);
    }
}
