package me.piitex.engine.render3d.scene;

import me.piitex.engine.render3d.math.Bounds;
import me.piitex.engine.render3d.math.Mat4;
import me.piitex.engine.render3d.math.Quat;
import me.piitex.engine.render3d.math.Vec3;
import me.piitex.engine.ui.color.Color;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Particles, decals and material shaders, as far as they go without a GPU.
 */
class EffectsTest {
    private static ParticleEffect3D plain() {
        return new ParticleEffect3D().speed(0f, 0f).lifetime(1f, 1f);
    }

    private static Mat4 at(float x) {
        return Mat4.translation(new Vec3(x, 0, 0));
    }

    @Test
    void aSteadyFlowKeepsItsRateWhateverTheFrameRate() {
        for (float step : new float[]{1f / 240f, 1f / 60f, 0.25f}) {
            Particles3D p = new Particles3D(plain(), 1000).setRate(100f);
            for (float t = 0; t < 0.9999f; t += step) p.update(step, at(0), true);
            assertEquals(100, p.getAlive(), 3, "at steps of " + step);
        }
    }

    @Test
    void particlesDieAndTheSystemGoesQuiet() {
        Particles3D p = new Particles3D(plain(), 10).burst(5);
        assertTrue(p.active());
        p.update(0.1f, at(0), true);
        assertEquals(5, p.getAlive());
        p.update(1f, at(0), true);
        assertEquals(0, p.getAlive());
        assertFalse(p.active());
    }

    @Test
    void neverMoreThanTheCapacity() {
        Particles3D p = new Particles3D(plain(), 100).setRate(10_000f).burst(500);
        p.update(0.5f, at(0), true);
        assertEquals(100, p.getAlive());
    }

    @Test
    void aFastEmitterLeavesAnUnbrokenTrail() {
        Particles3D p = new Particles3D(plain().size(0.001f, 0.001f), 1000).setRate(100f);
        p.update(0.1f, at(0), true);
        p.clear();
        p.update(0.1f, at(100), true);
        float[] sphere = p.sphere(at(100));
        assertEquals(10, p.getAlive(), 1);
        assertEquals(45f, sphere[3], 6f, "spread along the hundred units the node moved");
    }

    @Test
    void localParticlesFollowTheNodeAndOthersStay() {
        Particles3D stay = new Particles3D(plain(), 10).burst(1), follow = new Particles3D(plain(), 10).setLocal(true).burst(1);
        for (Particles3D p : new Particles3D[]{stay, follow}) {
            p.update(0.1f, at(0), true);
            p.update(0.1f, at(50), true);
        }
        assertEquals(0f, stay.sphere(at(50))[0], 0.01f);
        assertEquals(50f, follow.sphere(at(50))[0], 0.01f);
    }

    @Test
    void aBurstAtAPlaceIsThereAndGoesTheWayItIsTold() {
        for (boolean local : new boolean[]{false, true}) {
            Particles3D p = new Particles3D(new ParticleEffect3D().speed(10f, 10f).spread(0f).lifetime(9f, 9f), 10).setLocal(local);
            Mat4 world = Mat4.compose(new Vec3(5, 5, 5), Quat.fromAxisAngle(Vec3.UP, 1f), Vec3.ONE);
            p.burstAt(new Vec3(1, 2, 3), new Vec3(0, 0, -1), 1);
            p.update(0.1f, world, true);
            p.update(1f, world, true);
            float[] s = p.sphere(world);
            assertEquals(1f, s[0], 0.01f);
            assertEquals(2f, s[1], 0.01f);
            assertEquals(3f - 10f, s[2], 0.01f);
        }
    }

    @Test
    void aHiddenNodeLetsNoneGo() {
        Particles3D p = new Particles3D(plain(), 100).setRate(100f);
        p.update(0.5f, at(0), false);
        assertEquals(0, p.getAlive());
    }

    @Test
    void aCopiedNodeHasParticlesOfItsOwn() {
        Node3D ship = new Node3D("ship").setParticles(new Particles3D(plain(), 10).setRate(7f).setLocal(true));
        Particles3D copy = ship.copy().getParticles();
        assertNotSame(ship.getParticles(), copy);
        assertEquals(7f, copy.getRate());
        assertTrue(copy.isLocal());
    }

    @Test
    void clippingKeepsWhatIsInside() {
        float[][] whole = Decals.clip(new float[][]{{0, 0, 0}, {0.5f, 0, 0}, {0, 0.5f, 0}});
        assertEquals(3, whole.length);
        assertEquals(0, Decals.clip(new float[][]{{3, 0, 0}, {4, 0, 0}, {3, 1, 0}}).length);
        for (float[] p : Decals.clip(new float[][]{{-9, -9, 0}, {9, -9, 0}, {0, 9, 0}})) {
            for (float v : p) assertTrue(Math.abs(v) <= 1.0001f);
        }
    }

    @Test
    void aDecalWrapsACornerAndStaysOnTheSurface() {
        Node3D box = new Node3D("box", Mesh.cube(2), new Material()).setPosition(3, 0, 0).setRotation(Quat.fromAxisAngle(Vec3.UP, 0.4f)).setScale(2f);
        Mat4 world = box.worldMatrix();
        Vec3 corner = world.transformPoint(new Vec3(1, 0, 1)), out = world.transformDirection(new Vec3(1, 0, 1)).normalized();
        Node3D decal = Decals.project(box, corner, out, new Material(Color.RED), 1f, 1f, 1f, 0f);
        assertNotNull(decal);
        assertSame(box, decal.getParent());
        boolean front = false, side = false;
        float[] v = decal.getMesh().vertices();
        for (int i = 0; i < v.length; i += Mesh.FLOATS_PER_VERTEX) {
            boolean onFront = Math.abs(v[i + 2] - 1f) < 1e-4f, onSide = Math.abs(v[i] - 1f) < 1e-4f;
            assertTrue(onFront || onSide, "a corner of the decal is off the box");
            front |= onFront && !onSide;
            side |= onSide && !onFront;
            assertTrue(v[i + 6] > -1e-3f && v[i + 6] < 1.001f && v[i + 7] > -1e-3f && v[i + 7] < 1.001f);
        }
        assertTrue(front && side, "it lies on both sides of the corner");
    }

    @Test
    void aDecalIsTheRightWayUpAndNotMirrored() {
        Node3D wall = new Node3D("box", Mesh.cube(4), new Material());
        Node3D decal = Decals.project(wall, new Vec3(0, 0, 2), Vec3.Z, new Material(), 2f, 1f, 0.1f, 0f);
        float[] v = decal.getMesh().vertices();
        Bounds b = decal.getMesh().bounds();
        assertEquals(2f, b.max().x() - b.min().x(), 1e-4f);
        assertEquals(1f, b.max().y() - b.min().y(), 1e-4f);
        for (int i = 0; i < v.length; i += Mesh.FLOATS_PER_VERTEX) {
            assertEquals((v[i] + 1f) / 2f, v[i + 6], 1e-4f, "u runs to the right, seen from the front");
            assertEquals(0.5f - v[i + 1], v[i + 7], 1e-4f, "v runs down");
        }
    }

    @Test
    void aDecalWithNothingUnderItIsNone() {
        Node3D box = new Node3D("box", Mesh.cube(1), new Material());
        assertNull(Decals.project(box, new Vec3(9, 9, 9), Vec3.UP, new Material(), 1f, 1f, 1f, 0f));
        assertNull(Decals.project(new Node3D("empty"), Vec3.ZERO, Vec3.UP, new Material(), 1f, 1f, 1f, 0f));
    }

    @Test
    void aDecalLandsOnTheInstanceThatWasHit() {
        Instances copies = new Instances();
        copies.add(Mat4.identity());
        copies.add(at(10));
        Node3D rocks = new Node3D("rocks", Mesh.cube(1), new Material()).setInstances(copies);
        Scene3D scene = new Scene3D();
        scene.add(rocks);
        scene.camera().lookAt(new Vec3(10, 0, 5), new Vec3(10, 0, 0));
        Hit hit = scene.pick(50, 50, 100, 100);
        assertEquals(1, hit.instance());
        Node3D decal = new Decals(5).add(hit, new Material(), 0.2f);
        assertEquals(10f, decal.getMesh().bounds().center().x(), 0.05f);
    }

    @Test
    void aShaderSaysWhatItReads() {
        assertTrue(MaterialShader.surface("a", "s.color = backdrop(vec2(0.0));").usesBackdrop());
        assertFalse(MaterialShader.surface("a", "// backdrop(\n/* sceneDistance() */ s.alpha = 1.0;").readsScene());
        assertTrue(new Material().setShader(MaterialShader.surface("a", "s.alpha = sceneDistance();")).drawsBlended());
        assertThrows(IllegalArgumentException.class, () -> MaterialShader.surface("not a name", ""));
        assertThrows(IllegalArgumentException.class, () -> new Material().setShaderParam(8, 0, 0, 0, 0));
        assertArrayEquals(new float[]{1, 2, 3, 4}, new Material().setShaderParam(7, 1, 2, 3, 4).getShaderParam(7));
    }
}
