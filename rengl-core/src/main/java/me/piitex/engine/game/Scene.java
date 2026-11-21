package me.piitex.engine.game;

import me.piitex.engine.Window;
import me.piitex.engine.event.EventBus;
import me.piitex.engine.event.Subscription;
import me.piitex.engine.gl.renderer.Renderer;
import me.piitex.engine.graphics.Camera;
import me.piitex.engine.input.InputContext;
import me.piitex.engine.math.Vec2;
import me.piitex.engine.scheduler.Playable;
import me.piitex.engine.scheduler.Task;
import me.piitex.engine.scheduler.Timers;
import me.piitex.engine.ui.CursorMode;
import me.piitex.engine.ui.color.Color;
import me.piitex.engine.ui.containers.Container;
import me.piitex.engine.ui.containers.WorldContainer;
import me.piitex.engine.utils.flags.GeneratedClass;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/**
 * One screen or state of a game: a main menu, the gameplay, a pause menu, a loading screen. Scenes live on the
 * window's {@link SceneManager}, which keeps them in a stack: the top one is the one being played, and the ones below
 * it wait, paused, until it is removed. Pushing a pause menu over the gameplay and popping it again is the typical use.
 * <p>
 * Extend this class and override the hooks you need. Every hook runs on the render thread.
 * <ul>
 *   <li>{@link #onEnter()} when the scene is added, {@link #onExit()} when it is removed. Build the scene's UI in
 *       {@code onEnter}.</li>
 *   <li>{@link #onPause()} and {@link #onResume()} when a scene above it starts and stops pausing it.</li>
 *   <li>{@link #fixedUpdate(float)} at the fixed tick rate, for game logic and physics, and {@link #update(float)}
 *       once per frame. Both run on game time (see {@link GameTime}) and only while the scene is not paused.</li>
 *   <li>{@link #render(Renderer, float)} to draw the game world with the {@link Renderer} directly.</li>
 *   <li>{@link #onKey(int, int, int)} for keyboard input no text field or other focused element has taken.</li>
 *   <li>{@link #onPointerPress}, {@link #onPointerDrag}, {@link #onPointerRelease}, {@link #onPointerMove} and
 *       {@link #onPointerScroll} for the mouse over the scene's world, wherever no element of the interface takes
 *       it.</li>
 * </ul>
 * For controls, polling is usually simpler than {@code onKey}: add an {@link InputContext} with the scene's actions
 * with {@link #addInputContext}, and ask it in {@link #fixedUpdate} or {@link #update} whether an action is held or was
 * just pressed. The window's {@link me.piitex.engine.input.Input} has the raw keys and mouse.
 * <p>
 * Every scene has a {@link #getContainer() container} that fills the window. Add buttons, text and other elements
 * to it as with any container. They are drawn above what {@link #render} draws, work with the mouse as usual, and
 * keep running on real time even while the scene is paused. Scenes are drawn below every container added to the
 * window directly, so those (a debug overlay, say) stay on top of whatever scene is showing, as do popups and modals.
 * <p>
 * <h2>The world and the pointer</h2>
 * A scene that draws a world through a {@link Camera} can {@link #setCamera hand it to the scene}: its viewport then
 * follows the window, and the pointer hooks get world coordinates. Things in the world that the mouse can hover, click
 * and drag go in the scene's {@link #getPickLayer() pick layer}, which does the hit testing. Presses no pickable takes
 * come to {@link #onPointerPress}, for panning the view or placing things on empty ground:
 * <pre>{@code
 * final class Board extends Scene {
 *     Board() {
 *         setCamera(new Camera());
 *         for (Node node : nodes) {
 *             getPickLayer().add(Pickable.of(node::bounds).onClick(e -> select(node)));
 *         }
 *     }
 *
 *     protected boolean onPointerPress(PointerEvent e) {
 *         return true;                                       // a press on empty ground: drag the view
 *     }
 *
 *     protected void onPointerDrag(PointerEvent e) {
 *         getCamera().pan(e.deltaX(), e.deltaY());
 *     }
 *
 *     protected boolean onPointerScroll(PointerEvent e) {
 *         getCamera().zoomAt(e.screenX(), e.screenY(), e.scrollY() > 0 ? 1.1f : 1 / 1.1f, 0.25f, 4f);
 *         return true;
 *     }
 *
 *     protected void render(Renderer renderer, float alpha) {
 *         getCamera().begin(renderer);
 *         for (Node node : nodes) node.draw(renderer);
 *         getCamera().end(renderer);
 *     }
 * }
 * }</pre>
 * The interface always comes first: a press on a button, a slider or any other element that uses the mouse never
 * reaches the world, and the pointer over one is not over the world.
 * <p>
 * <h2>Popup scenes</h2>
 * A popup scene, such as a level-up choice or a "game over" box, is an {@link #setOverlay overlay} that pauses the game
 * below. (It is a scene, not one of the window's own popups, such as a dropdown's list.) A few settings save writing
 * the same code in each one:
 * <ul>
 *   <li>{@link #setBackdrop} dims the scenes below, fading in;</li>
 *   <li>{@link #setInputDelay} ignores presses and clicks for a moment after it opens, so a click or key meant for the
 *       game doesn't choose something in it by accident;</li>
 *   <li>{@link #getAge()} is how long it has been open, to animate it by;</li>
 *   <li>{@link #dismiss()} removes it, and does nothing when it is already gone, so it can be called twice;</li>
 *   <li>the game queues it with {@link #queue} rather than pushing it, so it waits for any popup already open and
 *       any transition playing.</li>
 * </ul>
 * <pre>{@code
 * final class LevelUpPopup extends Scene {
 *     LevelUpPopup() {
 *         setOverlay(true);
 *         setBackdrop(new Color(0f, 0f, 0f, 0.5f), 0.25f);
 *         setInputDelay(0.4f);
 *     }
 *
 *     protected void onEnter() {
 *         ButtonOverlay ok = new ButtonOverlay("OK", 18f, Color.WHITE, 200, 44);
 *         ok.onAction(this::dismiss);
 *         getContainer().addElement(ok);
 *     }
 * }
 *
 * // In the game scene, when the player levels up:
 * queue(new LevelUpPopup());
 * }</pre>
 * A scene can be on at most one stack at a time, and can be pushed again after it has been removed.
 */
@GeneratedClass(prompter = "piitex", model = "Claude Opus 5.5", reviewed = false)
public abstract class Scene {
    private final Container container = new SceneContainer(this);
    private final Timers timers = new Timers();
    private boolean overlay;
    private boolean pausesBelow = true;
    private final List<InputContext> inputContexts = new ArrayList<>();
    private final List<Subscription> subscriptions = new ArrayList<>();
    private final ArrayDeque<Queued> queued = new ArrayDeque<>();
    private float inputDelay;
    private Color backdrop;
    private float backdropFade;
    private Camera camera;
    private boolean cameraFollowsWindow = true;
    private PickLayer pickLayer;
    private WorldContainer worldContainer;
    private CursorMode pointerCursor;
    private boolean hooksHavePointer; // the held press went to onPointerPress rather than the pick layer
    private boolean pointerInside; // has had pointer moves since the last onPointerExit
    float age; // real seconds on the stack

    SceneManager manager; // non-null while on a stack
    SceneManager leaving; // non-null while drawn going out in a transition, until onExit
    boolean visible;
    boolean running;

    /**
     * Called when the scene is added to the stack, after the scene below it (if any) has been paused. The container
     * already fills the window.
     */
    protected void onEnter() {
    }

    /**
     * Called when the scene is removed from the stack. Its container is already off the window, and its timers,
     * tweens, sequences and {@link #subscribe event subscriptions} are cancelled. When the removal plays a {@link SceneTransition}, this comes at the end of the transition, once the
     * scene has stopped being drawn, so it is the place to release anything {@link #render} uses. Not called when
     * the application closes; use {@link Window#onClose} for that.
     */
    protected void onExit() {
    }

    /**
     * Called when a scene pushed above this one pauses it. From now on {@link #update}, {@link #fixedUpdate} and
     * the scene's timers stop until {@link #onResume()}.
     */
    protected void onPause() {
    }

    /**
     * Called when this scene runs again after {@link #onPause()}, typically because the scene above it was popped.
     */
    protected void onResume() {
    }

    /**
     * Game logic at the fixed tick rate, {@link GameTime#getTickRate()} times per second of game time. {@code step}
     * is always {@link GameTime#getFixedDelta()}, so movement written as {@code position += speed * step} plays out
     * the same at any frame rate. Only called while this scene is running (see {@link #isRunning()}).
     */
    protected void fixedUpdate(float step) {
    }

    /**
     * Called once per frame while this scene is running, after the fixed steps for the frame. {@code delta} is the
     * frame's game time in seconds ({@link GameTime#getDelta()}): scaled by the time scale, and 0 while
     * {@link GameTime#setPaused game time is paused}.
     */
    protected void update(float delta) {
    }

    /**
     * Draws the scene's world, in window coordinates, below the elements in {@link #getContainer()}. Called every
     * frame the scene is visible, including while it is paused under an overlay, and while a
     * {@link SceneTransition} draws it on its way out, after it has left the stack. Only draw here; change state in
     * {@link #update} or {@link #fixedUpdate}. {@code alpha} is {@link GameTime#getAlpha()}, for drawing things
     * moved in {@link #fixedUpdate} between their last two positions.
     */
    protected void render(Renderer renderer, float alpha) {
    }

    /**
     * A key press or repeat that no focused element (a text field, say), popup or modal has taken, while this scene
     * is running and its {@link #setInputDelay input delay} is over. Return true to consume it; otherwise it goes on to the scene below, if that one is running too.
     * <p>
     * Key releases are different: every scene on the stack gets every release, paused or not, even while a text field
     * has the keyboard, and consuming one doesn't stop it. So a scene tracking held keys never misses one being let
     * go. {@code key}, {@code action} and {@code mods} are GLFW values: {@code GLFW_KEY_*}, {@code GLFW_PRESS}/
     * {@code GLFW_REPEAT}/{@code GLFW_RELEASE}, {@code GLFW_MOD_*}. Tab presses are kept for moving focus between
     * elements while an element has focus or a popup or modal is open; otherwise they come here first, and move focus
     * only if no scene consumes them and no {@link InputContext} binds Tab.
     */
    protected boolean onKey(int key, int action, int mods) {
        return false;
    }

    /**
     * A mouse button pressed over the scene where no element of the interface and no {@link #getPickLayer() pickable}
     * took it, while the scene is visible, running and its {@link #setInputDelay input delay} is over. Return true to
     * take it: the scene then holds the pointer until every button is released, getting every move as
     * {@link #onPointerDrag} and every release as {@link #onPointerRelease}, wherever the pointer goes. A button pressed
     * while the scene holds the pointer comes here too, and the result is ignored. Return false to let it go on to the
     * scene below, and then to the polled {@link me.piitex.engine.input.Input}.
     */
    protected boolean onPointerPress(PointerEvent e) {
        return false;
    }

    /**
     * A pointer move while the scene holds the pointer from a press {@link #onPointerPress} took, even over the
     * interface or outside the window. Called while the scene is running.
     */
    protected void onPointerDrag(PointerEvent e) {
    }

    /**
     * A button released while the scene holds the pointer from a press {@link #onPointerPress} took. Called whether or
     * not the scene is running, so a drag never stays stuck.
     */
    protected void onPointerRelease(PointerEvent e) {
    }

    /**
     * A pointer move over the scene with nothing holding the pointer, where no element of the interface that uses the
     * mouse is under it. Return true if the pointer is over something of the scene's that the scenes below should
     * not also show as hovered; they then get {@link #onPointerExit()}. The pick layer counts too: a hovered pickable
     * stops the move whatever this returns.
     */
    protected boolean onPointerMove(PointerEvent e) {
        return false;
    }

    /**
     * The pointer has stopped being over the scene: it went over the interface, out of the window, or a scene above
     * took it. Called once after the last {@link #onPointerMove} or {@link #onPointerDrag}.
     */
    protected void onPointerExit() {
    }

    /**
     * A wheel turn no element of the interface scrolled, over the scene while it is visible, running and ready, with
     * the offsets in {@link PointerEvent#scrollX()} and {@link PointerEvent#scrollY()}. Return true to take it, or false
     * to let it go on to the scene below and then the polled {@link me.piitex.engine.input.Input}.
     */
    protected boolean onPointerScroll(PointerEvent e) {
        return false;
    }

    /**
     * Adds an {@link InputContext} that receives input while this scene is running. A scene's contexts get presses
     * before those of the scenes below it, and after the window's own; among the scene's contexts, the last added comes
     * first. A context can belong to several scenes, such as shared menu controls.
     */
    public void addInputContext(InputContext context) {
        if (context == null) throw new IllegalArgumentException("context must not be null");
        if (!inputContexts.contains(context)) inputContexts.add(context);
    }

    public void removeInputContext(InputContext context) {
        inputContexts.remove(context);
    }

    /**
     * The contexts added with {@link #addInputContext}, in the order they were added.
     */
    public List<InputContext> getInputContexts() {
        return Collections.unmodifiableList(inputContexts);
    }

    /**
     * Called when the window changes size, after the container has been resized to match. Also called on
     * scenes that are paused or hidden, so they are laid out correctly when they show again.
     */
    protected void onResize(int width, int height) {
    }

    /**
     * The container holding this scene's elements. It covers the whole window, follows its size, and has no
     * background or border unless you give it one.
     */
    public Container getContainer() {
        return container;
    }

    /**
     * The camera the scene's world is seen through, or null (the default) for none, when world coordinates are window
     * coordinates.
     */
    public Camera getCamera() {
        return camera;
    }

    /**
     * Sets the camera the scene's world is seen through: the pointer hooks and the {@link #getPickLayer() pick layer}
     * get the world point under the pointer through it, and, unless {@link #setCameraFollowsWindow told otherwise},
     * its viewport is kept on the whole window, set as the scene enters (before {@link #onEnter()}) and on every resize
     * (before {@link #onResize}). The scene still draws through it itself, between {@link Camera#begin} and
     * {@link Camera#end} in {@link #render}. Null for none.
     */
    public void setCamera(Camera camera) {
        this.camera = camera;
        fitCamera();
    }

    public boolean isCameraFollowingWindow() {
        return cameraFollowsWindow;
    }

    /**
     * Whether the engine keeps the {@link #getCamera() camera}'s viewport on the whole window, true by default. Turn it
     * off for a camera that shows the world in only part of the window, and set the viewport yourself.
     */
    public void setCameraFollowsWindow(boolean follows) {
        this.cameraFollowsWindow = follows;
        fitCamera();
    }

    /**
     * The world point shown at the window point ({@code screenX}, {@code screenY}): through the {@link #getCamera()
     * camera}, or the same point when there is none.
     */
    public Vec2 toWorld(float screenX, float screenY) {
        Camera current = camera;
        return current == null ? new Vec2(screenX, screenY) : current.screenToWorld(screenX, screenY);
    }

    /**
     * Where the world point ({@code worldX}, {@code worldY}) is shown in the window; the reverse of {@link #toWorld}.
     */
    public Vec2 toScreen(float worldX, float worldY) {
        Camera current = camera;
        return current == null ? new Vec2(worldX, worldY) : current.worldToScreen(worldX, worldY);
    }

    /**
     * The scene's {@link PickLayer}: the things in its world that the pointer can hover, press, click and drag. Made on
     * first use. It gets presses before {@link #onPointerPress}.
     */
    public PickLayer getPickLayer() {
        if (pickLayer == null) pickLayer = new PickLayer();
        return pickLayer;
    }

    /**
     * A container for elements that live in the scene's world rather than on the window: a panel by a building, a
     * nameplate over a unit, a card on a board. Its children are placed in world units and drawn through the
     * {@link #getCamera() camera}, so they pan and zoom with the world, and they still work under the mouse at any zoom:
     * buttons click, sliders and draggable containers follow the pointer, text fields take the keyboard, and their
     * dropdowns and menus open in the world beside them. See {@link WorldContainer}.
     * <p>
     * Made on first use, and placed behind the scene's other elements, which stay on the window above it. It is drawn
     * after {@link #render}, so over what the scene draws itself. Elements in it are the interface: the pointer over one
     * that uses the mouse is not over the world, and its presses don't reach the pointer hooks or the
     * {@link #getPickLayer() pick layer}.
     */
    public WorldContainer getWorldContainer() {
        if (worldContainer == null) {
            worldContainer = new WorldContainer(null) {
                @Override
                public Camera getCamera() {
                    return camera; // the scene's camera now, should it be given another
                }
            };
            container.insertElement(worldContainer, 0);
        }
        return worldContainer;
    }

    public CursorMode getPointerCursor() {
        return pointerCursor;
    }

    /**
     * The cursor shown while the pointer is over the scene's world or the scene holds it, unless a
     * {@link Pickable#setCursor pickable} under it asks for another. Null, the default, for the normal one. Elements of
     * the interface show their own.
     */
    public void setPointerCursor(CursorMode cursor) {
        this.pointerCursor = cursor;
    }

    /**
     * The manager whose stack this scene is on, or null when it is not on one.
     */
    public SceneManager getSceneManager() {
        return manager;
    }

    /**
     * The window this scene is shown in, or null when it is not on a stack.
     */
    public Window getWindow() {
        SceneManager current = manager;
        return current == null ? null : current.getWindow();
    }

    /**
     * True while the scene is on a stack, from just before {@link #onEnter()} until it is removed. That is just
     * before {@link #onExit()}, or when a {@link SceneTransition} plays, at the start of the transition.
     */
    public boolean isActive() {
        return manager != null;
    }

    /**
     * True while the scene is drawn: it is the top scene, or every scene above it is an {@link #setOverlay overlay}.
     */
    public boolean isVisible() {
        return visible;
    }

    /**
     * True while the scene's updates and timers run: it is the top scene, or no scene above it
     * {@link #setPausesBelow pauses the ones below}. False between {@link #onPause()} and {@link #onResume()}.
     */
    public boolean isRunning() {
        return running;
    }

    /**
     * Whether the scenes below this one stay visible behind it, false by default. Make a pause menu or a dialog an
     * overlay so the paused game shows through; give its container a translucent background to dim it.
     */
    public void setOverlay(boolean overlay) {
        this.overlay = overlay;
        refresh();
    }

    public boolean isOverlay() {
        return overlay;
    }

    /**
     * Whether the scenes below this one are paused while it is on top of them, true by default. Turn it off for a
     * scene that should run alongside the one below, such as a HUD or a chat box over the gameplay. The scene
     * below then keeps receiving the keys this one does not consume.
     */
    public void setPausesBelow(boolean pausesBelow) {
        this.pausesBelow = pausesBelow;
        refresh();
    }

    public boolean isPausingBelow() {
        return pausesBelow;
    }

    /**
     * How long this scene has been on the stack, in real seconds: from 0 when it enters, counting on while it is paused
     * and while game time is paused or slowed down. For animating a menu or popup as it opens. Starts again from 0 if
     * the scene is pushed again.
     */
    public float getAge() {
        return age;
    }

    /**
     * For {@code seconds} after it enters, the scene takes no input: key presses skip its {@link #onKey}, presses its
     * {@link InputContext}s bind are dropped (rather than going to the scenes below), and its elements take no clicks
     * and show no hover. 0, the default, for none. For a popup that opens while the player is busy doing something
     * else, so a click or key meant for the game doesn't pick something in it. A key or button held from before is
     * ignored once the delay is over too, until it is pressed again.
     */
    public void setInputDelay(float seconds) {
        this.inputDelay = Math.max(0f, seconds);
    }

    public float getInputDelay() {
        return inputDelay;
    }

    /**
     * Whether the scene takes input: its {@link #setInputDelay input delay} is over.
     */
    public boolean isReady() {
        return age >= inputDelay;
    }

    /**
     * Fills the window with {@code color} behind this scene's drawing, to dim the scenes below an
     * {@link #setOverlay overlay}. Null for none, the default.
     */
    public void setBackdrop(Color color) {
        setBackdrop(color, 0f);
    }

    /**
     * As {@link #setBackdrop(Color)}, fading in from clear over {@code fadeInSeconds} after the scene enters.
     */
    public void setBackdrop(Color color, float fadeInSeconds) {
        this.backdrop = color;
        this.backdropFade = Math.max(0f, fadeInSeconds);
    }

    public Color getBackdrop() {
        return backdrop;
    }

    /**
     * Removes this scene from its stack, wherever it is in it. Returns false, doing nothing, if it isn't on one, so a
     * popup whose close button and Escape key both call this closes only once.
     */
    public boolean dismiss() {
        SceneManager current = manager;
        return current != null && current.remove(this);
    }

    /**
     * As {@link #dismiss()}, shown with {@code transition}; null for none.
     */
    public boolean dismiss(SceneTransition transition) {
        SceneManager current = manager;
        return current != null && current.remove(this, transition);
    }

    /**
     * Pushes {@code next} above this scene as soon as this scene is on top of the stack and no
     * {@link SceneTransition} is playing: at the end of this frame if it is already, otherwise once whatever is above
     * it has closed. Queued scenes go one at a time, in the order they were queued, each once the one before has
     * closed. For popups: several can be queued at once and show one after another, and none opens over a pause
     * menu, or during the transition into the scene that queued it.
     * <p>
     * Queued scenes that haven't been pushed yet are dropped when this scene is removed.
     */
    public void queue(Scene next) {
        queue(next, null);
    }

    /**
     * As {@link #queue(Scene)}, pushed with {@code transition}; null for none.
     */
    public void queue(Scene next, SceneTransition transition) {
        if (next == null) throw new IllegalArgumentException("scene must not be null");
        if (next == this) throw new IllegalArgumentException("a scene can't queue itself");
        queued.add(new Queued(next, transition));
    }

    /**
     * Whether scenes this one {@link #queue queued} are still waiting to be pushed.
     */
    public boolean hasQueued() {
        return !queued.isEmpty();
    }

    /**
     * Takes the next queued scene, or null if there is none.
     */
    Queued pollQueued() {
        return queued.poll();
    }

    void clearQueued() {
        queued.clear();
    }

    record Queued(Scene scene, SceneTransition transition) {
    }

    /**
     * Runs {@code action} after {@code seconds} of this scene's game time: the timer is scaled by
     * {@link GameTime#setTimeScale}, stops while the scene is paused, and is cancelled if the scene is removed first.
     * Use {@link me.piitex.engine.scheduler.Scheduler#after} for a timer on real time instead.
     */
    public Task after(float seconds, Runnable action) {
        return timers.after(seconds, action);
    }

    /**
     * As {@link #after}, but runs {@code action} every {@code seconds} until cancelled or the scene is removed.
     */
    public Task every(float seconds, Runnable action) {
        return timers.every(seconds, action);
    }

    /**
     * As {@link #every(float, Runnable)}, but the first run comes after {@code initialDelay}.
     */
    public Task every(float initialDelay, float interval, Runnable action) {
        return timers.every(initialDelay, interval, action);
    }

    /**
     * Plays a {@link me.piitex.engine.scheduler.Tween Tween}, a {@link me.piitex.engine.scheduler.Sequence Sequence}
     * or any other {@link Playable} on this scene's game time: like the scene's timers, it follows the time scale,
     * stops while the scene is paused, and is cancelled if the scene is removed first. Played from the render thread,
     * which includes every scene hook, it starts at once, so a tween's starting value is set before the next frame is
     * drawn. Returns the handle to cancel it with: the tween or sequence itself, or a new {@link Task}. Use
     * {@link me.piitex.engine.scheduler.Scheduler#play} to play one on real time instead.
     */
    public Task play(Playable playable) {
        return timers.play(playable);
    }

    /**
     * Subscribes {@code listener} to events of {@code type} on {@code bus} until this scene is removed from the stack,
     * so a scene that subscribes in {@link #onEnter()} needs no clean-up. The listener also hears events while the
     * scene is paused; check {@link #isRunning()} to ignore those. Returns the subscription, to cancel it sooner.
     * Render thread only.
     */
    public <E> Subscription subscribe(EventBus bus, Class<E> type, Consumer<? super E> listener) {
        Subscription subscription = bus.subscribe(type, listener);
        subscriptions.removeIf(s -> !s.isActive());
        subscriptions.add(subscription);
        return subscription;
    }

    void cancelSubscriptions() {
        for (Subscription subscription : subscriptions) subscription.cancel();
        subscriptions.clear();
    }

    Timers getTimers() {
        return timers;
    }

    private void refresh() {
        SceneManager current = manager;
        if (current != null) current.refresh();
    }

    /**
     * Puts the camera's viewport on the whole window, if the scene is on a stack and the camera follows the window.
     */
    void fitCamera() {
        Camera current = camera;
        if (current == null || !cameraFollowsWindow || manager == null) return;
        current.setViewport(0f, 0f, (float) container.getWidth(), (float) container.getHeight());
    }

    private PointerEvent toWorld(PointerEvent screen) {
        Camera current = camera;
        if (current == null) return screen;
        Vec2 world = current.screenToWorld(screen.screenX(), screen.screenY());
        return screen.atWorld(world.x(), world.y());
    }

    /**
     * A press the interface left. Returns whether the scene took it, and so holds the pointer.
     */
    boolean pointerPress(PointerEvent screen) {
        PointerEvent e = toWorld(screen);
        hooksHavePointer = false;
        if (pickLayer != null && pickLayer.press(e)) return true;
        hooksHavePointer = onPointerPress(e);
        return hooksHavePointer;
    }

    /**
     * Another button pressed while the scene holds the pointer.
     */
    void pointerPressHeld(PointerEvent screen) {
        if (hooksHavePointer) onPointerPress(toWorld(screen));
    }

    /**
     * A move while the scene holds the pointer.
     */
    void pointerDrag(PointerEvent screen) {
        PointerEvent e = toWorld(screen);
        pointerInside = true;
        if (pickLayer != null) pickLayer.move(e);
        if (hooksHavePointer) onPointerDrag(e);
    }

    /**
     * A release while the scene holds the pointer; {@code last} when no button is held any more.
     */
    void pointerRelease(PointerEvent screen, boolean last) {
        PointerEvent e = toWorld(screen);
        boolean hooks = hooksHavePointer;
        if (last) hooksHavePointer = false;
        if (pickLayer != null) pickLayer.release(e);
        if (hooks) onPointerRelease(e);
    }

    /**
     * A move over the scene with nothing holding the pointer. Returns whether the pointer is over something of the
     * scene's.
     */
    boolean pointerMove(PointerEvent screen) {
        PointerEvent e = toWorld(screen);
        pointerInside = true;
        boolean over = pickLayer != null && pickLayer.move(e);
        return onPointerMove(e) || over;
    }

    void pointerExit() {
        if (pickLayer != null) pickLayer.clearHover(null);
        if (!pointerInside) return;
        pointerInside = false;
        onPointerExit();
    }

    boolean pointerScroll(PointerEvent screen) {
        return onPointerScroll(toWorld(screen));
    }

    /**
     * The cursor for the pointer over the scene now: a pickable's, or else the scene's own.
     */
    CursorMode currentPointerCursor() {
        CursorMode cursor = pickLayer == null ? null : pickLayer.getCursor();
        return cursor != null ? cursor : pointerCursor;
    }

    /**
     * Forgets any press and hover without calling anyone, as the scene leaves the stack.
     */
    void resetPointer() {
        if (pickLayer != null) pickLayer.reset();
        hooksHavePointer = false;
        pointerInside = false;
    }

    /**
     * The scene's root container. Draws the scene's world after its own background and before its children.
     */
    private static final class SceneContainer extends Container {
        private final Scene scene;

        SceneContainer(Scene scene) {
            super(0, 0);
            this.scene = scene;
        }

        @Override
        public void renderWithTransitions(Renderer renderer) {
            SceneManager current = scene.manager;
            if (current != null && current.hidesScenes()) return; // the running scene transition draws it instead
            super.renderWithTransitions(renderer);
        }

        @Override
        protected void renderBackground(Renderer renderer) {
            super.renderBackground(renderer);
            Color backdrop = scene.backdrop;
            if (backdrop != null) {
                float fade = scene.backdropFade > 0f ? Math.min(1f, scene.age / scene.backdropFade) : 1f;
                renderer.drawQuad((float) getX(), (float) getY(), (float) getWidth(), (float) getHeight(), backdrop.withOpacity(fade), 0f);
            }
            scene.render(renderer, GameTime.getAlpha());
        }

        @Override
        public boolean interceptsPointer(double px, double py) {
            // Until the input delay is over, the container takes the mouse itself, so its elements get no clicks.
            return !scene.isReady() || super.interceptsPointer(px, py);
        }
    }
}
