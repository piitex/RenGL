package me.piitex.engine.game;

import me.piitex.engine.math.Shape;
import me.piitex.engine.ui.CursorMode;
import me.piitex.engine.utils.flags.GeneratedClass;
import org.lwjgl.glfw.GLFW;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Something in a scene's world that the pointer can hover, press, click and drag: a unit, a building, a node in a
 * graph, a port on that node. Add it to the scene's {@link Scene#getPickLayer() pick layer}, which tests it against
 * the pointer in world coordinates and calls it back. See {@link PickLayer} for the rules.
 * <pre>{@code
 * Pickable pick = Pickable.of(() -> node.bounds())   // asked on every test, so it follows the node
 *         .onClick(e -> select(node))
 *         .onPress(e -> grab = new Vec2(node.x - e.x(), node.y - e.y()))
 *         .onDrag(e -> node.moveTo(e.x() + grab.x(), e.y() + grab.y()))
 *         .setCursor(CursorMode.POINTER);
 * getPickLayer().add(pick);
 * }</pre>
 * Every callback gets the {@link PointerEvent} that caused it, with {@link PointerEvent#x()}/{@link PointerEvent#y()}
 * in world coordinates. Setters return the pickable, so they chain. Render thread only.
 */
@GeneratedClass(prompter = "piitex", model = "Claude Opus 5.5", reviewed = false)
public final class Pickable {

    /**
     * The area a pickable covers, in world coordinates.
     */
    @FunctionalInterface
    public interface Area {
        boolean contains(float x, float y);
    }

    private Area area;
    private int z;
    private boolean enabled = true;
    private CursorMode cursor;
    private int buttons = 1 << GLFW.GLFW_MOUSE_BUTTON_LEFT;
    private Consumer<PointerEvent> onPress, onRelease, onClick, onDragStart, onDrag, onDragEnd, onHoverEnter, onHoverExit;

    PickLayer layer;
    long order; // when it was added, to break ties in z: the later one is on top

    /**
     * A pickable covering {@code area}, tested as it is on every move and press. For an area no {@link Shape} fits,
     * such as a curved wire between two nodes.
     */
    public Pickable(Area area) {
        setArea(area);
    }

    /**
     * A pickable covering {@code shape}, which stays where it is. Use {@link #of(Supplier)} for something that moves,
     * or replace the shape with {@link #setShape}.
     */
    public static Pickable of(Shape shape) {
        if (shape == null) throw new IllegalArgumentException("shape must not be null");
        return new Pickable(shape::contains);
    }

    /**
     * A pickable covering whatever shape {@code shape} returns when it is tested, so it follows a moving object. A null
     * shape covers nothing.
     */
    public static Pickable of(Supplier<? extends Shape> shape) {
        if (shape == null) throw new IllegalArgumentException("shape must not be null");
        return new Pickable((x, y) -> {
            Shape current = shape.get();
            return current != null && current.contains(x, y);
        });
    }

    public Area getArea() {
        return area;
    }

    public Pickable setArea(Area area) {
        if (area == null) throw new IllegalArgumentException("area must not be null");
        this.area = area;
        return this;
    }

    /**
     * Replaces the area with {@code shape}.
     */
    public Pickable setShape(Shape shape) {
        if (shape == null) throw new IllegalArgumentException("shape must not be null");
        return setArea(shape::contains);
    }

    /**
     * Whether the world point is inside the pickable's area.
     */
    public boolean contains(float x, float y) {
        return area.contains(x, y);
    }

    public int getZ() {
        return z;
    }

    /**
     * Which pickable wins where several overlap: the highest z, and among equal ones the one added last. 0 by default.
     * Give a node's ports a higher z than the node, and a press on a port goes to the port.
     */
    public Pickable setZ(int z) {
        if (this.z == z) return this;
        this.z = z;
        if (layer != null) layer.markUnsorted();
        return this;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * A disabled pickable is skipped, as if it weren't there. One disabled while it is pressed still hears the release,
     * but not a click.
     */
    public Pickable setEnabled(boolean enabled) {
        this.enabled = enabled;
        return this;
    }

    public CursorMode getCursor() {
        return cursor;
    }

    /**
     * The cursor shown while the pointer is over this pickable or it is pressed. Null, the default, leaves the
     * scene's {@link Scene#setPointerCursor cursor}.
     */
    public Pickable setCursor(CursorMode cursor) {
        this.cursor = cursor;
        return this;
    }

    /**
     * Which buttons this pickable takes ({@code GLFW_MOUSE_BUTTON_*}): only the left one by default. A press of another
     * button goes past it, to what is below or to the scene.
     */
    public Pickable setButtons(int... buttons) {
        int mask = 0;
        for (int button : buttons) {
            if (button < 0 || button >= 31) throw new IllegalArgumentException("not a mouse button: " + button);
            mask |= 1 << button;
        }
        this.buttons = mask;
        return this;
    }

    /**
     * Whether this pickable takes presses of {@code button}.
     */
    public boolean takesButton(int button) {
        return button >= 0 && button < 31 && (buttons & (1 << button)) != 0;
    }

    /**
     * Called when a button it {@link #setButtons takes} is pressed over it.
     */
    public Pickable onPress(Consumer<PointerEvent> listener) {
        this.onPress = listener;
        return this;
    }

    /**
     * Called when the button that pressed it is released, wherever the pointer is: after a click and after a drag.
     */
    public Pickable onRelease(Consumer<PointerEvent> listener) {
        this.onRelease = listener;
        return this;
    }

    /**
     * Called when it is pressed and released without the pointer moving further than the layer's
     * {@link PickLayer#setDragThreshold drag threshold}, with the pointer still over it.
     */
    public Pickable onClick(Consumer<PointerEvent> listener) {
        this.onClick = listener;
        return this;
    }

    /**
     * Called once, when the pointer has moved past the drag threshold with the button still held. The event is the
     * move that crossed it; {@link PickLayer#getPressX()} has where the press was.
     */
    public Pickable onDragStart(Consumer<PointerEvent> listener) {
        this.onDragStart = listener;
        return this;
    }

    /**
     * Called for every move during a drag, starting with the one that crossed the threshold, right after
     * {@link #onDragStart}. The pointer may be anywhere, even off the pickable or over the interface.
     */
    public Pickable onDrag(Consumer<PointerEvent> listener) {
        this.onDrag = listener;
        return this;
    }

    /**
     * Called when the button is released after a drag, right after {@link #onRelease}. No click follows a drag.
     */
    public Pickable onDragEnd(Consumer<PointerEvent> listener) {
        this.onDragEnd = listener;
        return this;
    }

    /**
     * Called when the pointer comes over it and it is the topmost pickable there.
     */
    public Pickable onHoverEnter(Consumer<PointerEvent> listener) {
        this.onHoverEnter = listener;
        return this;
    }

    /**
     * Called when the pointer leaves it, another pickable comes over it, or the pointer goes over the interface or out
     * of the window. The event is null when there is no pointer position to give, as when the pointer left the scene.
     */
    public Pickable onHoverExit(Consumer<PointerEvent> listener) {
        this.onHoverExit = listener;
        return this;
    }

    /**
     * Whether this is the pickable the pointer is over in its layer.
     */
    public boolean isHovered() {
        return layer != null && layer.getHovered() == this;
    }

    /**
     * Whether a press on this pickable is held.
     */
    public boolean isPressed() {
        return layer != null && layer.getPressed() == this;
    }

    /**
     * Whether this pickable is being dragged.
     */
    public boolean isDragging() {
        return isPressed() && layer.isDragging();
    }

    /**
     * The layer it is in, or null.
     */
    public PickLayer getLayer() {
        return layer;
    }

    /**
     * Whether a press of {@code button} stops at this pickable: it takes the button and listens for something a press
     * leads to. One that only listens for hover lets presses through to what is below it.
     */
    boolean takesPress(int button) {
        return enabled && takesButton(button)
                && (onPress != null || onRelease != null || onClick != null || onDragStart != null || onDrag != null || onDragEnd != null);
    }

    void firePress(PointerEvent e) {
        fire(onPress, e);
    }

    void fireRelease(PointerEvent e) {
        fire(onRelease, e);
    }

    void fireClick(PointerEvent e) {
        fire(onClick, e);
    }

    void fireDragStart(PointerEvent e) {
        fire(onDragStart, e);
    }

    void fireDrag(PointerEvent e) {
        fire(onDrag, e);
    }

    void fireDragEnd(PointerEvent e) {
        fire(onDragEnd, e);
    }

    void fireHoverEnter(PointerEvent e) {
        fire(onHoverEnter, e);
    }

    void fireHoverExit(PointerEvent e) {
        fire(onHoverExit, e);
    }

    private static void fire(Consumer<PointerEvent> listener, PointerEvent e) {
        if (listener != null) listener.accept(e);
    }
}
