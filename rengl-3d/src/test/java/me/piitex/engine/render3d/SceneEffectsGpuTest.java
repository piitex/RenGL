package me.piitex.engine.render3d;

import me.piitex.engine.RenderAPI;
import me.piitex.engine.render3d.math.Vec3;
import me.piitex.engine.render3d.scene.*;
import me.piitex.engine.ui.color.Color;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.lwjgl.system.MemoryUtil;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The effects a scene can add to its objects and its picture, on a real GPU, on Vulkan and OpenGL: material shaders, particles,
 * decals, the lens flare, motion blur and light in the air. Each check
 * draws the scene again with something changed and compares pixels. Skips where there is no GPU.
 */
class SceneEffectsGpuTest {
    private static final int VIEW = 128;

    private record Scenario(String name, Scene3D scene, int samples, Check check) {
    }

    private interface Check {
        void run(Shot shot, Scene3D scene, GpuHarness.Recorder r);
    }

    /** Draws the scene and reads the picture back. */
    private interface Shot {
        Picture take(float delta);

        default Picture take() {
            return take(1f / 60f);
        }
    }

    /** A picture, asked by place in a square of {@code VIEW} points. */
    private record Picture(int width, int height, byte[] rgba) {
        int[] at(int x, int y) {
            int i = (Math.min(height - 1, y * height / VIEW) * width + Math.min(width - 1, x * width / VIEW)) * 4;
            return new int[]{rgba[i] & 255, rgba[i + 1] & 255, rgba[i + 2] & 255};
        }

        int sum(int x, int y) {
            int[] c = at(x, y);
            return c[0] + c[1] + c[2];
        }

        /** The average brightness, 0 to 255, of a block of points. */
        double mean(int x0, int y0, int x1, int y1) {
            long total = 0;
            int n = 0;
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++, n++) total += sum(x, y);
            return total / 3.0 / n;
        }

        String text(int x, int y) {
            int[] c = at(x, y);
            return "(" + x + ", " + y + ") is " + c[0] + ", " + c[1] + ", " + c[2];
        }
    }

    private static Picture read(RenderTarget target) {
        ByteBuffer data = target.readPixels();
        try {
            byte[] bytes = new byte[target.width() * target.height() * 4];
            data.get(0, bytes);
            return new Picture(target.width(), target.height(), bytes);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static boolean near(int[] c, int r, int g, int b, int tolerance) {
        return Math.abs(c[0] - r) <= tolerance && Math.abs(c[1] - g) <= tolerance && Math.abs(c[2] - b) <= tolerance;
    }

    private static Color rgb(float r, float g, float b) {
        return new Color(r, g, b, 1f);
    }

    /** A scene with no lights and a black background, looked at from +z. */
    private static Scene3D dark() {
        Scene3D scene = new Scene3D().setBackground(Color.BLACK);
        scene.lights().clear();
        scene.camera().lookAt(new Vec3(0, 0, 4), new Vec3(0, 0, 0)).setFovYDegrees(60);
        return scene;
    }

    /** Adds the node to the scene and hands it back. */
    private static Node3D put(Scene3D scene, Node3D node) {
        scene.add(node);
        return node;
    }

    private static Mesh quad(float x0, float y0, float x1, float y1) {
        return new Mesh(new float[]{x0, y0, 0, x1, y0, 0, x1, y1, 0, x0, y1, 0}, new float[]{0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1},
                new float[]{0, 1, 1, 1, 1, 0, 0, 0}, new int[]{0, 1, 2, 0, 2, 3});
    }

    private static Scenario shaderColour() {
        Scene3D scene = dark();
        Material left = new Material(rgb(0f, 0f, 1f)).setUnlit(true)
                .setShader(MaterialShader.surface("paint", "s.color = param[0].rgb; if (localPos.y > 0.0) s.color = vec3(uv, 0.0);"))
                .setShaderParam(0, 1f, 0f, 0f, 0f);
        Material right = new Material(rgb(0f, 0f, 1f)).setUnlit(true);
        scene.add(new Node3D("left", quad(-2, -2, 0, 2), left));
        scene.add(new Node3D("right", quad(0, -2, 2, 2), right));
        return new Scenario("shader colour", scene, 1, (shot, s, r) -> {
            r.guard("shader: a material's code paints its own object only", () -> {
                Picture p = shot.take();
                r.check("shader: a material's code paints its own object only", near(p.at(40, 90), 255, 0, 0, 3) && near(p.at(90, 90), 0, 0, 255, 3),
                        p.text(40, 90) + "; " + p.text(90, 90));
            });
            r.guard("shader: a changed value shows in the next frame", () -> {
                left.setShaderParam(0, 0f, 1f, 0f, 0f);
                Picture p = shot.take();
                r.check("shader: a changed value shows in the next frame", near(p.at(40, 90), 0, 255, 0, 3), p.text(40, 90));
            });
            r.guard("shader: it knows the place on the mesh and its coordinates", () -> {
                Picture p = shot.take();
                int[] a = p.at(20, 40), b = p.at(55, 40);
                r.check("shader: it knows the place on the mesh and its coordinates", b[0] > a[0] + 40 && a[2] < 4, p.text(20, 40) + "; " + p.text(55, 40));
            });
            r.guard("shader: a broken one leaves the plain material", () -> {
                left.setShader(MaterialShader.surface("broken", "s.color = nonsense;"));
                Picture p = shot.take();
                r.check("shader: a broken one leaves the plain material", near(p.at(40, 90), 0, 0, 255, 3), p.text(40, 90));
            });
        });
    }

    private static Scenario shaderSurface(int samples) {
        Scene3D scene = dark();
        scene.setAmbient(Color.BLACK, 0f);
        scene.lights().add(Light.directional(new Vec3(0, 0, -1), Color.WHITE, 1f));
        Material material = new Material(rgb(0.5f, 0.5f, 0.5f)).setRoughness(1f);
        scene.add(new Node3D("wall", quad(-3, -3, 3, 3), material));
        String tag = " (" + samples + " samples)";
        return new Scenario("shader surface" + tag, scene, samples, (shot, s, r) -> {
            int lit = shot.take().sum(64, 64);
            r.guard("shader: the surface is still lit" + tag, () -> {
                material.setShader(MaterialShader.surface("nothing", "")); // changes nothing
                int same = shot.take().sum(64, 64);
                r.check("shader: the surface is still lit" + tag, lit > 200 && Math.abs(same - lit) <= 6, "plain " + lit + ", with an empty shader " + same);
            });
            r.guard("shader: turning the normal away darkens it" + tag, () -> {
                material.setShader(MaterialShader.surface("tilt", "s.normal = normalize(vec3(1.0, 0.0, 0.15));"));
                int tilted = shot.take().sum(64, 64);
                r.check("shader: turning the normal away darkens it" + tag, tilted < lit * 0.7, "lit " + lit + ", tilted " + tilted);
            });
            r.guard("shader: it can give off light" + tag, () -> {
                material.setShader(MaterialShader.surface("glow", "s.emissive = vec3(0.0, 1.0, 0.0);"));
                int[] c = shot.take().at(64, 64);
                r.check("shader: it can give off light" + tag, c[1] > 250 && c[0] < 200, c[0] + ", " + c[1] + ", " + c[2]);
            });
            r.guard("shader: it can cut holes" + tag, () -> {
                material.setAlphaCutoff(0.5f).setShader(MaterialShader.surface("holes", "s.alpha = localPos.x < 0.0 ? 0.0 : 1.0;"));
                Picture p = shot.take();
                material.setAlphaCutoff(0f);
                r.check("shader: it can cut holes" + tag, p.sum(30, 64) == 0 && p.sum(100, 64) > 200, p.text(30, 64) + "; " + p.text(100, 64));
            });
        });
    }

    private static Scenario shaderBackdrop(int samples) {
        Scene3D scene = dark();
        scene.setExposure(1.5f);
        // Red on the left, green on the right, seen through a pane that covers the middle.
        scene.add(new Node3D("red", quad(-6, -6, 0, 6), new Material(rgb(0.6f, 0f, 0f)).setUnlit(true)));
        scene.add(new Node3D("green", quad(0, -6, 6, 6), new Material(rgb(0f, 0.6f, 0f)).setUnlit(true)));
        Material pane = new Material(Color.WHITE).setUnlit(true).setShader(MaterialShader.surface("lens", "s.color = backdrop(param[0].xy);"));
        Node3D glass = new Node3D("pane", quad(-1, -1, 1, 1), pane).setPosition(0, 0, 1);
        glass.setVisible(false);
        scene.add(glass);
        String tag = " (" + samples + " samples)";
        return new Scenario("shader backdrop" + tag, scene, samples, (shot, s, r) -> {
            Picture plain = shot.take();
            r.guard("backdrop: with no shift the pane can't be seen" + tag, () -> {
                glass.setVisible(true);
                Picture p = shot.take();
                boolean same = true;
                for (int x : new int[]{10, 50, 60, 70, 80, 120}) same &= near(p.at(x, 64), plain.at(x, 64)[0], plain.at(x, 64)[1], plain.at(x, 64)[2], 4);
                r.check("backdrop: with no shift the pane can't be seen" + tag, same, "before " + plain.text(50, 64) + "; after " + p.text(50, 64));
            });
            r.guard("backdrop: a shift moves what is behind it" + tag, () -> {
                pane.setShaderParam(0, 0.25f, 0f, 0f, 0f);
                Picture p = shot.take();
                r.check("backdrop: a shift moves what is behind it" + tag, p.at(50, 64)[1] > 100 && p.at(50, 64)[0] < 10 && p.at(10, 64)[0] > 100,
                        p.text(50, 64) + "; " + p.text(10, 64));
            });
            r.guard("backdrop: up is up" + tag, () -> {
                Node3D floor = new Node3D("blue", quad(-6, -6, 6, 0), new Material(rgb(0f, 0f, 0.8f)).setUnlit(true)).setPosition(0, 0, 0.1f);
                s.add(floor);
                pane.setShaderParam(0, 0f, 0.25f, 0f, 0f);
                Picture up = shot.take();
                pane.setShaderParam(0, 0f, -0.25f, 0f, 0f);
                Picture down = shot.take();
                s.root().remove(floor);
                r.check("backdrop: up is up" + tag, up.at(50, 75)[2] < 10 && down.at(50, 52)[2] > 100, "just below the middle, looking up: " + up.text(50, 75)
                        + "; just above, looking down: " + down.text(50, 52));
            });
            r.guard("backdrop: something solid in front still hides the pane" + tag, () -> {
                Node3D front = new Node3D("front", quad(-0.3f, -0.3f, 0.3f, 0.3f), new Material(rgb(0f, 0f, 1f)).setUnlit(true)).setPosition(0, 0, 2);
                s.add(front);
                Picture p = shot.take();
                s.root().remove(front);
                r.check("backdrop: something solid in front still hides the pane" + tag, p.at(64, 64)[2] > 200, p.text(64, 64));
            });
        });
    }

    private static Scenario shaderDistance() {
        Scene3D scene = dark();
        scene.add(new Node3D("wall", quad(-1, -6, 1, 6), new Material(rgb(0.2f, 0.2f, 0.2f)).setUnlit(true)));
        // One unit in front of the wall: shows the gap in red, and green where there is nothing behind.
        scene.add(new Node3D("pane", quad(-5, -1, 5, 1), new Material(Color.WHITE).setUnlit(true)
                .setShader(MaterialShader.surface("gap", "float gap = sceneDistance() - surfaceDistance(); s.color = gap > 1000.0 ? vec3(0.0, 1.0, 0.0) : vec3(gap, 0.0, 0.0);")))
                .setPosition(0, 0, 0.5f));
        return new Scenario("shader distance", scene, 1, (shot, s, r) -> {
            for (boolean post : new boolean[]{false, true}) {
                String name = "shader: it knows how far behind it the solid things are" + (post ? ", with effects on" : "");
                r.guard(name, () -> {
                    s.setBloom(post ? 0.0001f : 0f);
                    Picture p = shot.take();
                    int wanted = (int) Math.round(255 * Math.pow(0.5, 1 / 2.2));
                    r.check(name, near(p.at(64, 64), wanted, 0, 0, 6) && near(p.at(5, 64), 0, 255, 0, 3), p.text(64, 64) + "; " + p.text(5, 64) + "; wanted " + wanted);
                });
            }
        });
    }

    /** Particles that sit still, live long and show at once, so a picture of them can be measured. */
    private static ParticleEffect3D still(float size) {
        return new ParticleEffect3D().speed(0f, 0f).lifetime(100f, 100f).size(size, size).rotation(0f, 0f).fade(0f, 0f).softness(0f);
    }

    private static TextureData sheet(int[]... colours) {
        int size = 8;
        byte[] px = new byte[size * colours.length * size * 4];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size * colours.length; x++) {
                int o = (y * size * colours.length + x) * 4;
                for (int c = 0; c < 3; c++) px[o + c] = (byte) colours[x / size][c];
                px[o + 3] = (byte) 255;
            }
        }
        return new TextureData(size * colours.length, size, px);
    }

    private static Scenario particles(int samples) {
        Scene3D scene = dark();
        Node3D emitter = put(scene, new Node3D("emitter"));
        String tag = " (" + samples + " samples)";
        TextureData white = sheet(new int[]{255, 255, 255});
        return new Scenario("particles" + tag, scene, samples, (shot, s, r) -> {
            r.guard("particles: one is a square of its size, facing the camera" + tag, () -> {
                emitter.setParticles(new Particles3D(still(1f).texture(white).color(rgb(1f, 0f, 0f)), 10).burst(1));
                s.camera().lookAt(new Vec3(3, 2, 2), Vec3.ZERO);
                Picture p = shot.take();
                s.camera().lookAt(new Vec3(0, 0, 4), Vec3.ZERO);
                // One unit at a distance of 4.12 is 27 of 128 points.
                r.check("particles: one is a square of its size, facing the camera" + tag, near(p.at(64, 64), 255, 0, 0, 3) && near(p.at(53, 53), 255, 0, 0, 3)
                        && p.sum(46, 64) == 0 && p.sum(64, 82) == 0, p.text(64, 64) + "; " + p.text(53, 53) + "; " + p.text(46, 64) + "; " + p.text(64, 82));
            });
            r.guard("particles: something solid hides them, and they do not hide it" + tag, () -> {
                Node3D wall = put(s, new Node3D("wall", quad(0, -3, 3, 3), new Material(rgb(0f, 0f, 1f)).setUnlit(true)).setPosition(0, 0, 0.5f));
                Picture p = shot.take();
                wall.setPosition(0, 0, -0.5f);
                Picture behind = shot.take();
                s.root().remove(wall);
                r.check("particles: something solid hides them, and they do not hide it" + tag, near(p.at(70, 64), 0, 0, 255, 3) && near(p.at(58, 64), 255, 0, 0, 3)
                        && near(behind.at(70, 64), 255, 0, 0, 3), p.text(70, 64) + "; " + p.text(58, 64) + "; in front: " + behind.text(70, 64));
            });
            r.guard("particles: a sheet plays over the life" + tag, () -> {
                emitter.setParticles(new Particles3D(still(1f).texture(sheet(new int[]{255, 0, 0}, new int[]{0, 255, 0}, new int[]{0, 0, 255})).sheet(3, 1).lifetime(1f, 1f), 10).burst(1));
                Picture first = shot.take(), middle = shot.take(0.5f), last = shot.take(0.49f), after = shot.take(0.1f);
                r.check("particles: a sheet plays over the life" + tag, near(first.at(64, 64), 255, 0, 0, 20) && near(middle.at(64, 64), 0, 255, 0, 40)
                        && last.at(64, 64)[2] > 230 && last.at(64, 64)[1] < 80 && after.sum(64, 64) == 0,
                        first.text(64, 64) + "; " + middle.text(64, 64) + "; " + last.text(64, 64) + "; " + after.text(64, 64));
            });
            r.guard("particles: added light adds up" + tag, () -> {
                ParticleEffect3D dim = still(1f).texture(white).color(rgb(0.5f, 0.5f, 0.5f)).additive(true);
                emitter.setParticles(new Particles3D(dim, 10).burst(1));
                int one = shot.take().sum(64, 64);
                emitter.setParticles(new Particles3D(dim, 10).burst(3));
                int three = shot.take().sum(64, 64);
                r.check("particles: added light adds up" + tag, Math.abs(one - 384) < 12 && three > one + 150, "one " + one + ", three " + three);
            });
            r.guard("particles: they fade where they meet a surface" + tag, () -> {
                // A floor of black under a white puff in the middle: hard at the cut without softness, faded with it.
                Node3D wall = put(s, new Node3D("wall", quad(-3, -3, 3, 3), new Material(Color.BLACK).setUnlit(true)).setPosition(0, 0, -0.25f));
                int[] seen = new int[4];
                for (int i = 0; i < 4; i++) {
                    s.setBloom(i == 3 ? 0.00001f : 0f); // and the same through the effects' own depth picture
                    emitter.setParticles(new Particles3D(still(1f).texture(white).softness(i == 0 ? 0f : i == 1 ? 0.25f : 1f), 10).burst(1));
                    seen[i] = shot.take().sum(64, 64) / 3;
                }
                s.setBloom(0f);
                s.root().remove(wall);
                r.check("particles: they fade where they meet a surface" + tag, seen[0] > 250 && seen[1] > 240 && seen[2] < 140 && seen[2] > 20 && Math.abs(seen[3] - seen[2]) < 90 && seen[3] > 20 && seen[3] < 200,
                        "hard " + seen[0] + ", at its reach " + seen[1] + ", within it " + seen[2] + ", with effects " + seen[3]);
            });
            r.guard("particles: they are drawn in order with see-through surfaces" + tag, () -> {
                emitter.setParticles(new Particles3D(still(1f).texture(white).color(rgb(1f, 0f, 0f)), 10).burst(1));
                Node3D pane = put(s, new Node3D("pane", quad(-1, -1, 1, 1), new Material(rgb(0f, 1f, 0f)).setUnlit(true).setBlend(true)).setPosition(0, 0, -1));
                Node3D front = put(s, new Node3D("front", quad(-1, -1, 0, 1), new Material(rgb(0f, 0f, 1f)).setUnlit(true).setBlend(true)).setPosition(0, 0, 1));
                Picture p = shot.take();
                s.root().remove(pane);
                s.root().remove(front);
                r.check("particles: they are drawn in order with see-through surfaces" + tag, near(p.at(70, 64), 255, 0, 0, 3) && near(p.at(58, 64), 0, 0, 255, 3) && near(p.at(85, 64), 0, 255, 0, 3),
                        p.text(70, 64) + "; " + p.text(58, 64) + "; " + p.text(85, 64));
            });
            r.guard("particles: a streak lies along the flight" + tag, () -> {
                emitter.setParticles(new Particles3D(still(0.1f).texture(white).speed(10f, 10f).spread(0f).stretch(0.1f), 10).setDirection(Vec3.X).burst(1));
                Picture p = shot.take(0.0001f);
                r.check("particles: a streak lies along the flight" + tag, p.sum(50, 64) > 600 && p.sum(64, 50) == 0 && p.sum(80, 64) == 0,
                        p.text(50, 64) + "; " + p.text(64, 50) + "; " + p.text(80, 64));
            });
        });
    }

    /** Red, and see-through on its right half. */
    private static TextureData halfRed() {
        byte[] px = new byte[64 * 4];
        for (int x = 0; x < 64; x++) {
            px[x * 4] = (byte) 255;
            px[x * 4 + 3] = (byte) (x < 32 ? 255 : 0);
        }
        return new TextureData(64, 1, px);
    }

    private static Scenario lensFlare() {
        Scene3D scene = dark();
        // A lamp eight times brighter than white, left of the middle and a little up.
        Node3D lamp = put(scene, new Node3D("lamp", quad(-1.1f, 0.4f, -0.9f, 0.6f), new Material(Color.BLACK).setRoughness(1f).setEmissive(Color.WHITE, 8f)));
        return new Scenario("lens flare", scene, 1, (shot, s, r) -> {
            r.guard("flare: a bright light shows again across the middle", () -> {
                Picture without = shot.take();
                s.setLensFlare(1f);
                Picture with = shot.take();
                // The lamp is at (36, 50), so its first ghost is at (92, 78).
                r.check("flare: a bright light shows again across the middle", without.sum(92, 78) == 0 && with.sum(92, 78) > 60 && with.sum(92, 78) > with.sum(92, 50) + 30,
                        "without " + without.text(92, 78) + "; with " + with.text(92, 78) + "; beside it " + with.text(92, 50));
            });
            r.guard("flare: the streak runs across", () -> {
                int plain = shot.take().sum(55, 50);
                s.setLensFlareStreak(2f);
                Picture p = shot.take();
                s.setLensFlareStreak(0f);
                r.check("flare: the streak runs across", p.sum(55, 50) > plain + 60 && p.at(55, 50)[2] > p.at(55, 50)[0], "plain " + plain + "; " + p.text(55, 50));
            });
            r.guard("flare: it goes when something covers the light, and when it is not bright enough", () -> {
                Node3D cover = put(s, new Node3D("cover", quad(-1.2f, 0.2f, -0.6f, 0.7f), new Material(Color.BLACK).setUnlit(true)).setPosition(0, 0, 0.1f));
                int covered = shot.take().sum(92, 78);
                s.root().remove(cover);
                s.setLensFlareThreshold(9f);
                int dim = shot.take().sum(92, 78);
                r.check("flare: it goes when something covers the light, and when it is not bright enough", covered == 0 && dim == 0, "covered " + covered + ", under the threshold " + dim);
            });
        });
    }

    private static Scenario motionBlur(int samples) {
        Scene3D scene = dark();
        Node3D post = put(scene, new Node3D("post", quad(-0.1f, -1, 0.1f, 1), new Material(Color.WHITE).setUnlit(true)));
        put(scene, new Node3D("wall", quad(-9, -9, 9, 9), new Material(rgb(0f, 0f, 0.5f)).setUnlit(true)).setPosition(0, 0, -1));
        String tag = " (" + samples + " samples)";
        return new Scenario("motion blur" + tag, scene, samples, (shot, s, r) -> {
            s.setVignette(0.00001f); // through the effects, where edges are smoothed in linear light
            Picture sharp = shot.take();
            s.setVignette(0f).setMotionBlur(1f);
            r.guard("motion blur: a still picture stays as it is" + tag, () -> {
                shot.take();
                Picture p = shot.take();
                int worst = 0;
                for (int x = 0; x < VIEW; x++) worst = Math.max(worst, Math.abs(p.sum(x, 64) - sharp.sum(x, 64)));
                r.check("motion blur: a still picture stays as it is" + tag, worst <= 9, "the biggest change is " + worst);
            });
            r.guard("motion blur: what moves smears along its way, over what is still" + tag, () -> {
                post.setPosition(-0.2f, 0, 0);
                shot.take();
                post.setPosition(0, 0, 0);
                Picture p = shot.take();
                // The post is 6 points wide, from 61 to 67, and may smear 2 or so to each side.
                int beside = p.at(60, 64)[0], above = p.at(64, 30)[0], far = p.at(50, 64)[0], middle = p.at(64, 64)[0];
                r.check("motion blur: what moves smears along its way, over what is still" + tag, sharp.at(60, 64)[0] < 40 && beside > 60 && above < 5 && far < 5 && middle > 200,
                        "sharp " + sharp.text(60, 64) + "; beside " + p.text(60, 64) + ", above " + above + ", far " + far + ", middle " + middle);
            });
            r.guard("motion blur: it ends with the motion" + tag, () -> {
                Picture p = shot.take();
                r.check("motion blur: it ends with the motion" + tag, Math.abs(p.sum(60, 64) - sharp.sum(60, 64)) <= 9, p.text(60, 64));
            });
            r.guard("motion blur: a cut does not smear" + tag, () -> {
                s.camera().lookAt(new Vec3(0.3f, 0, 4), new Vec3(0.3f, 0, 0));
                s.resetTemporalHistory();
                Picture cut = shot.take(), after = shot.take();
                s.camera().lookAt(new Vec3(0, 0, 4), Vec3.ZERO);
                Picture moved = shot.take();
                int same = 0, smeared = 0;
                for (int x = 40; x < 90; x++) {
                    same = Math.max(same, Math.abs(cut.sum(x, 64) - after.sum(x, 64)));
                    smeared = Math.max(smeared, Math.abs(moved.sum(x, 64) - sharp.sum(x, 64)));
                }
                r.check("motion blur: a cut does not smear" + tag, same <= 9 && smeared > 60, "after a cut " + same + ", after moving the camera " + smeared);
            });
        });
    }

    private static Scenario lightInTheAir() {
        Scene3D scene = dark();
        scene.setAmbient(Color.BLACK, 0f);
        // A lamp up high shining straight down through the middle of the picture.
        Light lamp = Light.spot(new Vec3(0, 3, 0), new Vec3(0, -1, 0), Color.WHITE, 4f, 12f, 12f, 16f).setCastShadow(true);
        scene.lights().add(lamp);
        return new Scenario("light in the air", scene, 1, (shot, s, r) -> {
            r.guard("air: a beam shows, and only where the light goes", () -> {
                int without = shot.take().sum(64, 64);
                s.setVolumetricLight(0.05f).setVolumetricLightDistance(10f).setVolumetricLightDirectionality(0f);
                Picture p = shot.take();
                r.check("air: a beam shows, and only where the light goes", without == 0 && p.sum(64, 64) > 60 && p.sum(10, 64) < 6 && p.sum(118, 64) < 6,
                        "without " + without + "; " + p.text(64, 64) + "; " + p.text(10, 64) + "; " + p.text(118, 64));
            });
            r.guard("air: something in the light throws a shadow through it", () -> {
                Node3D plate = put(s, new Node3D("plate", Mesh.plane(3, 3), new Material(Color.BLACK).setUnlit(true)).setPosition(0, 0.5f, 0));
                Picture p = shot.take();
                s.root().remove(plate);
                r.check("air: something in the light throws a shadow through it", p.sum(64, 25) > 60 && p.mean(60, 80, 68, 100) < 5, "above " + p.text(64, 25) + "; below " + p.mean(60, 80, 68, 100));
            });
            r.guard("air: the light behind something does not show through it", () -> {
                Node3D front = put(s, new Node3D("front", quad(-0.3f, -0.3f, 0.3f, 0.3f), new Material(Color.BLACK).setUnlit(true)).setPosition(0, 0, 2));
                Picture p = shot.take();
                s.root().remove(front);
                r.check("air: the light behind something does not show through it", p.sum(64, 64) < 6 && p.sum(50, 64) < 6 && p.sum(64, 40) > 60, p.text(64, 64) + "; " + p.text(50, 64) + "; over it " + p.text(64, 40));
            });
            r.guard("air: no light, no glow", () -> {
                s.lights().clear();
                int none = shot.take().sum(64, 64);
                s.lights().add(lamp);
                r.check("air: no light, no glow", none == 0, "" + none);
            });
            r.guard("air: looking toward the light is brighter when it keeps its way", () -> {
                s.lights().clear();
                s.lights().add(Light.directional(new Vec3(0, 0, -1), Color.WHITE, 1f)); // shines away from the camera
                s.setVolumetricLightDirectionality(0.7f);
                int along = shot.take().sum(64, 64);
                s.camera().lookAt(new Vec3(0, 0, -4), Vec3.ZERO);
                int toward = shot.take().sum(64, 64);
                r.check("air: looking toward the light is brighter when it keeps its way", toward > along + 100, "along " + along + ", toward " + toward);
            });
        });
    }

    private static Scenario decals(int samples) {
        Scene3D scene = dark();
        Node3D box = put(scene, new Node3D("box", Mesh.cube(2), new Material(rgb(0f, 0f, 1f)).setUnlit(true)));
        Material red = new Material(rgb(1f, 0f, 0f)).setUnlit(true);
        String tag = " (" + samples + " samples)";
        return new Scenario("decals" + tag, scene, samples, (shot, s, r) -> {
            Decals decals = new Decals(2);
            r.guard("decals: a mark is where the shot landed" + tag, () -> {
                Node3D d = decals.add(s.pick(64, 64, VIEW, VIEW), red, 1f, 1f, 0f);
                Picture p = shot.take();
                r.check("decals: a mark is where the shot landed" + tag, d != null && near(p.at(64, 64), 255, 0, 0, 3) && near(p.at(50, 50), 255, 0, 0, 3)
                        && near(p.at(40, 64), 0, 0, 255, 3), p.text(64, 64) + "; " + p.text(50, 50) + "; " + p.text(40, 64));
            });
            r.guard("decals: no flicker from far off or at a slant" + tag, () -> {
                int bad = 0;
                for (int i = 0; i < 12; i++) {
                    float far = i < 6 ? 60 : 140;
                    double angle = (i % 6) * 0.2;
                    s.camera().lookAt(new Vec3((float) Math.sin(angle) * far, 0, (float) Math.cos(angle) * far), new Vec3(0, 0, 1)).setFovYDegrees(i < 6 ? 2.4f : 1.03f).setClip(0.1f, 2000f);
                    Picture p = shot.take();
                    for (int y = 55; y < 74; y++) for (int x = 58; x < 71; x++) if (!near(p.at(x, y), 255, 0, 0, 3)) bad++;
                }
                s.camera().lookAt(new Vec3(0, 0, 4), Vec3.ZERO).setFovYDegrees(60).setClip(0.1f, 100f);
                r.check("decals: no flicker from far off or at a slant" + tag, bad == 0, bad + " points of the mark show what is under it");
            });
            r.guard("decals: it moves with the model" + tag, () -> {
                box.setPosition(1, 0, 0);
                Picture p = shot.take();
                box.setPosition(0, 0, 0);
                r.check("decals: it moves with the model" + tag, near(p.at(64 + 37, 64), 255, 0, 0, 3) && near(p.at(70, 64), 0, 0, 255, 3), p.text(101, 64) + "; " + p.text(70, 64));
            });
            r.guard("decals: the oldest goes when there are too many" + tag, () -> {
                decals.add(s.pick(40, 40, VIEW, VIEW), red, 0.2f, 0.2f, 0f);
                decals.add(s.pick(90, 90, VIEW, VIEW), red, 0.2f, 0.2f, 0f);
                Picture p = shot.take();
                int kept = decals.size();
                decals.clear();
                Picture none = shot.take();
                r.check("decals: the oldest goes when there are too many" + tag, kept == 2 && near(p.at(64, 64), 0, 0, 255, 3) && near(p.at(40, 40), 255, 0, 0, 3)
                        && near(none.at(40, 40), 0, 0, 255, 3) && box.getChildren().isEmpty(), kept + " kept; " + p.text(64, 64) + "; " + p.text(40, 40) + "; cleared: " + none.text(40, 40));
            });
            r.guard("decals: its alpha is its shape" + tag, () -> {
                TextureData half = halfRed();
                decals.add(s.pick(64, 64, VIEW, VIEW), new Material(half).setUnlit(true), 1f, 1f, 0f);
                Picture p = shot.take();
                decals.clear();
                r.check("decals: its alpha is its shape" + tag, near(p.at(52, 64), 255, 0, 0, 12) && near(p.at(76, 64), 0, 0, 255, 12), p.text(52, 64) + "; " + p.text(76, 64));
            });
            r.guard("decals: something in front hides it, and a pane shows it" + tag, () -> {
                decals.add(s.pick(64, 64, VIEW, VIEW), red, 1f, 1f, 0f);
                Node3D front = put(s, new Node3D("front", quad(-1, -1, 0, 1), new Material(rgb(0f, 1f, 0f)).setUnlit(true)).setPosition(0, 0, 1.2f));
                Node3D pane = put(s, new Node3D("pane", quad(0, -1, 1, 1), new Material(Color.WHITE).setUnlit(true)
                        .setShader(MaterialShader.surface("clear", "s.color = backdrop(vec2(0.0));"))).setPosition(0, 0, 1.2f));
                Picture p = shot.take();
                s.root().remove(front);
                s.root().remove(pane);
                decals.clear();
                r.check("decals: something in front hides it, and a pane shows it" + tag, near(p.at(58, 64), 0, 255, 0, 3) && near(p.at(70, 64), 255, 0, 0, 3), p.text(58, 64) + "; " + p.text(70, 64));
            });
        });
    }

    private static List<Scenario> scenarios() {
        return List.of(shaderColour(), shaderSurface(1), shaderSurface(4), shaderBackdrop(1), shaderBackdrop(4), shaderDistance(), particles(1), particles(4), decals(1), decals(4),
                lensFlare(), motionBlur(1), motionBlur(4), lightInTheAir());
    }

    /** Has the scene take its next drawing as a new frame: it moves on once a frame, and every picture here is taken in the same one. */
    private static void newFrame(Scene3D scene) {
        try {
            Field renderers = Scene3D.class.getDeclaredField("renderers");
            renderers.setAccessible(true);
            for (Object shared : ((Map<?, ?>) renderers.get(scene)).values()) {
                Field updated = shared.getClass().getDeclaredField("updatedFrame");
                updated.setAccessible(true);
                updated.setLong(shared, -1L);
                Field renderer = shared.getClass().getDeclaredField("renderer");
                renderer.setAccessible(true);
                Field last = renderer.get(shared).getClass().getDeclaredField("lastDeviceFrame");
                last.setAccessible(true);
                last.setLong(renderer.get(shared), -1L);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<DynamicTest> run(RenderAPI api) {
        List<DynamicTest> tests = new ArrayList<>();
        for (Scenario scenario : scenarios()) {
            GpuHarness.Run run = GpuHarness.run(api, VIEW, viewport -> {
                viewport.setSamples(scenario.samples());
                viewport.setContent(scenario.scene());
            },
                    (device, target, r) -> scenario.check().run(delta -> {
                        newFrame(scenario.scene());
                        scenario.scene().render(device, target, delta);
                        return read(target);
                    }, scenario.scene(), r));
            if (!run.available()) {
                tests.add(DynamicTest.dynamicTest(scenario.name(), () -> Assumptions.abort(run.reason())));
                continue;
            }
            for (Map.Entry<String, String> result : run.results().entrySet()) {
                tests.add(DynamicTest.dynamicTest(result.getKey() + " [" + run.api() + "]", () -> assertNull(result.getValue(), result.getValue())));
            }
        }
        return tests;
    }

    @TestFactory
    List<DynamicTest> vulkan() {
        return run(RenderAPI.VULKAN);
    }

    @TestFactory
    List<DynamicTest> openGl() {
        return run(RenderAPI.OPENGL);
    }
}
