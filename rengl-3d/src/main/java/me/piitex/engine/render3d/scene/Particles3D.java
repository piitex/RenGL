package me.piitex.engine.render3d.scene;

import me.piitex.engine.render3d.math.Mat4;
import me.piitex.engine.render3d.math.Vec3;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Particles in a {@link Scene3D}, let go by a node: put one on it with {@link Node3D#setParticles}. It lets go of particles steadily
 * ({@link #setRate}), many at once ({@link #burst}), or anywhere you point ({@link #burstAt}), and moves them once a frame.
 * <p>
 * Particles stay in the world where they were let go, so a moving ship leaves a trail; {@link #setLocal} keeps them with the
 * node. They are drawn with the see-through surfaces, each system in one call, sorted far to near as a whole among the others
 * and one by one within the system. They cast no shadow and nothing bounces off them.
 * <p>
 * Like the rest of a scene, use it from the render thread.
 */
public final class Particles3D {
    /** Set once there is one, so scenes in a program without particles skip looking for them. */
    private static volatile boolean any;
    /** Floats of a particle: position, velocity, age, lifetime, size, rotation, spin, first frame. */
    private static final int STRIDE = 12;
    /** Bytes of a particle in the vertex buffer. */
    static final int RECORD_BYTES = 80;

    private record Burst(Vec3 at, Vec3 direction, int count) {
    }

    private final ParticleEffect3D effect;
    private final int capacity;
    private final SplittableRandom random = new SplittableRandom();
    private final List<Burst> bursts = new ArrayList<>();
    private float[] data = new float[STRIDE * 64];
    private int alive;
    private float rate, owed;
    private boolean emitting = true, local;
    private Vec3 direction = Vec3.UP;
    private Vec3 lastPosition;
    private float minX, minY, minZ, maxX, maxY, maxZ;

    /**
     * @param capacity the most particles alive at once; past it no new ones appear until some have died
     */
    public Particles3D(ParticleEffect3D effect, int capacity) {
        this.effect = java.util.Objects.requireNonNull(effect, "effect");
        this.capacity = Math.max(1, capacity);
        any = true;
    }

    static boolean any() {
        return any;
    }

    public ParticleEffect3D getEffect() {
        return effect;
    }

    public int getCapacity() {
        return capacity;
    }

    public float getRate() {
        return rate;
    }

    /**
     * Lets go of this many particles a second for as long as it is {@linkplain #setEmitting emitting}; 0 (the default) for only
     * bursts. They are spread along the way the node went since the last frame, so a fast one leaves no gaps.
     */
    public Particles3D setRate(float perSecond) {
        rate = Math.max(0f, perSecond);
        return this;
    }

    public boolean isEmitting() {
        return emitting;
    }

    /**
     * Whether the steady flow is on (it is by default). Turned off, the particles there are live on.
     */
    public Particles3D setEmitting(boolean emitting) {
        this.emitting = emitting;
        return this;
    }

    public Vec3 getDirection() {
        return direction;
    }

    /**
     * The way particles are sent, in the node's own space, so it turns with it: up (+y) by default. How far off it they fly is
     * the effect's {@link ParticleEffect3D#spread spread}.
     */
    public Particles3D setDirection(Vec3 direction) {
        this.direction = direction.normalized();
        return this;
    }

    public boolean isLocal() {
        return local;
    }

    /**
     * Keeps the particles in the node's own space, so they move and turn with it, like the flame of an engine; off by default.
     * Speeds and gravity are then in that space too, and the ones alive are dropped.
     */
    public Particles3D setLocal(boolean local) {
        if (this.local != local) alive = 0;
        this.local = local;
        return this;
    }

    /**
     * Lets go of this many particles at once, where the node is.
     */
    public Particles3D burst(int count) {
        return burstAt(null, null, count);
    }

    /**
     * Lets go of particles at a place in the world, whatever the node's own: one system can make the sparks of every shot
     * that lands.
     *
     * @param point     where, in the scene; null for the node's place
     * @param direction which way, in the scene, such as the surface's normal; null for the system's own direction
     */
    public Particles3D burstAt(Vec3 point, Vec3 direction, int count) {
        if (count > 0) bursts.add(new Burst(point, direction == null ? null : direction.normalized(), count));
        return this;
    }

    /**
     * How many particles are alive.
     */
    public int getAlive() {
        return alive;
    }

    /**
     * Removes every particle, and the bursts still to come.
     */
    public void clear() {
        alive = 0;
        owed = 0f;
        bursts.clear();
    }

    /** Another system with the same settings and no particles yet, for a copied node. */
    Particles3D fresh() {
        Particles3D p = new Particles3D(effect, capacity);
        p.rate = rate;
        p.emitting = emitting;
        p.local = local;
        p.direction = direction;
        return p;
    }

    /** Whether there is anything to move or draw in the frames to come. */
    boolean active() {
        return alive > 0 || !bursts.isEmpty() || (emitting && rate > 0f);
    }

    /**
     * Moves the particles on by {@code delta} seconds and lets new ones go.
     *
     * @param visible whether the node is shown; a hidden one's particles age but no new ones appear
     */
    void update(float delta, Mat4 world, boolean visible) {
        Vec3 here = world.transformPoint(Vec3.ZERO);
        Vec3 before = lastPosition == null ? here : lastPosition;
        lastPosition = here;
        float slow = (float) Math.exp(-effect.drag * delta);
        for (int i = 0; i < alive; ) {
            int o = i * STRIDE;
            data[o + 6] += delta;
            if (data[o + 6] >= data[o + 7]) {
                alive--;
                System.arraycopy(data, alive * STRIDE, data, o, STRIDE);
                continue;
            }
            step(o, delta, slow);
            i++;
        }
        if (visible) {
            Vec3 velocity = delta > 0f ? here.sub(before).mul(effect.inherit / delta) : Vec3.ZERO;
            Mat4 inverse = local ? world.inverse() : null;
            Vec3 ahead = local ? direction : world.transformDirection(direction).normalized();
            for (Burst b : bursts) {
                Vec3 at = b.at == null ? (local ? Vec3.ZERO : here) : inverse != null ? inverse.transformPoint(b.at) : b.at;
                Vec3 way = b.direction == null ? ahead : inverse != null ? inverse.transformDirection(b.direction).normalized() : b.direction;
                Vec3 carried = b.at == null && !local ? velocity : Vec3.ZERO;
                for (int i = 0; i < b.count && alive < capacity; i++) spawn(at, way, carried, 0f);
            }
            bursts.clear();
            if (emitting && rate > 0f && delta > 0f) {
                // A particle is due every 1/rate seconds; each starts where the node was at its moment and is that much older.
                float first = (1f - owed) / rate;
                owed += rate * delta;
                int due = (int) owed;
                owed -= due;
                for (int i = 0; i < due && alive < capacity; i++) {
                    float moment = Math.clamp(first + i / rate, 0f, delta);
                    spawn(local ? Vec3.ZERO : before.lerp(here, moment / delta), ahead, local ? Vec3.ZERO : velocity, delta - moment);
                }
            }
        }
        measure();
    }

    private void step(int o, float delta, float slow) {
        data[o + 3] = (data[o + 3] + effect.gravity.x() * delta) * slow;
        data[o + 4] = (data[o + 4] + effect.gravity.y() * delta) * slow;
        data[o + 5] = (data[o + 5] + effect.gravity.z() * delta) * slow;
        data[o] += data[o + 3] * delta;
        data[o + 1] += data[o + 4] * delta;
        data[o + 2] += data[o + 5] * delta;
        data[o + 9] += data[o + 10] * delta;
    }

    private float between(float min, float max) {
        return min + (max - min) * (float) random.nextDouble();
    }

    private void spawn(Vec3 at, Vec3 way, Vec3 carried, float age) {
        ParticleEffect3D e = effect;
        float lifetime = between(e.lifetimeMin, e.lifetimeMax);
        if (age >= lifetime) return;
        if ((alive + 1) * STRIDE > data.length) data = Arrays.copyOf(data, Math.min(capacity * STRIDE, data.length * 2));
        // Even over the cap of a ball that the spread leaves: the cosine is what is spread evenly.
        float cos = between((float) Math.cos(Math.toRadians(e.spread)), 1f), sin = (float) Math.sqrt(Math.max(0f, 1f - cos * cos));
        float turn = between(0f, (float) (2 * Math.PI));
        Vec3 side = way.cross(Math.abs(way.y()) < 0.9f ? Vec3.UP : Vec3.X).normalized(), other = way.cross(side);
        Vec3 velocity = way.mul(cos).add(side.mul(sin * (float) Math.cos(turn))).add(other.mul(sin * (float) Math.sin(turn)))
                .mul(between(e.speedMin, e.speedMax)).add(carried);
        if (e.spawnRadius > 0f) {
            float z = between(-1f, 1f), ring = (float) Math.sqrt(1f - z * z), angle = between(0f, (float) (2 * Math.PI));
            float r = e.spawnRadius * (float) Math.cbrt(random.nextDouble());
            at = at.add(new Vec3(ring * (float) Math.cos(angle) * r, ring * (float) Math.sin(angle) * r, z * r));
        }
        int o = alive++ * STRIDE;
        data[o] = at.x();
        data[o + 1] = at.y();
        data[o + 2] = at.z();
        data[o + 3] = velocity.x();
        data[o + 4] = velocity.y();
        data[o + 5] = velocity.z();
        data[o + 6] = age;
        data[o + 7] = lifetime;
        data[o + 8] = between(e.sizeMin, e.sizeMax);
        data[o + 9] = (float) Math.toRadians(between(e.rotationMin, e.rotationMax));
        data[o + 10] = (float) Math.toRadians(between(e.spinMin, e.spinMax));
        data[o + 11] = e.framesPerSecond > 0f ? random.nextInt(e.frames) : 0f;
        if (age > 0f) step(o, age, (float) Math.exp(-e.drag * age));
    }

    /** The box around the particles, each with its size and streak. */
    private void measure() {
        minX = minY = minZ = Float.MAX_VALUE;
        maxX = maxY = maxZ = -Float.MAX_VALUE;
        float grown = 0.75f * Math.max(1f, effect.endScale); // half a turned square's diagonal is 0.71 of its side
        for (int i = 0; i < alive; i++) {
            int o = i * STRIDE;
            float r = data[o + 8] * grown;
            if (effect.stretch > 0f) r += effect.stretch * (float) Math.sqrt(data[o + 3] * data[o + 3] + data[o + 4] * data[o + 4] + data[o + 5] * data[o + 5]);
            minX = Math.min(minX, data[o] - r);
            minY = Math.min(minY, data[o + 1] - r);
            minZ = Math.min(minZ, data[o + 2] - r);
            maxX = Math.max(maxX, data[o] + r);
            maxY = Math.max(maxY, data[o + 1] + r);
            maxZ = Math.max(maxZ, data[o + 2] + r);
        }
    }

    /**
     * A sphere {@code {x, y, z, radius}} in the scene around the particles alive.
     */
    float[] sphere(Mat4 world) {
        Vec3 middle = new Vec3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f);
        float dx = maxX - minX, dy = maxY - minY, dz = maxZ - minZ;
        float radius = 0.5f * (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (local) {
            middle = world.transformPoint(middle);
            radius *= scale(world);
        }
        return new float[]{middle.x(), middle.y(), middle.z(), radius};
    }

    private static float scale(Mat4 world) {
        return Math.max(world.transformDirection(Vec3.X).length(), Math.max(world.transformDirection(Vec3.UP).length(), world.transformDirection(Vec3.Z).length()));
    }

    /**
     * Writes a record of {@link #RECORD_BYTES} for each particle alive, far to near unless their light is added (which is the
     * same in any order).
     */
    void write(ByteBuffer out, Mat4 world, Vec3 eye) {
        ParticleEffect3D e = effect;
        float scale = local ? scale(world) : 1f;
        float[] m = local ? world.toArray() : null;
        long[] order = null;
        if (!e.additive) {
            Vec3 from = local ? world.inverse().transformPoint(eye) : eye;
            order = new long[alive];
            for (int i = 0; i < alive; i++) {
                int o = i * STRIDE;
                float x = data[o] - from.x(), y = data[o + 1] - from.y(), z = data[o + 2] - from.z();
                order[i] = (long) Float.floatToIntBits(x * x + y * y + z * z) << 32 | i;
            }
            Arrays.sort(order);
        }
        int stops = e.colors.length / 4;
        for (int k = 0; k < alive; k++) {
            int o = (order == null ? k : (int) order[alive - 1 - k]) * STRIDE;
            float t = Math.min(1f, data[o + 6] / data[o + 7]);
            float x = data[o], y = data[o + 1], z = data[o + 2], vx = data[o + 3], vy = data[o + 4], vz = data[o + 5];
            if (m != null) {
                float wx = m[0] * x + m[4] * y + m[8] * z + m[12], wy = m[1] * x + m[5] * y + m[9] * z + m[13], wz = m[2] * x + m[6] * y + m[10] * z + m[14];
                float ux = m[0] * vx + m[4] * vy + m[8] * vz, uy = m[1] * vx + m[5] * vy + m[9] * vz, uz = m[2] * vx + m[6] * vy + m[10] * vz;
                x = wx;
                y = wy;
                z = wz;
                vx = ux;
                vy = uy;
                vz = uz;
            }
            out.putFloat(x).putFloat(y).putFloat(z).putFloat(data[o + 8] * scale * (1f + (e.endScale - 1f) * t));

            float at = t * (stops - 1);
            int a = Math.min((int) at, stops - 1) * 4, b = Math.min((int) at + 1, stops - 1) * 4;
            float f = at - (int) at, light = e.brightnessStart + (e.brightnessEnd - e.brightnessStart) * t;
            float fade = Math.min(e.fadeIn <= 0f ? 1f : Math.min(1f, t / e.fadeIn), e.fadeOut <= 0f ? 1f : Math.min(1f, (1f - t) / e.fadeOut));
            for (int c = 0; c < 3; c++) out.putFloat((e.colors[a + c] + (e.colors[b + c] - e.colors[a + c]) * f) * light);
            out.putFloat((e.colors[a + 3] + (e.colors[b + 3] - e.colors[a + 3]) * f) * fade);

            float frame = e.framesPerSecond > 0f ? (data[o + 11] + data[o + 6] * e.framesPerSecond) % e.frames : t * (e.frames - 1);
            int shown = Math.min((int) frame, e.frames - 1);
            int next = e.framesPerSecond > 0f ? (shown + 1) % e.frames : Math.min(shown + 1, e.frames - 1);
            out.putFloat(data[o + 9]).putFloat(shown).putFloat(next).putFloat(frame - shown);
            out.putFloat(vx * e.stretch).putFloat(vy * e.stretch).putFloat(vz * e.stretch).putFloat(e.additive ? 1f : 0f);
            out.putFloat(e.columns).putFloat(e.rows).putFloat(e.softness).putFloat(0f);
        }
    }
}
