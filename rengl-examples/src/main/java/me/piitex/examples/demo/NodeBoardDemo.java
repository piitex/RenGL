package me.piitex.examples.demo;

import me.piitex.engine.Engine;
import me.piitex.engine.Window;
import me.piitex.engine.WindowOptions;
import me.piitex.engine.game.Pickable;
import me.piitex.engine.game.PointerEvent;
import me.piitex.engine.game.Scene;
import me.piitex.engine.gl.renderer.Renderer;
import me.piitex.engine.graphics.Camera;
import me.piitex.engine.math.Circle;
import me.piitex.engine.math.Rect;
import me.piitex.engine.ui.CursorMode;
import me.piitex.engine.ui.color.Color;
import me.piitex.engine.ui.containers.Container;
import me.piitex.engine.ui.overlays.DropdownOverlay;
import me.piitex.engine.ui.overlays.SliderOverlay;
import me.piitex.engine.ui.overlays.TextFieldOverlay;
import me.piitex.engine.ui.overlays.ButtonOverlay;
import me.piitex.engine.ui.overlays.TextOverlay;
import me.piitex.engine.ui.text.Font;
import me.piitex.engine.ui.theme.DarkTheme;
import me.piitex.engine.ui.theme.ThemeManager;
import me.piitex.engine.utils.flags.GeneratedClass;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The pointer in a scene's world: a board of nodes seen through the scene's {@link Camera}, hit tested by its
 * {@link me.piitex.engine.game.PickLayer}.
 * <ul>
 *   <li>Click a node to select it, drag it to move it.</li>
 *   <li>Drag from a node's output (right) to another's input (left) to wire them. The port is a pickable above its
 *       node, so the press goes to the port.</li>
 *   <li>Drag empty ground to pan, turn the wheel to zoom towards the pointer.</li>
 *   <li>The "Add node" button is the interface: pressing it never reaches the board below it.</li>
 *   <li>The settings card is the interface too, but in the world, in the scene's
 *       {@link Scene#getWorldContainer() world container}: it pans and zooms with the board, and its field, slider,
 *       dropdown and button work at any zoom. Drag its empty part to move it.</li>
 * </ul>
 */
@GeneratedClass(prompter = "piitex", model = "Claude Opus 5.5", reviewed = false)
public class NodeBoardDemo {

    static void main() {
        Window window = new Window(new WindowOptions("Node Board Demo").setDimensions(1000, 640).setSplashEnabled(false));
        Font.setDefaultFont(new File("rengl-examples/src/main/resources/Roboto-Regular.ttf"));
        ThemeManager.setCurrent(new DarkTheme());
        window.getSceneManager().set(new Board());
        new Engine().start(window);
    }

    private static final class Node {
        static final float WIDTH = 140f, HEIGHT = 70f, PORT = 9f;
        final String name;
        float x, y;
        boolean hovered;

        Node(String name, float x, float y) {
            this.name = name;
            this.x = x;
            this.y = y;
        }

        Rect bounds() {
            return new Rect(x, y, WIDTH, HEIGHT);
        }

        float inX() {
            return x;
        }

        float outX() {
            return x + WIDTH;
        }

        float portY() {
            return y + HEIGHT / 2f;
        }
    }

    private record Wire(Node from, Node to) {
    }

    private static final class Board extends Scene {
        private static final Color GROUND = new Color(0.07f, 0.08f, 0.1f, 1f);
        private static final Color GRID = new Color(1f, 1f, 1f, 0.05f);
        private static final Color NODE = new Color(0.17f, 0.19f, 0.24f, 1f);
        private static final Color NODE_HOVER = new Color(0.22f, 0.25f, 0.31f, 1f);
        private static final Color SELECTED = new Color(1f, 0.78f, 0.3f, 1f);
        private static final Color EDGE = new Color(1f, 1f, 1f, 0.15f);
        private static final Color PORT = new Color(0.4f, 0.75f, 1f, 1f);
        private static final Color PORT_HOVER = new Color(0.75f, 0.92f, 1f, 1f);
        private static final Color WIRE = new Color(0.4f, 0.75f, 1f, 0.8f);

        private final Camera camera = new Camera();
        private final List<Node> nodes = new ArrayList<>();
        private final List<Wire> wires = new ArrayList<>();
        private final Map<Pickable, Node> inputs = new HashMap<>(); // each node's input port
        private final TextOverlay status = new TextOverlay("", 14f, Color.WHITE);
        private final org.jetbrains.skia.Font label = Font.sized(15f);
        private Node selected;
        private Node wiringFrom; // the node whose output a wire is being dragged from
        private float wireEndX, wireEndY;
        private Pickable hoveredInput;
        private int added;
        private String recipe = "Iron";
        private SliderOverlay speed;
        private TextFieldOverlay title;

        Board() {
            setCamera(camera);
        }

        @Override
        protected void onEnter() {
            addNode("Ore", -320, -120);
            addNode("Smelter", -60, -40);
            addNode("Press", 200, -140);
            addNode("Storage", 200, 80);
            wires.add(new Wire(nodes.get(0), nodes.get(1)));

            TextOverlay help = new TextOverlay("Click to select, drag to move. Drag an output (right) to an input (left) to wire. "
                    + "Drag empty ground to pan, wheel to zoom.", 14f, Color.GRAY);
            help.setPosition(16, 16);
            status.setPosition(16, 40);
            ButtonOverlay add = new ButtonOverlay("Add node", 120, 34);
            add.setPosition(16, 70);
            add.onAction(() -> {
                var center = camera.screenToWorld(camera.getViewportWidth() / 2f, camera.getViewportHeight() / 2f);
                float step = 24f * (++added % 6); // each new node a little lower and to the right, so they don't stack
                addNode("Node " + added, center.x() - Node.WIDTH / 2f + step, center.y() - Node.HEIGHT / 2f + step);
            });
            getContainer().addElements(help, status, add);
            addCard();
        }

        /** A settings card in the world, beside the nodes: drawn through the camera and used under the pointer through it. */
        private void addCard() {
            Container card = new Container(-330, 100, 250, 196);
            card.useTheme();
            card.setDraggable(true); // its empty part drags it, by world units
            TextOverlay heading = new TextOverlay("Smelter settings", 15f, Color.WHITE);
            heading.setPosition(14, 12);
            title = new TextFieldOverlay(14, 38, 222, 28);
            title.setText("Smelter");
            TextOverlay speedLabel = new TextOverlay("Speed", 13f, Color.GRAY);
            speedLabel.setPosition(14, 80);
            speed = new SliderOverlay(160, 20, 0, 100, 40);
            speed.setPosition(76, 78);
            DropdownOverlay<String> recipes = new DropdownOverlay<>(140, 26);
            recipes.setItems(List.of("Iron", "Copper", "Gold", "Steel"));
            recipes.setSelectedIndex(0);
            recipes.onSelect(item -> recipe = item);
            recipes.setPosition(14, 114);
            ButtonOverlay reset = new ButtonOverlay("Reset", 70, 26);
            reset.setPosition(166, 114);
            reset.onAction(() -> speed.setValue(40));
            TextOverlay hint = new TextOverlay("Drag the card's empty part to move it", 12f, Color.GRAY);
            hint.setPosition(14, 158);
            card.addElements(heading, title, speedLabel, speed, recipes, reset, hint);
            getWorldContainer().addElement(card);
        }

        private void addNode(String name, float x, float y) {
            Node node = new Node(name, x, y);
            nodes.add(node);
            float[] grab = new float[2];
            getPickLayer().add(Pickable.of(node::bounds)
                    .setCursor(CursorMode.RESIZE_ALL)
                    .onHoverEnter(_ -> node.hovered = true)
                    .onHoverExit(_ -> node.hovered = false)
                    .onClick(_ -> selected = node)
                    .onPress(e -> {
                        grab[0] = node.x - e.x();
                        grab[1] = node.y - e.y();
                    })
                    .onDragStart(_ -> selected = node)
                    .onDrag(e -> {
                        node.x = e.x() + grab[0];
                        node.y = e.y() + grab[1];
                    }));
            // Ports sit above their node, so a press on one goes to the port.
            Pickable output = Pickable.of(() -> new Circle(node.outX(), node.portY(), Node.PORT + 3f))
                    .setZ(1)
                    .setCursor(CursorMode.CROSSHAIR)
                    .onPress(e -> {
                        wiringFrom = node;
                        wireEndX = e.x();
                        wireEndY = e.y();
                    })
                    .onDrag(e -> {
                        wireEndX = e.x();
                        wireEndY = e.y();
                        Pickable under = getPickLayer().pick(e.x(), e.y(), p -> p.getZ() == 2);
                        hoveredInput = under;
                    })
                    .onRelease(e -> {
                        Pickable under = getPickLayer().pick(e.x(), e.y(), p -> p.getZ() == 2);
                        Node target = under == null ? null : inputs.get(under);
                        if (target != null && target != node) wires.add(new Wire(node, target));
                        wiringFrom = null;
                        hoveredInput = null;
                    });
            Pickable input = Pickable.of(() -> new Circle(node.inX(), node.portY(), Node.PORT + 3f)).setZ(2);
            inputs.put(input, node);
            getPickLayer().add(output);
            getPickLayer().add(input);
        }

        @Override
        protected boolean onPointerPress(PointerEvent e) {
            if (!e.isLeft()) return false;
            selected = null; // a press on empty ground: drop the selection and drag the view
            return true;
        }

        @Override
        protected void onPointerDrag(PointerEvent e) {
            camera.pan(e.deltaX(), e.deltaY());
        }

        @Override
        protected boolean onPointerScroll(PointerEvent e) {
            camera.zoomAt(e.screenX(), e.screenY(), e.scrollY() > 0 ? 1.1f : 1f / 1.1f, 0.3f, 3f);
            return true;
        }

        @Override
        protected void update(float delta) {
            Pickable hovered = getPickLayer().getHovered();
            String over = hovered == null ? "nothing" : hovered.getZ() == 0 ? "a node" : hovered.getZ() == 1 ? "an output" : "an input";
            status.setText(String.format("Zoom %.2f   over %s   %d wires%s   card: %s, speed %d, %s", camera.getZoom(), over,
                    wires.size(), selected == null ? "" : "   selected: " + selected.name, title.getText(),
                    Math.round(speed.getValue()), recipe));
        }

        @Override
        protected void render(Renderer renderer, float alpha) {
            renderer.drawQuad(0, 0, camera.getViewportWidth(), camera.getViewportHeight(), GROUND, 0f);
            camera.begin(renderer);
            Rect view = camera.getVisibleBounds();
            float step = 40f;
            for (float gx = (float) Math.floor(view.x() / step) * step; gx < view.x() + view.width(); gx += step) {
                renderer.drawLine(gx, view.y(), gx, view.y() + view.height(), GRID, 1f / camera.getZoom());
            }
            for (float gy = (float) Math.floor(view.y() / step) * step; gy < view.y() + view.height(); gy += step) {
                renderer.drawLine(view.x(), gy, view.x() + view.width(), gy, GRID, 1f / camera.getZoom());
            }
            for (Wire wire : wires) {
                renderer.drawLine(wire.from.outX(), wire.from.portY(), wire.to.inX(), wire.to.portY(), WIRE, 3f);
            }
            if (wiringFrom != null) {
                renderer.drawLine(wiringFrom.outX(), wiringFrom.portY(), wireEndX, wireEndY, PORT_HOVER, 2f);
            }
            for (Node node : nodes) {
                renderer.drawQuad(node.x, node.y, Node.WIDTH, Node.HEIGHT, node.hovered ? NODE_HOVER : NODE, 8f);
                renderer.drawBorder(node.x, node.y, Node.WIDTH, Node.HEIGHT, node == selected ? SELECTED : EDGE,
                        node == selected ? 2f : 1f, 8f);
                renderer.drawCircle(node.inX(), node.portY(), Node.PORT, hoveredInput != null && inputs.get(hoveredInput) == node ? PORT_HOVER : PORT);
                renderer.drawCircle(node.outX(), node.portY(), Node.PORT, PORT);
            }
            camera.end(renderer);
            // Names in window coordinates, so the text stays sharp at any zoom.
            for (Node node : nodes) {
                var at = toScreen(node.x + 12f, node.y + 24f);
                renderer.drawText(node.name, at.x(), at.y(), label, Color.WHITE);
            }
        }
    }
}
