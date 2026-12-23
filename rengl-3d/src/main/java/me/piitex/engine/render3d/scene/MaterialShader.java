package me.piitex.engine.render3d.scene;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * GLSL of your own on a {@link Material}, for the surfaces a plain material can't make: ripples on a shield, metal cooling
 * after a hit, the shimmer of hot air. The scene still lights, shadows, fogs and tone maps the object; the shader only changes
 * what the surface is like at each pixel. Set it on one material with {@link Material#setShader} and every other object is drawn
 * as before.
 * <p>
 * A shader supplies the <em>body</em> of a function that is given the surface the material describes and changes it:
 * <pre>{@code
 * MaterialShader hot = MaterialShader.surface("hotMetal", """
 *         float heat = param[0].x * smoothstep(1.0, 0.0, length(localPos - param[1].xyz) / param[1].w);
 *         s.emissive += vec3(4.0, 1.1, 0.15) * heat * heat;
 *         s.roughness = mix(s.roughness, 0.9, heat);
 *         """);
 * material.setShader(hot).setShaderParam(0, 1f, 0f, 0f, 0f);
 * }</pre>
 * In scope in the body:
 * <ul>
 *   <li>{@code s}, the surface, to change: {@code vec3 color} (linear light, not the screen's), {@code float alpha},
 *   {@code vec3 emissive} (light given off, linear), {@code vec3 normal} (in the world; a normal map's bumps are added
 *   afterwards), {@code float metallic} and {@code float roughness} (these two for a physically based material)</li>
 *   <li>{@code vec2 uv}, {@code vec3 worldPos}, {@code vec3 localPos} (in the mesh's own space, so it stays put on a moving
 *   object), {@code vec3 viewDir} (from the surface to the camera) and {@code float time} (seconds of the scene, starting
 *   again at 0 every hour)</li>
 *   <li>{@code vec4 param[8]}, the material's {@link Material#setShaderParam own values}, and {@code sampler2D shaderTexture},
 *   its {@link Material#setShaderTexture own picture} (white when there is none)</li>
 *   <li>{@code vec3 backdrop(vec2 offset)}: the picture of the solid things behind the surface, in linear light, read
 *   {@code offset} away from this pixel (shares of the picture's width and height, up and right being positive). For
 *   refraction and shimmer: give the material no light of its own ({@link Material#setUnlit}) and set {@code s.color} to it</li>
 *   <li>{@code float surfaceDistance()}, how far this surface is from the camera along the view, and
 *   {@code float sceneDistance()}, how far the solid thing behind it is: where the two are close the surface is touching
 *   something</li>
 * </ul>
 * A shader that calls {@code backdrop} or {@code sceneDistance} is drawn with the see-through surfaces, after the solid ones,
 * and casts no shadow. {@code backdrop} makes the scene draw offscreen like {@link Scene3D#setBloom bloom} does, and does not
 * show other see-through surfaces. Fog does not tint such a surface, since what it shows is fogged already.
 * <p>
 * Shadows, ray traced reflections and picture cards see the material without its shader. A body that does not compile is
 * reported in the log once and its objects are drawn with the plain material.
 */
public final class MaterialShader {
    /** How many vectors a material can give its shader. */
    public static final int PARAMS = 8;

    private static final Pattern BACKDROP = Pattern.compile("\\bbackdrop\\s*\\("), DISTANCE = Pattern.compile("\\bsceneDistance\\s*\\(");
    /** Set once a shader that reads the backdrop exists, so scenes in a program without one skip looking for it. */
    private static volatile boolean anyBackdrop;

    private final String name, glsl;
    private final boolean backdrop, distance;

    private MaterialShader(String name, String glsl) {
        Objects.requireNonNull(glsl, "glsl");
        if (!name.matches("[A-Za-z0-9]+")) throw new IllegalArgumentException("A material shader's name is letters and digits: " + name);
        this.name = name;
        this.glsl = glsl;
        String code = glsl.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " ");
        backdrop = BACKDROP.matcher(code).find();
        distance = DISTANCE.matcher(code).find();
        if (backdrop) anyBackdrop = true;
    }

    /**
     * A shader that changes the surface of a material; see the description of this class. Make it once and share it: each
     * different one is a program of its own to compile.
     *
     * @param name     a short label for the log (letters and digits)
     * @param glslBody the body of the function, GLSL 450
     */
    public static MaterialShader surface(String name, String glslBody) {
        return new MaterialShader(name, glslBody);
    }

    public String name() {
        return name;
    }

    public String glsl() {
        return glsl;
    }

    /** Whether the shader shows what is behind the surface. */
    public boolean usesBackdrop() {
        return backdrop;
    }

    /** Whether the shader asks how far away the solid thing behind the surface is. */
    public boolean usesSceneDistance() {
        return distance;
    }

    /** Whether the shader needs the solid objects drawn first. */
    boolean readsScene() {
        return backdrop || distance;
    }

    static boolean anyBackdrop() {
        return anyBackdrop;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MaterialShader m && m.name.equals(name) && m.glsl.equals(glsl);
    }

    @Override
    public int hashCode() {
        return glsl.hashCode();
    }

    @Override
    public String toString() {
        return "MaterialShader[" + name + "]";
    }
}
