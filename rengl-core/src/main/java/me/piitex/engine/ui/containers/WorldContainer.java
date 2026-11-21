package me.piitex.engine.ui.containers;

import me.piitex.engine.gl.renderer.Renderer;
import me.piitex.engine.graphics.Camera;
import me.piitex.engine.math.Rect;
import me.piitex.engine.math.Vec2;
import me.piitex.engine.ui.Element;
import me.piitex.engine.ui.PopupHost;
import me.piitex.engine.utils.flags.GeneratedClass;

/**
 * A container whose children are in a {@link Camera}'s world: placed in world units, drawn through the camera, and
 * pointed at through it, so a panel, a button or a slider in it pans and zooms with the world and still works under the
 * mouse at any zoom. A {@link me.piitex.engine.game.Scene} has one in {@link me.piitex.engine.game.Scene#getWorldContainer()},
 * which is the way to get one.
 * <p>
 * Its children's {@link Element#getAbsoluteX()} and {@link Element#getAbsoluteY()} are world points, and so is every
 * position the input gives them (a drag's, a click's, {@link Element#getPointerX()}). Its own position and size mean
 * nothing: it has no box of its own, draws no background, and is never under the pointer itself, only its children are.
 * <p>
 * The popups of its elements (a dropdown's list, a context menu, a color picker) open in the world too, above
 * everything else in the window, at the world's zoom, and are kept inside the part of the world in view.
 * <p>
 * Without a camera it is the window itself: world points are window points.
 */
@GeneratedClass(prompter = "piitex", model = "Claude Opus 5.5", reviewed = false)
public class WorldContainer extends Container {
    private Camera camera;
    private PopupHost popupHost;
    private PopupHost popupHostOf;

    public WorldContainer(Camera camera) {
        super(0, 0);
        this.camera = camera;
        setClipping(false);
    }

    /**
     * The camera the children are seen through, or null for none.
     */
    public Camera getCamera() {
        return camera;
    }

    public void setCamera(Camera camera) {
        this.camera = camera;
    }

    /**
     * The nearest world container {@code element} is in, not counting itself, or null if it is in none. Its
     * {@link Element#getAbsoluteX()} is in that container's world.
     */
    public static WorldContainer of(Element element) {
        for (Container c = element.owner; c != null; c = c.owner) {
            if (c instanceof WorldContainer world) return world;
        }
        return null;
    }

    /**
     * The world point under a window point.
     */
    public Vec2 windowToWorld(double x, double y) {
        Camera c = getCamera();
        return c == null ? new Vec2((float) x, (float) y) : c.screenToWorld((float) x, (float) y);
    }

    /**
     * The window point a world point is drawn at.
     */
    public Vec2 worldToWindow(double x, double y) {
        Camera c = getCamera();
        return c == null ? new Vec2((float) x, (float) y) : c.worldToScreen((float) x, (float) y);
    }

    /**
     * How many window points one world unit is drawn as.
     */
    public float getZoom() {
        Camera c = getCamera();
        return c == null ? 1f : c.getZoom();
    }

    /**
     * The part of the world in view, as {x, y, width, height}: the whole window seen through the camera.
     */
    public double[] getVisibleArea() {
        Camera c = getCamera();
        if (c == null) {
            PopupHost host = super.resolvePopupHost();
            return host == null ? new double[]{0, 0, 0, 0} : host.getPopupArea();
        }
        Rect view = c.getVisibleBounds();
        return new double[]{view.x(), view.y(), view.width(), view.height()};
    }

    /**
     * {x, y, width, height} in the world turned into the window: the upright box around where it is drawn.
     */
    public double[] worldToWindow(double x, double y, double width, double height) {
        Vec2 a = worldToWindow(x, y), b = worldToWindow(x + width, y), c = worldToWindow(x, y + height),
                d = worldToWindow(x + width, y + height);
        double left = Math.min(Math.min(a.x(), b.x()), Math.min(c.x(), d.x()));
        double top = Math.min(Math.min(a.y(), b.y()), Math.min(c.y(), d.y()));
        double right = Math.max(Math.max(a.x(), b.x()), Math.max(c.x(), d.x()));
        double bottom = Math.max(Math.max(a.y(), b.y()), Math.max(c.y(), d.y()));
        return new double[]{left, top, right - left, bottom - top};
    }

    /**
     * Children are placed in the world, wherever this container is.
     */
    @Override
    public double getContentOriginX() {
        return 0;
    }

    @Override
    public double getContentOriginY() {
        return 0;
    }

    /**
     * Never: only its children are under the pointer.
     */
    @Override
    public boolean contains(double px, double py) {
        return false;
    }

    @Override
    public boolean isPointerPassthrough(double px, double py) {
        return true;
    }

    @Override
    public boolean canDrag(double x, double y) {
        return false;
    }

    @Override
    protected void renderBackground(Renderer renderer) {
        // No box, so no background or border.
    }

    @Override
    protected void renderChildren(Renderer renderer) {
        // The canvas is in the space of the container this one is in; the camera works from the window.
        float backX = owner == null ? 0f : (float) -owner.getContentOriginX();
        float backY = owner == null ? 0f : (float) -owner.getContentOriginY();
        renderer.pushTranslate(backX, backY);
        Camera c = getCamera();
        if (c != null) c.begin(renderer);
        for (Element child : getElements().values()) {
            if (child.isEnabled()) child.renderWithTransitions(renderer);
        }
        if (c != null) c.end(renderer);
        renderer.popTranslate();
    }

    /**
     * The window's popups, kept inside the part of the world in view rather than the window.
     */
    @Override
    public PopupHost resolvePopupHost() {
        PopupHost host = super.resolvePopupHost();
        if (host == null) return null;
        if (host != popupHostOf) {
            popupHostOf = host;
            popupHost = new WorldPopupHost(host);
        }
        return popupHost;
    }

    private final class WorldPopupHost implements PopupHost {
        private final PopupHost window;

        WorldPopupHost(PopupHost window) {
            this.window = window;
        }

        @Override
        public void showPopup(Container popup, Element anchor, Runnable onDismiss) {
            window.showPopup(popup, anchor == null ? WorldContainer.this : anchor, onDismiss);
        }

        @Override
        public void closePopup() {
            window.closePopup();
        }

        @Override
        public Container getPopup() {
            return window.getPopup();
        }

        @Override
        public double[] getPopupArea() {
            return getVisibleArea();
        }

        @Override
        public Element getFocusedElement() {
            return window.getFocusedElement();
        }

        @Override
        public void requestFocus(Element element) {
            window.requestFocus(element);
        }
    }
}
