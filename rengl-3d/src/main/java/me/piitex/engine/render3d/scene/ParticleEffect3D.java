package me.piitex.engine.render3d.scene;

import me.piitex.engine.render3d.math.Vec3;
import me.piitex.engine.ui.color.Color;

/**
 * A recipe for particles in a {@link Scene3D}: how fast they fly, how long they live, what they look like as they age. One
 * effect can be shared by any number of {@link Particles3D}. A particle is a picture that always faces the camera; it is not lit
 * by the scene, so it has the colour given here, times its {@link #brightness}.
 * <pre>{@code
 * ParticleEffect3D explosion = new ParticleEffect3D().texture(sheet).sheet(8, 8)
 *         .speed(2, 6).lifetime(0.6f, 1.1f).size(0.8f, 1.4f).endScale(2.5f).drag(2f)
 *         .color(Color.WHITE, new Color(1f, 0.5f, 0.1f, 1f), new Color(0.1f, 0.1f, 0.1f, 1f)).brightness(8f, 0.5f).softness(0.5f);
 * }</pre>
 */
public final class ParticleEffect3D {
    TextureData texture;
    int columns = 1, rows = 1, frames = 1;
    float framesPerSecond;
    float speedMin = 1f, speedMax = 1f, spread = 180f;
    float lifetimeMin = 1f, lifetimeMax = 1f;
    float sizeMin = 0.2f, sizeMax = 0.2f, endScale = 1f;
    float rotationMin, rotationMax = 360f, spinMin, spinMax;
    float drag, stretch, softness = 0.25f, spawnRadius, inherit;
    float fadeIn = 0.05f, fadeOut = 0.5f;
    Vec3 gravity = Vec3.ZERO;
    boolean additive;
    /** Linear red, green and blue, and alpha, of each colour of the gradient. */
    float[] colors = {1f, 1f, 1f, 1f};
    float brightnessStart = 1f, brightnessEnd = 1f;

    /**
     * The picture of a particle, or a sheet of them ({@link #sheet}). Its alpha is its shape. Without one a particle is a
     * soft round dot.
     */
    public ParticleEffect3D texture(TextureData texture) {
        this.texture = texture;
        return this;
    }

    /**
     * The texture is an animation: a grid of frames read left to right, top to bottom. Each particle plays it once over its
     * life, one frame melting into the next; see {@link #framesPerSecond} for another pace.
     */
    public ParticleEffect3D sheet(int columns, int rows) {
        return sheet(columns, rows, columns * rows);
    }

    /**
     * The same, for a grid whose last cells are empty.
     *
     * @param frames how many cells have a frame
     */
    public ParticleEffect3D sheet(int columns, int rows, int frames) {
        if (columns < 1 || rows < 1 || frames < 1 || frames > columns * rows) throw new IllegalArgumentException("A sheet of " + columns + " by " + rows + " has no " + frames + " frames");
        this.columns = columns;
        this.rows = rows;
        this.frames = frames;
        return this;
    }

    /**
     * Plays the {@link #sheet} at this pace, over and over, starting each particle at a frame of its own; 0 (the default)
     * plays it once over the particle's life.
     */
    public ParticleEffect3D framesPerSecond(float framesPerSecond) {
        this.framesPerSecond = Math.max(0f, framesPerSecond);
        return this;
    }

    /**
     * How fast a particle starts, in world units a second.
     */
    public ParticleEffect3D speed(float min, float max) {
        speedMin = min;
        speedMax = max;
        return this;
    }

    /**
     * How far off the direction it is sent in a particle may fly, in degrees: 0 is a straight jet, 15 an engine's exhaust, 90 a
     * half ball, 180 (the default) every way.
     */
    public ParticleEffect3D spread(float degrees) {
        spread = Math.clamp(degrees, 0f, 180f);
        return this;
    }

    /**
     * How long a particle lives, in seconds.
     */
    public ParticleEffect3D lifetime(float min, float max) {
        lifetimeMin = Math.max(0.001f, min);
        lifetimeMax = Math.max(lifetimeMin, max);
        return this;
    }

    /**
     * How wide a particle starts, in world units.
     */
    public ParticleEffect3D size(float min, float max) {
        sizeMin = min;
        sizeMax = max;
        return this;
    }

    /**
     * The size at the end of the particle's life as a multiple of the one at the start: 3 for smoke that spreads, 0 for a
     * spark that burns up.
     */
    public ParticleEffect3D endScale(float endScale) {
        this.endScale = Math.max(0f, endScale);
        return this;
    }

    /**
     * How quickly particles slow down: the share of the speed lost each second, roughly (0, none, by default, which is right for
     * space).
     */
    public ParticleEffect3D drag(float drag) {
        this.drag = Math.max(0f, drag);
        return this;
    }

    /**
     * A steady pull, in world units per second squared: (0, -9.8, 0) for falling sparks, (0, 1, 0) for rising smoke.
     */
    public ParticleEffect3D gravity(float x, float y, float z) {
        gravity = new Vec3(x, y, z);
        return this;
    }

    /**
     * The angle a particle starts turned to, in degrees; anywhere from 0 to 360 by default.
     */
    public ParticleEffect3D rotation(float minDegrees, float maxDegrees) {
        rotationMin = minDegrees;
        rotationMax = maxDegrees;
        return this;
    }

    /**
     * How fast a particle turns, in degrees a second.
     */
    public ParticleEffect3D spin(float minDegreesPerSecond, float maxDegreesPerSecond) {
        spinMin = minDegreesPerSecond;
        spinMax = maxDegreesPerSecond;
        return this;
    }

    /**
     * The colours a particle goes through over its life, evenly spaced, multiplied with the texture: one for a steady colour,
     * white, orange and dark grey for a fireball.
     */
    public ParticleEffect3D color(Color... stops) {
        if (stops.length == 0) throw new IllegalArgumentException("A particle needs a colour");
        float[] linear = new float[stops.length * 4];
        for (int i = 0; i < stops.length; i++) {
            linear[i * 4] = (float) Math.pow(Math.max(0f, stops[i].getR()), 2.2);
            linear[i * 4 + 1] = (float) Math.pow(Math.max(0f, stops[i].getG()), 2.2);
            linear[i * 4 + 2] = (float) Math.pow(Math.max(0f, stops[i].getB()), 2.2);
            linear[i * 4 + 3] = stops[i].getA();
        }
        colors = linear;
        return this;
    }

    /**
     * How much light a particle gives, as a multiple of its colour, at the start and at the end of its life (1 by default).
     * Above 1 it is brighter than white, which is what {@link Scene3D#setBloom bloom} makes glow.
     */
    public ParticleEffect3D brightness(float start, float end) {
        brightnessStart = Math.max(0f, start);
        brightnessEnd = Math.max(0f, end);
        return this;
    }

    /**
     * The share of its life a particle takes to appear, and to vanish at the end: 0.05 and 0.5 by default.
     */
    public ParticleEffect3D fade(float in, float out) {
        fadeIn = Math.clamp(in, 0f, 1f);
        fadeOut = Math.clamp(out, 0f, 1f);
        return this;
    }

    /**
     * Adds the particles' light to what is behind them, for fire, sparks and exhaust, in place of covering it (the default),
     * for smoke.
     */
    public ParticleEffect3D additive(boolean additive) {
        this.additive = additive;
        return this;
    }

    /**
     * How far in front of a solid surface a particle starts to fade, in world units (0.25 by default), so smoke has no hard line
     * where it cuts into a floor or a hull. About half the particle's size looks right. It costs a pass over the scene's solid
     * objects to know where they are, shared by every effect that needs it; 0 turns it off.
     */
    public ParticleEffect3D softness(float distance) {
        softness = Math.max(0f, distance);
        return this;
    }

    /**
     * Draws a particle out along its flight into a streak, as long as the way it goes in this many seconds (0, off, by
     * default): 0.05 for sparks. A streak points where it flies, so rotation and spin do nothing.
     */
    public ParticleEffect3D stretch(float seconds) {
        stretch = Math.max(0f, seconds);
        return this;
    }

    /**
     * How far from the emitter's place a particle may start, in world units: anywhere in a ball of this radius.
     */
    public ParticleEffect3D spawnRadius(float radius) {
        spawnRadius = Math.max(0f, radius);
        return this;
    }

    /**
     * How much of the emitter's own speed its particles start with: 0 (the default) leaves them where they were let go, 1 has
     * them carry on with the ship.
     */
    public ParticleEffect3D inheritVelocity(float share) {
        inherit = share;
        return this;
    }

    public TextureData getTexture() {
        return texture;
    }

    public boolean isAdditive() {
        return additive;
    }

    public float getSoftness() {
        return softness;
    }
}
