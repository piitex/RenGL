package me.piitex.engine.game;

import me.piitex.engine.Window;
import me.piitex.engine.WindowOptions;
import me.piitex.engine.graphics.Camera;
import me.piitex.engine.input.InputProcessor;
import me.piitex.engine.math.Rect;
import me.piitex.engine.math.Vec2;
import me.piitex.engine.ui.CursorMode;
import me.piitex.engine.ui.overlays.ButtonOverlay;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The pointer over a scene's world: the camera, the hooks, capture, the interface coming first, and the pick layer. */
class ScenePointerTest {
    private static final int LEFT = GLFW.GLFW_MOUSE_BUTTON_LEFT, RIGHT = GLFW.GLFW_MOUSE_BUTTON_RIGHT;

    private Window window;
    private SceneManager scenes;
    private final InputProcessor processor = new InputProcessor();
    private final List<String> heard = new ArrayList<>();

    /** Records every hook; takes presses when {@link #takes} is set. */
    private class World extends Scene {
        final String name;
        boolean takes;
        boolean over;

        World(String name) {
            this.name = name;
        }

        @Override
        protected boolean onPointerPress(PointerEvent e) {
            heard.add(name + " press " + e.button() + " " + (int) e.x() + "," + (int) e.y());
            return takes;
        }

        @Override
        protected void onPointerDrag(PointerEvent e) {
            heard.add(name + " drag " + (int) e.x() + "," + (int) e.y() + " d" + (int) e.deltaX() + "," + (int) e.deltaY());
        }

        @Override
        protected void onPointerRelease(PointerEvent e) {
            heard.add(name + " release " + e.button());
        }

        @Override
        protected boolean onPointerMove(PointerEvent e) {
            heard.add(name + " move " + (int) e.x() + "," + (int) e.y());
            return over;
        }

        @Override
        protected void onPointerExit() {
            heard.add(name + " exit");
        }

        @Override
        protected boolean onPointerScroll(PointerEvent e) {
            heard.add(name + " scroll " + (int) e.scrollY());
            return takes;
        }
    }

    @BeforeEach
    void setUp() {
        GameTime.reset();
        window = new Window(new WindowOptions("test").setDimensions(400, 300));
        scenes = window.getSceneManager();
    }

    private void send(Runnable... steps) {
        for (Runnable step : steps) step.run();
        processor.processEvents(window);
    }

    private Runnable move(double x, double y) {
        return () -> window.getInputManager().onCursorPos(0, x, y);
    }

    private Runnable press(int button) {
        return () -> window.getInputManager().onMouseButton(0, button, GLFW.GLFW_PRESS, 0);
    }

    private Runnable release(int button) {
        return () -> window.getInputManager().onMouseButton(0, button, GLFW.GLFW_RELEASE, 0);
    }

    private Runnable scroll(double dy) {
        return () -> window.getInputManager().onScroll(0, 0.0, dy);
    }

    private ButtonOverlay button(Scene scene, int x, int y) {
        ButtonOverlay button = new ButtonOverlay("Go", 80, 30);
        button.setPosition(x, y);
        button.onMouseClick(_ -> heard.add("button"));
        scene.getContainer().addElement(button);
        return button;
    }

    @Test
    void theCameraViewportCoversTheWindowFromBeforeOnEnter() {
        Camera camera = new Camera();
        float[] seen = new float[2];
        Scene scene = new Scene() {
            @Override
            protected void onEnter() {
                seen[0] = getCamera().getViewportWidth();
                seen[1] = getCamera().getViewportHeight();
            }
        };
        scene.setCamera(camera);
        assertEquals(0f, camera.getViewportWidth(), "not on a stack yet, so left alone");
        scenes.push(scene);
        assertArrayEquals(new float[]{400f, 300f}, seen);
    }

    @Test
    void aCameraThatDoesNotFollowTheWindowKeepsItsViewport() {
        Camera camera = new Camera();
        camera.setViewport(10, 10, 50, 50);
        Scene scene = new World("w");
        scene.setCameraFollowsWindow(false);
        scene.setCamera(camera);
        scenes.push(scene);
        assertEquals(50f, camera.getViewportWidth());
    }

    @Test
    void hooksGetWorldCoordinatesThroughTheCamera() {
        World world = new World("w");
        Camera camera = new Camera();
        camera.setZoom(2f);
        camera.setPosition(100f, 0f);
        world.setCamera(camera);
        scenes.push(world);
        send(move(210, 160), press(LEFT));
        // The window's middle (200, 150) shows (100, 0); 10 points right and down is 5 world units at a zoom of 2.
        assertEquals(List.of("w move 105,5", "w press 0 105,5"), heard);
        Vec2 back = world.toScreen(105f, 5f);
        assertEquals(210f, back.x(), 1e-3f);
        assertEquals(160f, back.y(), 1e-3f);
    }

    @Test
    void withoutACameraWorldCoordinatesAreWindowCoordinates() {
        World world = new World("w");
        scenes.push(world);
        send(move(30, 40), press(LEFT));
        assertEquals(List.of("w move 30,40", "w press 0 30,40"), heard);
    }

    @Test
    void aTakenPressHoldsThePointerUntilEveryButtonIsUpAndHidesItFromPolledInput() {
        World world = new World("w");
        world.takes = true;
        scenes.push(world);
        button(world, 300, 200); // the drag passes over it
        send(move(50, 50), press(LEFT));
        assertFalse(window.getInput().isMouseDown(LEFT), "the scene took it, so the game's polling doesn't see it");
        heard.clear();
        send(move(320, 210), press(RIGHT), release(LEFT), move(330, 210), release(RIGHT), move(340, 210));
        assertEquals(List.of("w drag 320,210 d270,160", "w press 1 320,210", "w release 0", "w drag 330,210 d10,0",
                "w release 1", "w exit"), heard, "the drag carries on over the button, and once free the pointer is over the interface");
    }

    @Test
    void aPressNoSceneTakesReachesPolledInput() {
        World world = new World("w");
        scenes.push(world);
        send(move(50, 50), press(LEFT));
        assertTrue(window.getInput().isMouseDown(LEFT));
        heard.clear();
        send(move(60, 50));
        assertEquals(List.of("w move 60,50"), heard, "no capture: an ordinary move with a button held");
    }

    @Test
    void theInterfaceComesFirst() {
        World world = new World("w");
        world.takes = true;
        scenes.push(world);
        button(world, 100, 100);
        send(move(50, 50));
        heard.clear();
        send(move(120, 110), press(LEFT), release(LEFT));
        assertEquals(List.of("w exit", "button"), heard, "the pointer over the button is not over the world");
    }

    @Test
    void theEmptyPartOfAContainerIsStillTheWorld() {
        World world = new World("w");
        world.takes = true;
        scenes.push(world);
        me.piitex.engine.ui.containers.Container panel = new me.piitex.engine.ui.containers.Container(100, 100, 100, 100);
        world.getContainer().addElement(panel);
        send(move(150, 150), press(LEFT));
        assertEquals(List.of("w move 150,150", "w press 0 150,150"), heard);
    }

    @Test
    void scenesAreOfferedTheirPressTopFirst() {
        World game = new World("game");
        World hud = new World("hud");
        hud.setOverlay(true);
        hud.setPausesBelow(false);
        scenes.push(game);
        scenes.push(hud);
        game.takes = true;
        send(move(50, 50));
        heard.clear();
        send(press(LEFT), move(60, 50));
        assertEquals(List.of("hud press 0 50,50", "game press 0 50,50", "hud exit", "game drag 60,50 d10,0"), heard,
                "while the game holds the pointer, the hud is not under it");
    }

    @Test
    void aSceneOverSomethingOfItsOwnHidesTheHoverFromTheOnesBelow() {
        World game = new World("game");
        World hud = new World("hud");
        hud.setOverlay(true);
        hud.setPausesBelow(false);
        scenes.push(game);
        scenes.push(hud);
        send(move(50, 50));
        assertEquals(List.of("hud move 50,50", "game move 50,50"), heard);
        heard.clear();
        hud.over = true;
        send(move(60, 50));
        assertEquals(List.of("hud move 60,50", "game exit"), heard);
    }

    @Test
    void aPausedSceneBelowAPopupGetsNothing() {
        World game = new World("game");
        World popup = new World("popup");
        popup.setOverlay(true);
        scenes.push(game);
        scenes.push(popup);
        send(move(50, 50), press(LEFT));
        assertEquals(List.of("popup move 50,50", "popup press 0 50,50"), heard);
    }

    @Test
    void theInputDelayKeepsTheSceneOutUntilItIsOver() {
        World world = new World("w");
        world.setInputDelay(0.5f);
        scenes.push(world);
        send(move(50, 50), press(LEFT), release(LEFT));
        assertEquals(List.of(), heard);
        GameTime.advance(0.6f, scenes::fixedUpdate);
        scenes.update(GameTime.getDelta());
        send(move(51, 50), press(LEFT));
        assertEquals(List.of("w move 51,50", "w press 0 51,50"), heard);
    }

    @Test
    void aSceneRemovedMidDragLetsGoOfThePointer() {
        World world = new World("w");
        world.takes = true;
        scenes.push(world);
        send(move(50, 50), press(LEFT));
        scenes.pop();
        World next = new World("next");
        scenes.push(next);
        heard.clear();
        send(move(60, 50), release(LEFT), press(LEFT));
        assertEquals(List.of("next move 60,50", "next press 0 60,50"), heard);
    }

    @Test
    void theWheelGoesToTheWorldBeforePolledInput() {
        World world = new World("w");
        world.takes = true;
        scenes.push(world);
        send(move(50, 50));
        heard.clear();
        send(scroll(2));
        assertEquals(List.of("w scroll 2"), heard);
        assertEquals(0f, window.getInput().getScrollY());
        world.takes = false;
        send(scroll(1));
        assertEquals(1f, window.getInput().getScrollY());
    }

    @Test
    void thePickLayerHitTestsTopmostFirstAndTellsClickFromDrag() {
        World world = new World("w");
        scenes.push(world);
        PickLayer layer = world.getPickLayer();
        Pickable node = layer.add(Pickable.of(new Rect(0, 0, 100, 100))
                .onClick(_ -> heard.add("node click"))
                .onDragStart(_ -> heard.add("node drag start"))
                .onDrag(e -> heard.add("node drag " + (int) e.x()))
                .onDragEnd(_ -> heard.add("node drag end")));
        Pickable port = layer.add(Pickable.of(new Rect(40, 40, 20, 20)).setZ(1).onClick(_ -> heard.add("port click")));
        layer.add(Pickable.of(new Rect(0, 0, 100, 100)).setZ(-1).onClick(_ -> heard.add("below")));

        send(move(50, 50), press(LEFT), release(LEFT));
        assertEquals(List.of("w move 50,50", "port click"), heard, "the port sits above its node, and a hovered pickable doesn't stop onPointerMove");
        heard.clear();

        send(move(10, 10), press(LEFT), move(12, 10), release(LEFT));
        assertEquals(List.of("w move 10,10", "node click"), heard, "2 points is under the drag threshold");
        heard.clear();

        send(press(LEFT), move(30, 10), move(35, 10), release(LEFT));
        assertEquals(List.of("node drag start", "node drag 30", "node drag 35", "node drag end"), heard);
        assertFalse(node.isPressed());
        assertNotNull(port);
    }

    @Test
    void aPickablePressStopsBeforeOnPointerPressAndOthersFallThrough() {
        World world = new World("w");
        world.takes = true;
        scenes.push(world);
        world.getPickLayer().add(Pickable.of(new Rect(0, 0, 100, 100)).onPress(e -> heard.add("pick press " + e.button())));
        // Hover only: presses go through it.
        world.getPickLayer().add(Pickable.of(new Rect(0, 0, 100, 100)).setZ(5).onHoverEnter(_ -> heard.add("tip")));
        send(move(50, 50));
        heard.clear();
        send(press(LEFT), release(LEFT), press(RIGHT), release(RIGHT));
        assertEquals(List.of("pick press 0", "w press 1 50,50", "w release 1"), heard,
                "the right button isn't the pickable's, so it reaches the scene");
    }

    @Test
    void hoverFollowsTheTopmostPickableAndLeavesWithThePointer() {
        World world = new World("w");
        scenes.push(world);
        button(world, 300, 200);
        Pickable a = world.getPickLayer().add(Pickable.of(new Rect(0, 0, 100, 100))
                .onHoverEnter(_ -> heard.add("a in")).onHoverExit(_ -> heard.add("a out")).setCursor(CursorMode.POINTER));
        send(move(50, 50));
        assertTrue(a.isHovered());
        assertEquals(CursorMode.POINTER, world.currentPointerCursor());
        send(move(150, 50), move(50, 50), move(320, 210));
        assertEquals(List.of("a in", "w move 50,50", "a out", "w move 150,50", "a in", "w move 50,50", "a out", "w exit"), heard);
        assertNull(world.getPickLayer().getHovered());
    }

    @Test
    void aPickableFollowsAMovingShape() {
        World world = new World("w");
        scenes.push(world);
        float[] x = {0f};
        world.getPickLayer().add(Pickable.of(() -> new Rect(x[0], 0, 10, 10)).onClick(_ -> heard.add("hit")));
        x[0] = 100f;
        send(move(5, 5), press(LEFT), release(LEFT), move(105, 5), press(LEFT), release(LEFT));
        assertEquals(List.of("w move 5,5", "w press 0 5,5", "w move 105,5", "hit"), heard);
    }

    @Test
    void zoomAtKeepsThePointUnderThePointer() {
        Camera camera = new Camera(400, 300);
        camera.setPosition(30f, -20f);
        Vec2 before = camera.screenToWorld(100f, 80f);
        camera.zoomAt(100f, 80f, 2.5f);
        Vec2 after = camera.screenToWorld(100f, 80f);
        assertEquals(2.5f, camera.getZoom(), 1e-6f);
        assertEquals(before.x(), after.x(), 1e-3f);
        assertEquals(before.y(), after.y(), 1e-3f);
        camera.zoomAt(100f, 80f, 10f, 0.5f, 4f);
        assertEquals(4f, camera.getZoom(), 1e-6f);
    }

    @Test
    void panMovesTheWorldWithThePointer() {
        Camera camera = new Camera(400, 300);
        camera.setZoom(2f);
        camera.setRotation(90f);
        Vec2 grabbed = camera.screenToWorld(100f, 100f);
        camera.pan(30f, -10f);
        Vec2 now = camera.screenToWorld(130f, 90f);
        assertEquals(grabbed.x(), now.x(), 1e-3f);
        assertEquals(grabbed.y(), now.y(), 1e-3f);
    }
}
