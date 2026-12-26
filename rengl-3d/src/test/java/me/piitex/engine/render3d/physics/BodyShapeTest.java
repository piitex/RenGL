package me.piitex.engine.render3d.physics;

import me.piitex.engine.render3d.math.Quat;
import me.piitex.engine.render3d.math.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class BodyShapeTest {
    private static final Quat TILT = Quat.fromAxisAngle(Vec3.X, (float) Math.toRadians(40));

    private static Vec3 scaledHalf(Quat rotation, Vec3 scale) {
        BodyShape scaled = new BodyShape(new BoxShape(1f, 1f, 1f), Vec3.ZERO, rotation).scaled(scale);
        return ((BoxShape) scaled.shape()).halfExtents();
    }

    private static void assertVec(Vec3 expected, Vec3 actual) {
        assertEquals(expected.x(), actual.x(), 1e-5f, "x of " + actual);
        assertEquals(expected.y(), actual.y(), 1e-5f, "y of " + actual);
        assertEquals(expected.z(), actual.z(), 1e-5f, "z of " + actual);
    }

    @Test
    void tiltedShapeKeepsItsSizeAtNormalScale() {
        assertVec(Vec3.ONE, scaledHalf(TILT, Vec3.ONE));
        assertVec(Vec3.ONE, scaledHalf(Quat.fromEuler(0.7f, 1.1f, -0.4f), Vec3.ONE));
    }

    @Test
    void tiltedHullIsNotRebuiltAtNormalScale() {
        ConvexHullShape hull = ConvexHullShape.of(new Vec3(0, 0, 0), new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1));
        for (int degrees = 0; degrees < 360; degrees += 7) {
            Quat turn = Quat.fromEuler((float) Math.toRadians(degrees), 1.1f, -0.4f);
            assertSame(hull, new BodyShape(hull, Vec3.ZERO, turn).scaled(Vec3.ONE).shape(), "turned " + degrees);
        }
    }

    @Test
    void evenScaleGrowsATiltedShapeEvenly() {
        assertVec(new Vec3(3f, 3f, 3f), scaledHalf(TILT, new Vec3(3f, 3f, 3f)));
        assertVec(new Vec3(3f, 3f, 3f), scaledHalf(TILT, new Vec3(-3f, -3f, -3f)));
    }

    @Test
    void quarterTurnSwapsTheStretchedAxes() {
        Quat quarter = Quat.fromAxisAngle(Vec3.X, (float) Math.toRadians(90));
        assertVec(new Vec3(2f, 5f, 3f), scaledHalf(quarter, new Vec3(2f, 3f, 5f)));
    }

    @Test
    void unevenScaleStretchesEachAxisAlongItsOwnDirection() {
        // The box's Y axis points along (0, cos 40, sin 40), so doubling Y makes it sqrt((2 cos 40)^2 + sin 40^2) long.
        double cos = Math.cos(Math.toRadians(40)), sin = Math.sin(Math.toRadians(40));
        Vec3 expected = new Vec3(1f, (float) Math.hypot(2 * cos, sin), (float) Math.hypot(2 * sin, cos));
        assertVec(expected, scaledHalf(TILT, new Vec3(1f, 2f, 1f)));
    }
}
