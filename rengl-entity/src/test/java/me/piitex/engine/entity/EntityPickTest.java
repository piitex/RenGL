package me.piitex.engine.entity;

import me.piitex.engine.Window;
import me.piitex.engine.WindowOptions;
import me.piitex.engine.graphics.Camera;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The entity under a world point, and the camera an entity scene shares with its base scene. */
class EntityPickTest {

    @Test
    void entityAtFindsTheLastDrawnEntityCoveringThePoint() {
        EntityScene scene = new EntityScene();
        Entity back = scene.create("back");
        back.addComponent(new BoxCollider(100, 100));
        Entity front = scene.create("front");
        front.addComponent(new BoxCollider(20, 20));
        front.getTransform().setPosition(10, 0);
        Entity bare = scene.create("bare"); // no bounded component, so never picked
        bare.getTransform().setPosition(0, 0);

        assertSame(front, scene.entityAt(10, 0));
        assertSame(back, scene.entityAt(-30, 0));
        assertNull(scene.entityAt(200, 0));
        front.setActive(false);
        assertSame(back, scene.entityAt(10, 0), "inactive entities are skipped");
    }

    @Test
    void theCameraViewportFollowsTheWindowAndCanBeReplacedButNotRemoved() {
        Window window = new Window(new WindowOptions("test").setDimensions(320, 200));
        EntityScene scene = new EntityScene();
        assertNotNull(scene.getCamera());
        window.getSceneManager().push(scene);
        assertEquals(320f, scene.getCamera().getViewportWidth());
        assertEquals(200f, scene.getCamera().getViewportHeight());

        Camera other = new Camera();
        scene.setCamera(other);
        assertSame(other, scene.getCamera());
        assertEquals(320f, other.getViewportWidth(), "fitted at once while the scene is on a stack");
        assertThrows(IllegalArgumentException.class, () -> scene.setCamera(null));
    }
}
