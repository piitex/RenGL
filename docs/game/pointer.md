# The pointer in the world

[Documentation](../README.md) › [Game](README.md)

The interface handles the mouse over its own elements. For the world a scene draws (units on a map, nodes in a
graph, buildings in a city), a `Scene` has its own pointer hooks and a **pick layer** that does the hit testing, so a
game doesn't convert coordinates, test shapes and track press, drag and release by hand.

```java nocompile
public class Board extends Scene {
    private final List<Node> nodes = new ArrayList<>();

    public Board() {
        setCamera(new Camera());                     // the viewport follows the window from now on
    }

    @Override
    protected void onEnter() {
        for (Node node : nodes) {
            float[] grab = new float[2];
            getPickLayer().add(Pickable.of(node::bounds)   // asked each time, so it follows the node
                    .setCursor(CursorMode.POINTER)
                    .onClick(e -> select(node))
                    .onPress(e -> { grab[0] = node.x - e.x(); grab[1] = node.y - e.y(); })
                    .onDrag(e -> node.moveTo(e.x() + grab[0], e.y() + grab[1])));
        }
    }

    // A press that no pickable took, on empty ground: drag the view.
    @Override
    protected boolean onPointerPress(PointerEvent e) {
        return e.isLeft();
    }

    @Override
    protected void onPointerDrag(PointerEvent e) {
        getCamera().pan(e.deltaX(), e.deltaY());
    }

    @Override
    protected boolean onPointerScroll(PointerEvent e) {
        getCamera().zoomAt(e.screenX(), e.screenY(), e.scrollY() > 0 ? 1.1f : 1 / 1.1f, 0.25f, 4f);
        return true;
    }

    @Override
    protected void render(Renderer renderer, float alpha) {
        getCamera().begin(renderer);
        for (Node node : nodes) node.draw(renderer);
        getCamera().end(renderer);
    }
}
```

A runnable example is `me.piitex.examples.demo.NodeBoardDemo`: nodes to select and drag, ports to wire one node to
another, empty ground to pan, the wheel to zoom, a button over the board that never reaches it, and a settings card in
the world that pans and zooms with the board.

## The interface comes first

Only what the interface leaves reaches the world. A press on a button, a slider, a text field, a draggable panel or
anything else that uses the mouse never gets to a scene, and while the pointer is over such an element it is not over
the world: pickables lose their hover and the scene gets `onPointerExit`. A label, an image or the empty part of a
panel is not in the way; the world can be clicked through them, as with [game input](../input/game-input.md#what-reaches-the-game).
A popup or modal keeps the pointer from the world while it is open.

## The interface in the world

Elements can live in the world too: a panel beside a building, a nameplate over a unit, a card on a board.
`getWorldContainer()` is a container whose children are placed in world units and drawn through the scene's camera, so
they pan and zoom with the world, and they keep working under the mouse at any zoom:

```java nocompile
Container card = new Container(-330, 100, 250, 190);   // world units
card.useTheme();
card.setDraggable(true);                                 // drag its empty part to move it through the world
card.addElements(new TextFieldOverlay(14, 38, 222, 28), slider, recipes, reset);
getWorldContainer().addElement(card);
```

- Buttons click, sliders and scrollbars follow the pointer, a draggable container moves by the world distance the
  pointer moved, text fields take the keyboard, and the wheel scrolls a scroll container, all where the camera draws
  them.
- Their positions are world points: `getAbsoluteX()`, the positions a drag or a click hands them, and
  `getPointerX()`/`getPointerY()`, the pointer in the element's own space.
- A dropdown's list, a context menu, a color or date picker open in the world beside the element, at the world's
  zoom, above everything else in the window. They are kept inside the part of the world in view, and close when the
  element goes out of view.
- A draggable container in the world isn't kept inside the window as one on the window is; `setDragBounds` still
  confines it.
- Elements in it are the interface, as above: over a button or a field the pointer is not over the world, and the
  plain part of a panel lets presses through to it. The world container sits behind the scene's other elements, which
  stay on the window over it, and it is drawn after `render`, so over what the scene draws itself.
- Text stays sharp at any zoom. Images are scaled like any other drawing.
- Tooltips show at their usual size by the pointer, and screen readers and the system's text input get the window
  bounds of where an element is drawn.

`WorldContainer` is the class; one can't go inside another.

## The scene's camera

`setCamera(camera)` hands the scene the camera its world is drawn through. Then:

- the camera's viewport is kept on the whole window: set as the scene enters, before `onEnter`, and on every resize,
  before `onResize`. `setCameraFollowsWindow(false)` leaves the viewport to you, for a view in part of the window;
- every `PointerEvent` the scene gets has the world point under the pointer in `x()` and `y()`;
- `toWorld(x, y)` and `toScreen(x, y)` convert between window and world points.

The scene still draws through the camera itself, between `begin` and `end` in `render`. Without a camera, world
points are window points. An [`EntityScene`](entities.md) always has one.

## Pointer hooks

| Hook | When |
|---|---|
| `onPointerPress(e)` | A button pressed over the scene that no element and no pickable took. Return `true` to take it: the scene then holds the pointer until every button is released |
| `onPointerDrag(e)` | A move while the scene holds the pointer, wherever the pointer goes, even over the interface or out of the window |
| `onPointerRelease(e)` | A button released while the scene holds the pointer. Delivered even if the scene was paused meanwhile, so a drag never sticks |
| `onPointerMove(e)` | A move over the scene with nothing holding the pointer. Return `true` if the pointer is over something of the scene's, to keep the hover from the scenes below |
| `onPointerExit()` | The pointer stopped being over the scene: it went over the interface, out of the window, or another scene took it |
| `onPointerScroll(e)` | A wheel turn nothing in the interface scrolled. Return `true` to take it |

A press goes to the scenes top first, until one takes it, like a key to `onKey`. Only scenes that are visible,
running and past their [input delay](scenes.md#popup-scenes) get the pointer, so the game under a pause menu gets
nothing, while a HUD scene that doesn't pause the game below lets presses on its empty ground through to it. A press
no scene takes, and a wheel turn no scene takes, go on to the polled [`Input`](../input/game-input.md) as before; one a
scene takes does not, so `isMouseJustPressed` doesn't fire for a click on a unit.

A `PointerEvent` carries:

| Part | What it is |
|---|---|
| `x()`, `y()` | The world point under the pointer, through the scene's camera |
| `screenX()`, `screenY()` | The pointer in window points |
| `deltaX()`, `deltaY()` | How far the pointer moved since the last move, in window points. Pass them to `Camera.pan` to drag the view |
| `button()` | The button pressed or released (`GLFW_MOUSE_BUTTON_*`), or -1 for a move or a wheel turn. `isLeft()`, `isRight()`, `isMiddle()` |
| `buttons()`, `isDown(button)` | The buttons held |
| `mods()` | The modifier keys held (`GLFW_MOD_*`) |
| `scrollX()`, `scrollY()` | The wheel offsets of a wheel turn |

The deltas are in window points on purpose: when a drag pans the camera, the world point under the pointer hardly
moves, so a delta in world units would be close to zero.

## The pick layer

`getPickLayer()` holds the scene's `Pickable`s. Each covers an area of the world:

| Made with | Covers |
|---|---|
| `Pickable.of(shape)` | A fixed `Rect`, `Circle` or `Polygon`. `setShape` replaces it |
| `Pickable.of(() -> shape)` | Whatever shape the supplier returns when tested, so it follows a moving object |
| `new Pickable((x, y) -> ...)` | Any area, such as a curved wire between two nodes |

and says what happens with callbacks, each given the `PointerEvent`:

| Callback | Called when |
|---|---|
| `onPress` | A button it takes is pressed over it |
| `onClick` | It is pressed and released without moving past the drag threshold, with the pointer still over it |
| `onDragStart` | The pointer moved past the drag threshold with the button held. `getPickLayer().getPressX()`/`getPressY()` has where the press was |
| `onDrag` | Every move of the drag, starting with the one that crossed the threshold |
| `onDragEnd` | The button is released after a drag. No click follows a drag |
| `onRelease` | The button is released, after a click or a drag |
| `onHoverEnter`, `onHoverExit` | The pointer comes over it, or leaves it, as the topmost pickable there |

The rules:

- **Topmost wins.** Where pickables overlap, the highest `setZ` gets the press and the hover, and among equal z the one
  added last. Give a node's ports a higher z than the node, and a press on a port goes to the port.
- **Presses fall through what doesn't use them.** A press goes to the topmost pickable that takes the button (only the
  left one unless `setButtons` says otherwise) and has a press, click, release or drag callback. A pickable with only
  hover callbacks lets presses through. If no pickable takes it, the press goes to `onPointerPress`.
- **The pressed pickable keeps the pointer** until that button is released, wherever the pointer goes.
- **Click or drag** is told apart by `setDragThreshold`, 4 window points by default, the same as the interface's.
- **Hover** is the topmost enabled pickable under the pointer, updated on every move, during drags too. To find a drop
  target under a dragged pickable, ask `pick(e.x(), e.y(), p -> p != dragged)`.
- **Cursor.** `setCursor` on a pickable shows that cursor while it is hovered or pressed; `Scene.setPointerCursor` sets
  one for the rest of the scene's world. Elements of the interface show their own.

`pick(x, y)` and `pickAll(x, y)` answer "what is here?" without the pointer, and `setEnabled(false)` turns a pickable,
or the whole layer, off. Pickables are tested one by one, topmost first, which is quick for hundreds; with thousands,
keep them in a [`SpatialGrid`](spatial-grid.md) and add only the ones near the view.

Callbacks may add and remove pickables. A pickable removed while pressed or hovered hears nothing more.

## Entities

An [`EntityScene`](entities.md) draws through its camera, so its hooks and pick layer are in the same world units as
its entities. `entityAt(x, y)` is the last-drawn active entity whose [`Bounded`](entities.md) components (sprites,
colliders) cover a world point. For hover, click and drag, give an entity a pickable that follows its bounds:

```java nocompile
SpriteRenderer sprite = crate.getComponent(SpriteRenderer.class);
scene.getPickLayer().add(Pickable.of(sprite::getBounds).onClick(e -> open(crate)));
```

Bounds are upright rectangles, so a turned sprite is picked a little outside its corners.

## Things to know

- Every hook and callback runs on the render thread, during input handling, before the frame's updates.
- An exception thrown by a hook is logged, and input carries on.
- A scene removed from the stack while it holds the pointer lets go of it; its pick layer forgets the press and the
  hover without calling anyone.
- The scene's own container still gets the mouse as before: elements in it are the interface, and its empty part is
  the world.
