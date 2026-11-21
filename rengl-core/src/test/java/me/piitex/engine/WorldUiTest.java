package me.piitex.engine;

import me.piitex.engine.access.AccessibilityTree;
import me.piitex.engine.access.AccessibleNode;
import me.piitex.engine.game.GameTime;
import me.piitex.engine.game.PointerEvent;
import me.piitex.engine.game.Scene;
import me.piitex.engine.gl.renderer.Snapshot;
import me.piitex.engine.graphics.Camera;
import me.piitex.engine.input.InputProcessor;
import me.piitex.engine.ui.color.Color;
import me.piitex.engine.ui.containers.Container;
import me.piitex.engine.ui.containers.WorldContainer;
import me.piitex.engine.ui.menu.PopupMenu;
import me.piitex.engine.ui.overlays.ButtonOverlay;
import me.piitex.engine.ui.overlays.DropdownOverlay;
import me.piitex.engine.ui.overlays.SliderOverlay;
import me.piitex.engine.ui.overlays.TextFieldOverlay;
import me.piitex.engine.ui.scroll.ScrollContainer;
import org.jetbrains.skia.Bitmap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The interface in a scene's world: drawn and pointed at through the camera. The camera looks at (200, 150) at zoom 2 in a
 * 400 x 300 window, so a world point (x, y) is drawn at (2x - 200, 2y - 150) and a window point (x, y) is over the world
 * point (x / 2 + 100, y / 2 + 75). The part of the world in view is (100, 75) to (300, 225).
 */
class WorldUiTest {
    private static final int LEFT = GLFW.GLFW_MOUSE_BUTTON_LEFT, RIGHT = GLFW.GLFW_MOUSE_BUTTON_RIGHT;

    private Window window;
    private final InputProcessor processor = new InputProcessor();
    private final List<String> heard = new ArrayList<>();
    private Camera camera;
    private Board board;

    /** Records the world's own pointer hooks. */
    private class Board extends Scene {
        @Override
        protected boolean onPointerPress(PointerEvent e) {
            heard.add("world press " + (int) e.x() + "," + (int) e.y());
            return true;
        }

        @Override
        protected boolean onPointerMove(PointerEvent e) {
            heard.add("world move");
            return false;
        }

        @Override
        protected void onPointerExit() {
            heard.add("world exit");
        }

        @Override
        protected boolean onPointerScroll(PointerEvent e) {
            heard.add("world scroll");
            return true;
        }
    }

    @BeforeEach
    void setUp() {
        GameTime.reset();
        window = new Window(new WindowOptions("test").setDimensions(400, 300));
        camera = new Camera();
        camera.setPosition(200, 150);
        camera.setZoom(2f);
        board = new Board();
        board.setCamera(camera);
        window.getSceneManager().push(board);
    }

    private WorldContainer world() {
        return board.getWorldContainer();
    }

    /** Moves to the window point over the world point (wx, wy). */
    private void moveToWorld(double wx, double wy) {
        moveTo(2 * wx - 200, 2 * wy - 150);
    }

    private void moveTo(double x, double y) {
        window.getInputManager().onCursorPos(0, x, y);
        processor.processEvents(window);
    }

    private void press(int button) {
        window.getInputManager().onMouseButton(0, button, GLFW.GLFW_PRESS, 0);
        processor.processEvents(window);
    }

    private void release(int button) {
        window.getInputManager().onMouseButton(0, button, GLFW.GLFW_RELEASE, 0);
        processor.processEvents(window);
    }

    private void clickWorld(double wx, double wy, int button) {
        moveToWorld(wx, wy);
        press(button);
        release(button);
    }

    private void scroll(double dy) {
        window.getInputManager().onScroll(0, 0.0, dy);
        processor.processEvents(window);
    }

    private ButtonOverlay button() {
        ButtonOverlay button = new ButtonOverlay("Go", 80, 30);
        button.setPosition(210, 160);
        button.onMouseClick(_ -> heard.add("button"));
        world().addElement(button);
        return button;
    }

    private Container panel(double x, double y, double w, double h) {
        Container panel = new Container(x, y, w, h);
        panel.getStyling().setBackgroundColor(Color.RED);
        world().addElement(panel);
        return panel;
    }

    @Test
    void aButtonIsClickedWhereTheCameraDrawsIt() {
        button();
        moveTo(215, 165); // the button's place in window points, but over the world point (207, 157), beside it
        press(LEFT);
        release(LEFT);
        assertFalse(heard.contains("button"));
        assertTrue(heard.contains("world press 207,157"), heard.toString());

        heard.clear();
        clickWorld(250, 175, LEFT);
        assertEquals(List.of("world exit", "button"), heard.stream().filter(s -> !s.equals("world move")).toList());
    }

    @Test
    void hoverAndThePointerAreInWorldPoints() {
        ButtonOverlay button = button();
        moveToWorld(150, 100);
        assertFalse(button.isHovered());
        moveToWorld(250, 175);
        assertTrue(button.isHovered());
        assertEquals(250, button.getPointerX(), 1e-3);
        assertEquals(175, button.getPointerY(), 1e-3);
        assertEquals("world exit", heard.getLast(), "over the button, the pointer is not over the world");
    }

    @Test
    void aSliderFollowsThePointerAtAnyZoom() {
        SliderOverlay slider = new SliderOverlay(120, 20, 0, 100, 0);
        slider.setPosition(110, 100); // the track runs from 118 to 222
        world().addElement(slider);
        moveToWorld(144, 110);
        press(LEFT);
        assertEquals(25, slider.getValue(), 0.5);
        moveToWorld(196, 110);
        assertEquals(75, slider.getValue(), 0.5);
        release(LEFT);
        assertFalse(heard.stream().anyMatch(s -> s.startsWith("world press")));
    }

    @Test
    void aDraggableContainerMovesByTheWorldDistanceAndIsNotKeptInTheWindow() {
        Container panel = panel(110, 80, 60, 40);
        panel.setDraggable(true);
        moveToWorld(130, 100);
        press(LEFT);
        moveTo(100, 70); // 40, 20 window points: 20, 10 in the world
        assertEquals(130, panel.getX(), 1e-3);
        assertEquals(90, panel.getY(), 1e-3);
        moveTo(399, 299);
        release(LEFT);
        assertEquals(279.5, panel.getX(), 1e-3, "past the edge of the view: the world has no edges");
        assertEquals(204.5, panel.getY(), 1e-3);
    }

    @Test
    void thePlainPartOfAPanelLetsThePressThroughToTheWorld() {
        panel(110, 80, 60, 40);
        clickWorld(130, 100, LEFT);
        assertTrue(heard.contains("world press 130,100"), heard.toString());
    }

    @Test
    void aDropdownOpensInTheWorldAndItsRowsArePicked() {
        DropdownOverlay<String> dropdown = new DropdownOverlay<>(100, 20);
        dropdown.setItems(List.of("a", "b", "c"));
        dropdown.setPosition(120, 180);
        world().addElement(dropdown);

        clickWorld(170, 190, LEFT);
        Container popup = window.getPopup();
        assertNotNull(popup);
        assertInstanceOf(WorldContainer.class, popup.getParent(), "drawn and pointed at through the camera");
        assertEquals(120, popup.getY(), 1e-3, "no room below in the part of the world in view, so it opens above");

        clickWorld(170, 150, LEFT); // the second row
        assertEquals(1, dropdown.getSelectedIndex());
        assertNull(window.getPopup());
    }

    @Test
    void aPopupInTheWorldStaysWithItsAnchorAndClosesWhenItLeavesTheView() {
        DropdownOverlay<String> dropdown = new DropdownOverlay<>(100, 20);
        dropdown.setItems(List.of("a", "b", "c"));
        dropdown.setPosition(120, 180);
        world().addElement(dropdown);
        clickWorld(170, 190, LEFT);
        Container popup = window.getPopup();

        camera.setPosition(200, 140); // pan a little: the popup is still in view, at its place in the world
        window.followPopupAnchor();
        assertSame(popup, window.getPopup());
        assertEquals(120, popup.getY(), 1e-3);

        camera.setPosition(5000, 5000);
        window.followPopupAnchor();
        assertNull(window.getPopup(), "the dropdown is out of view");
        assertTrue(window.getContainers().values().stream().noneMatch(c -> c instanceof WorldContainer),
                "the popup's layer went with it");
    }

    @Test
    void aContextMenuOpensWhereThePressWasInTheWorld() {
        Container panel = panel(120, 90, 120, 80);
        panel.setContextMenu(new PopupMenu().add("Delete", () -> heard.add("delete")));
        clickWorld(130, 100, RIGHT);
        Container menu = window.getPopup();
        assertNotNull(menu);
        assertInstanceOf(WorldContainer.class, menu.getParent());
        assertEquals(130, menu.getX(), 6);
        assertEquals(100, menu.getY(), 6);

        clickWorld(menu.getX() + menu.getWidth() / 2, menu.getY() + menu.getHeight() / 2, LEFT);
        assertTrue(heard.contains("delete"), heard.toString());
    }

    @Test
    void aTextFieldTakesTheKeyboard() {
        TextFieldOverlay field = new TextFieldOverlay(120, 100, 100, 24);
        world().addElement(field);
        clickWorld(170, 112, LEFT);
        assertSame(field, window.getFocusedElement());
    }

    @Test
    void theWheelScrollsAScrollContainerInTheWorld() {
        ScrollContainer box = new ScrollContainer(120, 90, 100, 80);
        box.addElement(new Container(0, 0, 100, 300));
        world().addElement(box);
        moveToWorld(170, 130);
        scroll(-1);
        assertTrue(box.getScrollOffsetY() > 0);
        assertFalse(heard.contains("world scroll"));
    }

    @Test
    void theWorldContainerUsesTheScenesCameraNow() {
        Camera other = new Camera();
        board.setCamera(other);
        assertSame(other, world().getCamera());
    }

    @Test
    void accessibilityBoundsAreWhereTheElementIsDrawn() {
        ButtonOverlay button = button();
        AccessibleNode node = find(AccessibilityTree.snapshot(window), button);
        assertNotNull(node);
        assertArrayEquals(new double[]{220, 170, 160, 60}, new double[]{node.x(), node.y(), node.width(), node.height()}, 1e-3);
    }

    private static AccessibleNode find(List<AccessibleNode> nodes, Object element) {
        for (AccessibleNode node : nodes) {
            if (node.element() == element) return node;
            AccessibleNode inner = find(node.children(), element);
            if (inner != null) return inner;
        }
        return null;
    }

    @Test
    void theWorldIsDrawnThroughTheCamera() {
        panel(110, 80, 60, 40); // drawn from (20, 10) to (140, 90)
        try (Snapshot shot = Snapshot.of(board.getContainer(), 1f)) {
            Bitmap bitmap = Bitmap.Companion.makeFromImage(shot.getImage());
            int red = 0xFFFF0000;
            assertEquals(red, bitmap.getColor(80, 50));
            assertNotEquals(red, bitmap.getColor(150, 50));
            assertNotEquals(red, bitmap.getColor(160, 100), "where it would be without the camera");
        }
    }
}
