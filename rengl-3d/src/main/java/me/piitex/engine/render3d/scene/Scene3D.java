package me.piitex.engine.render3d.scene;

import me.piitex.engine.render3d.GpuDevice;
import me.piitex.engine.render3d.RenderTarget;
import me.piitex.engine.render3d.Viewport3D;
import me.piitex.engine.render3d.math.Mat4;
import me.piitex.engine.render3d.math.Ray;
import me.piitex.engine.render3d.math.Vec3;
import me.piitex.engine.render3d.physics.PhysicsWorld;
import me.piitex.engine.render3d.upscale.UpscalerProvider;
import me.piitex.engine.ui.color.Color;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A 3D scene to show in a {@link Viewport3D}: a tree of {@link Node3D}s, a {@link Camera}, {@link Light}s and a
 * background. It is a {@link Viewport3D.Content}, so showing it is
 * <pre>
 * Scene3D scene = new Scene3D();
 * scene.add(new Node3D("box", Mesh.cube(1f), new Material(Color.CORNFLOWER_BLUE)));
 * Viewport3D view = new Viewport3D(640, 360);
 * view.setContent(scene);
 * view.setInputListener(new OrbitControls(scene.camera()));
 * container.addElement(view);
 * </pre>
 * and models come from {@link Model#load}. Everything is drawn with one forward renderer: classic (Lambert and
 * Blinn-Phong) or physically based shading with normal, metallic-roughness, occlusion and emissive maps, up to
 * {@link #MAX_LIGHTS} lights at once, {@link Light#setCastShadow shadows} from a directional or spot light, {@link #setFog fog}, a {@link Skybox},
 * mipmapped and anisotropically filtered textures, {@link Instances instanced} drawing, {@link Skin skinned} meshes
 * moved by {@link AnimationPlayer}s, alpha and additive blending, {@link #setEnvironmentLighting light and reflections from the
 * skybox}, depth testing, back-face culling and frustum culling; the viewport anti-aliases the edges. {@link #pick} finds
 * what is under a point of the picture.
 * <p>
 * A new scene has a soft ambient light and one directional light, so the first thing you add is visible; clear
 * {@link #lights()} for different lighting.
 * <p>
 * The scene's data is plain Java and can be built on any thread, but change it while it is drawn only from the render
 * thread, such as in an {@link #setUpdateHandler update handler}. One scene can be shown by several viewports; it is
 * then drawn once per viewport per frame, and its update handler runs once per frame, before the first of them.
 */
public class Scene3D implements Viewport3D.Content {
    /**
     * The most lights every pixel tests in one frame. A scene with more keeps drawing: with {@link LightMode#AUTO} the point and
     * spot lights without shadows go into a grid in front of the camera (up to {@link #MAX_CLUSTERED_LIGHTS} of them);
     * with {@link LightMode#DIRECT} each frame the lights that matter most are chosen, directional ones first and then the
     * point and spot lights whose reach is in the camera's view, nearest first.
     * Lights switched off (intensity 0) take no room when the choice has to be made.
     */
    public static final int MAX_LIGHTS = 64;

    /**
     * The most lights whose shadows are drawn in one frame: the ones nearest the camera among the {@link #MAX_LIGHTS}
     * that are shaded.
     */
    public static final int MAX_SHADOW_LIGHTS = 8;

    /**
     * Runs once per frame before the scene is drawn.
     */
    @FunctionalInterface
    public interface UpdateHandler {
        /**
         * @param delta seconds since the previous frame
         */
        void update(Scene3D scene, float delta);
    }

    private final Node3D root = new Node3D("root");
    private final Camera camera = new Camera();
    private final List<Light> lights = new ArrayList<>();
    private Color background = new Color(0.10f, 0.11f, 0.14f, 1f);
    private Color ambient = new Color(0.45f, 0.45f, 0.5f, 1f);
    private float ambientIntensity = 1f;
    private UpdateHandler updateHandler;
    private PhysicsWorld physics;
    private Skybox skybox;
    private int shadowMapSize = 2048;
    private int shadowAtlasSize = 4096;
    private float shadowDistance = 60f;
    private boolean rayTracedShadows;
    private boolean usingRayTracedShadows;
    private boolean rayTracedReflections, usingRayTracedReflections;
    private float rayTracedReflectionRoughness = 0.3f, rayTracedReflectionDistance = 500f;
    private boolean rayTracedAmbientOcclusion, usingRayTracedAmbientOcclusion;
    private boolean rayTracedGlobalIllumination, usingRayTracedGlobalIllumination;
    private boolean pathTracing, usingPathTracing;
    private boolean rayReconstruction = true, usingRayReconstruction;
    private int pathTracingBounces = 3;
    private int rayTracedGlobalIlluminationRays = 1;
    private float rayTracedGlobalIlluminationDistance = 100f, rayTracedGlobalIlluminationStrength = 1f;
    private float shadowBias = 1f;
    private float shadowSoftness = 1f;
    private float environmentLighting;
    private Stats stats = new Stats(0, 0, 0, 0, 0, 0, 0);
    private Color fogColor = Color.WHITE;
    private float fogDensity;
    private float fogHeightFalloff;
    private ToneMapping toneMapping = ToneMapping.NONE;
    private float exposure = 1f;
    private float bloom, bloomThreshold = 0.8f, bloomRadius = 1f;
    private float saturation = 1f, contrast = 1f;
    private Color shadowTint = Color.WHITE, highlightTint = Color.WHITE;
    private float chromaticAberration, vignette;
    private float lensFlare, lensFlareThreshold = 1.5f, lensFlareStreak, motionBlur;
    private float volumetricLight, volumetricLightDistance = 60f, volumetricLightDirectionality = 0.6f;
    private float ambientOcclusion, ambientOcclusionRadius = 0.5f;
    private float renderScale = 1f;
    private UpscalerProvider upscaler;
    private volatile int temporalResets;
    private final List<AnimationPlayer> animators = new ArrayList<>();
    private final List<LightAnimation> lightAnimations = new CopyOnWriteArrayList<>();
    private final List<UiScreen> screens = new CopyOnWriteArrayList<>();
    private float screenClock;
    private double clock;

    private final Map<GpuDevice, Shared> renderers = new IdentityHashMap<>();
    private final List<Preload> preloads = new CopyOnWriteArrayList<>();
    private float preloadBudget = 4f;

    private static final class Shared {
        final SceneRenderer renderer;
        int users;
        long updatedFrame = -1;

        Shared(SceneRenderer renderer) {
            this.renderer = renderer;
        }
    }

    public Scene3D() {
        lights.add(Light.directional(new Vec3(-0.4f, -1f, -0.6f), Color.WHITE, 0.9f));
    }

    /**
     * The top of the node tree. Everything under it is drawn.
     */
    public Node3D root() {
        return root;
    }

    /**
     * Shorthand for {@code root().add(node)}.
     */
    public Scene3D add(Node3D node) {
        root.add(node);
        return this;
    }

    public Camera camera() {
        return camera;
    }

    /**
     * The scene's lights; add and remove from it directly.
     */
    public List<Light> lights() {
        return lights;
    }

    public Color getBackground() {
        return background;
    }

    public Scene3D setBackground(Color background) {
        this.background = background;
        return this;
    }

    public Color getAmbient() {
        return ambient;
    }

    public float getAmbientIntensity() {
        return ambientIntensity;
    }

    /**
     * The light that reaches every surface from every side, so nothing is pitch black. {@code intensity} 0 turns it off.
     */
    public Scene3D setAmbient(Color color, float intensity) {
        this.ambient = color;
        this.ambientIntensity = intensity;
        return this;
    }

    public Skybox getSkybox() {
        return skybox;
    }

    /**
     * The sky drawn behind everything, in place of the plain {@link #setBackground background colour}; {@code null}
     * (the default) draws just the colour.
     */
    public Scene3D setSkybox(Skybox skybox) {
        this.skybox = skybox;
        return this;
    }

    public int getShadowMapSize() {
        return shadowMapSize;
    }

    /**
     * The width and height in pixels of a shadow picture for each light that doesn't set its own size (see
     * {@link Shadows}): more is sharper and costs more memory and time. 2048 by default; from 256 to 8192. A point light
     * without a size of its own uses 1024 whatever this says.
     */
    public Scene3D setShadowMapSize(int size) {
        this.shadowMapSize = Math.max(256, Math.min(8192, size));
        return this;
    }

    public int getShadowAtlasSize() {
        return shadowAtlasSize;
    }

    /**
     * The largest width and height in pixels of the picture all shadows share (4096 by default; 1024 to 8192). The
     * lights' shadow pictures are packed into it; if they don't fit, the biggest are drawn smaller until they do. A single
     * picture bigger than this still gets the room it needs.
     */
    public Scene3D setShadowAtlasSize(int size) {
        this.shadowAtlasSize = Math.max(1024, Math.min(8192, size));
        return this;
    }

    public float getShadowDistance() {
        return shadowDistance;
    }

    /**
     * How far from the camera shadows are drawn, in scene units (60 by default, and never beyond the camera's far
     * plane). Shorter gives sharper shadows near the camera.
     */
    public Scene3D setShadowDistance(float distance) {
        this.shadowDistance = Math.max(0.1f, distance);
        return this;
    }

    public boolean isRayTracedShadows() {
        return rayTracedShadows;
    }

    /**
     * Casts the shadows of every light that has them by tracing rays through the scene instead of drawing shadow maps (off by
     * default). The shadows are exact at any distance and size: no map resolution, no cascades, no bias to tune, and no
     * limit of {@link #MAX_SHADOW_LIGHTS} lights. They are hard edged.
     * <p>
     * Needs Vulkan on a GPU with ray queries (NVIDIA RTX, AMD RDNA 2 and later, Intel Arc); anywhere else the scene
     * keeps drawing shadow maps, and {@link #isUsingRayTracedShadows()} says which it is doing. Opaque nodes that cast shadows
     * are traced; skinned and blend-shaped nodes, see-through ones and those with an alpha cutoff cast none yet, though they
     * receive them. Ignores the shadow quality, filter, bias, softness, distance and cascade settings, which belong to maps.
     */
    public Scene3D setRayTracedShadows(boolean rayTraced) {
        this.rayTracedShadows = rayTraced;
        return this;
    }

    /**
     * Whether the last frame was drawn with ray traced shadows: {@link #isRayTracedShadows()} is on, and the GPU can do it.
     */
    public boolean isUsingRayTracedShadows() {
        return usingRayTracedShadows;
    }

    void setUsingRayTracedShadows(boolean using) {
        this.usingRayTracedShadows = using;
    }

    public boolean isRayTracedReflections() {
        return rayTracedReflections;
    }

    /**
     * Makes the smooth parts of physically based surfaces reflect what is really there by tracing a ray from each pixel, in
     * place of the sky alone (off by default): the other objects of the scene appear in a polished floor, a metal ball or a
     * window, lit and textured, and the sky shows where nothing is in the way. Surfaces rougher than
     * {@link #setRayTracedReflectionRoughness(float)} keep reflecting the sky, and the ones between fade from one to the other.
     * <p>
     * Needs Vulkan on a GPU with ray queries, like {@link #setRayTracedShadows(boolean)}; anywhere else the sky is reflected,
     * and {@link #isUsingRayTracedReflections()} says which it is doing. What a reflection shows: opaque nodes drawn as
     * triangles (not skinned or blend-shaped, see-through or alpha-cut ones), with their colour, base colour texture, emissive
     * colour and lighting from the scene's lights (shadowed by rays where a light has shadows) and sky; not other reflections,
     * normal maps or the lights of the light grid.
     */
    public Scene3D setRayTracedReflections(boolean rayTraced) {
        this.rayTracedReflections = rayTraced;
        return this;
    }

    /**
     * Whether the last frame was drawn with ray traced reflections: {@link #isRayTracedReflections()} is on, and the GPU can do it.
     */
    public boolean isUsingRayTracedReflections() {
        return usingRayTracedReflections;
    }

    void setUsingRayTracedReflections(boolean using) {
        this.usingRayTracedReflections = using;
    }

    public float getRayTracedReflectionRoughness() {
        return rayTracedReflectionRoughness;
    }

    /**
     * The roughness (0 mirror to 1 matte, as {@code Material.setRoughness}) up to which a surface reflects by ray; the
     * default is 0.3. One ray can not blur a reflection the way a rough surface does, so a rougher one is left to the sky;
     * between half this and this, a surface fades from one to the other. A rougher surface that does trace is a little
     * grainy: its rays are scattered, a different way at each pixel.
     */
    public Scene3D setRayTracedReflectionRoughness(float roughness) {
        this.rayTracedReflectionRoughness = Math.clamp(roughness, 0.05f, 1f);
        return this;
    }

    public float getRayTracedReflectionDistance() {
        return rayTracedReflectionDistance;
    }

    /**
     * How far a reflection ray looks for something to show (500 by default); past it, the sky shows.
     */
    public Scene3D setRayTracedReflectionDistance(float distance) {
        this.rayTracedReflectionDistance = Math.max(0.1f, distance);
        return this;
    }

    public boolean isRayTracedAmbientOcclusion() {
        return rayTracedAmbientOcclusion;
    }

    /**
     * Works out {@linkplain #setAmbientOcclusion(float) ambient occlusion} (off by default) by tracing rays instead of reading
     * the depth picture: each pixel sends several rays over the hemisphere above its surface, as far as
     * {@link #setAmbientOcclusionRadius(float)}, and is darkened by those that hit something. It sees what the picture
     * cannot: things off the screen or behind other things, and thin ones, with no halo around objects or darkening of a
     * surface by something far in front of it. It takes the strength and radius of the screen-space occlusion, and nothing shows
     * without a strength above 0.
     * <p>
     * Needs Vulkan on a GPU with ray queries; anywhere else the screen-space occlusion is used, and
     * {@link #isUsingRayTracedAmbientOcclusion()} says which. Only opaque nodes drawn as triangles are traced (not skinned or
     * blend-shaped, see-through or alpha-cut ones), though all of them are darkened.
     */
    public Scene3D setRayTracedAmbientOcclusion(boolean rayTraced) {
        this.rayTracedAmbientOcclusion = rayTraced;
        return this;
    }

    /**
     * Whether the last frame was drawn with ray traced ambient occlusion: {@link #isRayTracedAmbientOcclusion()} is on, the
     * occlusion strength is above 0, and the GPU can do it.
     */
    public boolean isUsingRayTracedAmbientOcclusion() {
        return usingRayTracedAmbientOcclusion;
    }

    void setUsingRayTracedAmbientOcclusion(boolean using) {
        this.usingRayTracedAmbientOcclusion = using;
    }

    public boolean isRayTracedGlobalIllumination() {
        return rayTracedGlobalIllumination;
    }

    /**
     * Lights surfaces with the light that bounces off the others (off by default): a red wall tints the floor beside it, a
     * glowing box lights its surroundings, and a room open to the sky is lit by the sky it can see. Each pixel traces rays over
     * the hemisphere above its surface, shades what they hit (the colour, the texture, the scene's lights shadowed by rays, the
     * glow, and the sky for what they miss) and takes the average as the light the surface receives from around it. That replaces
     * the flat {@link #setAmbient flat ambient light} or the {@link #setEnvironmentLighting sky's} in the diffuse light of lit
     * surfaces, so it already holds the darkening of {@linkplain #setAmbientOcclusion(float) ambient occlusion}, and the specular
     * light is as before. The rays are few, so the picture they make is noisy, and a denoiser averages it over frames and over
     * the surface around each pixel without crossing an edge: the light of a moving object or light follows it a few frames late.
     * <p>
     * Turns on the offscreen drawing the effects use. Needs Vulkan on a GPU with ray queries; anywhere else the flat or sky
     * ambient light is used, and {@link #isUsingRayTracedGlobalIllumination()} says which. What bounces light is what reflections
     * show (see {@link #setRayTracedReflections(boolean)}); opaque surfaces drawn on top of everything else, see-through ones and
     * lines receive none.
     */
    public Scene3D setRayTracedGlobalIllumination(boolean rayTraced) {
        this.rayTracedGlobalIllumination = rayTraced;
        return this;
    }

    /**
     * Whether the last frame was drawn with ray traced global illumination: {@link #isRayTracedGlobalIllumination()} is on and
     * the GPU can do it.
     */
    public boolean isUsingRayTracedGlobalIllumination() {
        return usingRayTracedGlobalIllumination;
    }

    void setUsingRayTracedGlobalIllumination(boolean using) {
        this.usingRayTracedGlobalIllumination = using;
    }

    public int getRayTracedGlobalIlluminationRays() {
        return rayTracedGlobalIlluminationRays;
    }

    /**
     * How many rays each pixel traces for {@linkplain #setRayTracedGlobalIllumination global illumination}, from 1 to 8 (1 by
     * default). More rays make a smoother picture sooner and cost that many times as much; one is enough for a still view, and
     * the denoiser makes up for the rest.
     */
    public Scene3D setRayTracedGlobalIlluminationRays(int rays) {
        this.rayTracedGlobalIlluminationRays = Math.clamp(rays, 1, 8);
        return this;
    }

    public float getRayTracedGlobalIlluminationDistance() {
        return rayTracedGlobalIlluminationDistance;
    }

    /**
     * How far a global illumination ray looks for something to bounce off (100 by default); past it the sky shows. Shorter keeps
     * the light local and the picture steadier.
     */
    public Scene3D setRayTracedGlobalIlluminationDistance(float distance) {
        this.rayTracedGlobalIlluminationDistance = Math.max(0.1f, distance);
        return this;
    }

    public float getRayTracedGlobalIlluminationStrength() {
        return rayTracedGlobalIlluminationStrength;
    }

    /**
     * How much of the indirect light is added: 1 (the default) is what is there, 0 none of it, above 1 more than is there.
     */
    public Scene3D setRayTracedGlobalIlluminationStrength(float strength) {
        this.rayTracedGlobalIlluminationStrength = Math.clamp(strength, 0f, 10f);
        return this;
    }

    public boolean isPathTracing() {
        return pathTracing;
    }

    /**
     * Traces the light that bounces around the scene as paths, not as one extra bounce (off by default). It is
     * {@linkplain #setRayTracedGlobalIllumination global illumination} with the rest of the way added: each ray goes on from
     * what it hit, for as many {@linkplain #setPathTracingBounces bounces} as set, and at every surface it lands on the scene's
     * lights are counted (shadowed by rays) along with its glow, so light reaches places that no light and no lit surface can
     * see directly, a room is lit through a doorway, and a surface nothing shines on is lit by what the surfaces around it
     * got. What ends a path in the open adds the sky; there is no stand-in for the light left over. The same settings as for
     * global illumination apply: rays per pixel, distance and strength.
     * <p>
     * The picture is noisier than with one bounce, so the denoiser is stricter: it counts how many frames each pixel has
     * averaged and weighs the pixels it blends by how much they differ. A moving object or light still leaves its light a few
     * frames late. Needs Vulkan on a GPU with ray queries, and turns on the offscreen drawing the effects use;
     * {@link #isUsingPathTracing()} says whether the last frame did it. Where the GPU can not, the flat or sky ambient light is used.
     */
    public Scene3D setPathTracing(boolean pathTraced) {
        this.pathTracing = pathTraced;
        return this;
    }

    /**
     * Whether the last frame was drawn with path tracing: {@link #isPathTracing()} is on and the GPU can do it.
     */
    public boolean isUsingPathTracing() {
        return usingPathTracing;
    }

    void setUsingPathTracing(boolean using) {
        this.usingPathTracing = using;
    }

    public int getPathTracingBounces() {
        return pathTracingBounces;
    }

    /**
     * How many surfaces a ray can bounce off on its way to the pixel, from 1 to 8 (3 by default). One is what
     * {@linkplain #setRayTracedGlobalIllumination global illumination} does, minus its stand-in for the sky; every bounce
     * after that adds a ray per pixel to the cost and a fainter share of light, so most of the picture is there by 3 or 4.
     */
    public Scene3D setPathTracingBounces(int bounces) {
        this.pathTracingBounces = Math.clamp(bounces, 1, 8);
        return this;
    }

    public boolean isRayReconstruction() {
        return rayReconstruction;
    }

    /**
     * Lets the {@linkplain #setUpscaler upscaler} clean up the noise of {@linkplain #setPathTracing path tracing} where it can
     * (on by default): DLSS Ray Reconstruction. The scene then skips its own filter, shows the light of one noisy path per pixel to
     * the upscaler together with the surfaces' albedo, normals and roughness, and the picture that comes back is the denoised and
     * enlarged one. It takes an upscaler that {@linkplain me.piitex.engine.render3d.upscale.Upscaler#denoisesPathTracing does it}
     * and a {@linkplain #setRenderScale render scale} the upscaler is used at; off, or without one, the scene's own filter is used.
     * {@link #isUsingRayReconstruction()} says what the last frame did.
     */
    public Scene3D setRayReconstruction(boolean reconstruct) {
        this.rayReconstruction = reconstruct;
        return this;
    }

    /**
     * Whether the last frame's path tracing was cleaned up by the upscaler instead of by the scene's own filter.
     */
    public boolean isUsingRayReconstruction() {
        return usingRayReconstruction;
    }

    void setUsingRayReconstruction(boolean using) {
        this.usingRayReconstruction = using;
    }

    public float getShadowSoftness() {
        return shadowSoftness;
    }

    /**
     * How wide the soft edge of a shadow is, as a multiple of the default (1). Larger blurs the edge, from 0.25 to 4;
     * more than about 2 starts to show the sampling pattern unless the shadow map is large.
     */
    public Scene3D setShadowSoftness(float softness) {
        this.shadowSoftness = Math.max(0.25f, Math.min(4f, softness));
        return this;
    }

    public float getEnvironmentLighting() {
        return environmentLighting;
    }

    /**
     * Lights the scene from its {@link Skybox}, the way the real sky would: surfaces are lit softly by the colour of the
     * sky in front of them, and shiny and metallic materials ({@link Material#setPbr physically based}) reflect it, blurred
     * by their roughness. {@code intensity} multiplies it; 0 (the default) turns it off, 1 is the sky as drawn. Where it
     * is on, it takes the place of the flat {@link #setAmbient ambient light}. It needs a skybox ({@link Skybox#cube},
     * {@link Skybox#equirect} or {@link Skybox#gradient}), has no effect without one, and does not make shadows: the
     * sky is a soft light from every direction, while {@link #lights()} still give the sun and lamps.
     * <p>
     * Skybox pictures are ordinary 8-bit images, so a bright sun in one doesn't light the scene more than white does.
     */
    public Scene3D setEnvironmentLighting(float intensity) {
        this.environmentLighting = Math.max(0f, intensity);
        return this;
    }

    /**
     * What the last render of this scene did: nodes drawn, nodes skipped because they were outside the view, instanced
     * copies drawn and GPU draw calls (shadow pass not counted). Useful for checking that culling and batching work.
     *
     * @param nodes     nodes drawn, an instanced node counting once
     * @param culled    nodes left out because they were wholly outside the camera's view and cast no visible shadow
     * @param instances records drawn: a plain node is one, an instanced node one per instance
     * @param drawCalls GPU draw calls in the main pass
     * @param shadowViews shadow maps drawn this frame: a cascade, a spot light or one side of a point light each count one
     * @param shadowAtlasWidth width in pixels of the shadow atlas they were drawn into, 0 when nothing cast a shadow
     * @param shadowAtlasHeight height in pixels of the shadow atlas
     * @param clusteredLights point and spot lights sorted into the grid this frame, 0 when the scene shades its lights directly
     * @param occluded  nodes (or instances) left out because an occluder hid them; counted in {@code culled} too, not in {@code nodes}
     * @param glowLights lights made this frame from glowing surfaces ({@link Material#setGlow})
     * @param triangles triangles drawn in the main pass (records times the triangles of the level each one drew)
     * @param levelRecords records drawn at each {@linkplain Mesh#addLod level of detail}, level 0 (the mesh itself, and every
     *                     mesh without levels) first; the last entry counts that level and any past it. Read it with
     *                     {@link #recordsAtLevel}
     */
    public record Stats(int nodes, int culled, int instances, int drawCalls, int shadowViews, int shadowAtlasWidth, int shadowAtlasHeight,
                        int clusteredLights, int occluded, int glowLights, long triangles, int[] levelRecords) {
        /** How many entries {@link #levelRecords} has. */
        public static final int LEVELS = 8;

        public Stats {
            levelRecords = levelRecords == null ? new int[LEVELS] : levelRecords.clone();
        }

        public Stats(int nodes, int culled, int instances, int drawCalls, int shadowViews, int shadowAtlasWidth, int shadowAtlasHeight) {
            this(nodes, culled, instances, drawCalls, shadowViews, shadowAtlasWidth, shadowAtlasHeight, 0, 0, 0);
        }

        public Stats(int nodes, int culled, int instances, int drawCalls, int shadowViews, int shadowAtlasWidth, int shadowAtlasHeight,
                     int clusteredLights, int occluded, int glowLights) {
            this(nodes, culled, instances, drawCalls, shadowViews, shadowAtlasWidth, shadowAtlasHeight, clusteredLights, occluded, glowLights, 0L, null);
        }

        @Override
        public int[] levelRecords() {
            return levelRecords.clone();
        }

        /** Records drawn at this level of detail; the last of the {@link #LEVELS} counts it and any past it. */
        public int recordsAtLevel(int level) {
            return level < 0 ? 0 : levelRecords[Math.min(level, LEVELS - 1)];
        }
    }

    private boolean lodEnabled = true;
    private float lodPixelError = 1f;
    private float lodBias;
    private boolean lodDebugColors;
    private LodTransition lodTransition = LodTransition.DITHER;
    private float lodFadeTime = 0.25f;
    private int shadowLodBias = 1;
    private int rayTracingLodBias;
    private boolean virtualGeometry;
    private volatile boolean usingVirtualGeometry;

    public boolean isVirtualGeometry() {
        return virtualGeometry;
    }

    /**
     * Draws meshes split into {@linkplain Mesh#buildClusters clusters} as virtual geometry: every frame the GPU picks, for each
     * instance, the clusters whose error is under {@link #setLodPixelError} pixels and whose coarser replacement's is not, and
     * draws them from the list it made. A big mesh is then fine near the camera and coarse far off within one instance, with
     * no cracks between and no change of level to fade. Shadows get their own pick, {@link #setShadowLodBias} levels coarser
     * (each level doubles the error allowed). The scene and node biases count as for the classic levels.
     * <p>
     * Off by default. Needs Vulkan on a GPU with multi-draw indirect and draw indirect count (any desktop GPU of the last
     * decade); elsewhere, and for a skinned, morphed or see-through node, the classic levels of detail are drawn.
     * {@link #isUsingVirtualGeometry()} says whether the last frame drew any.
     */
    public Scene3D setVirtualGeometry(boolean on) {
        this.virtualGeometry = on;
        return this;
    }

    private boolean virtualGeometryOcclusion;

    public boolean isVirtualGeometryOcclusion() {
        return virtualGeometryOcclusion;
    }

    /**
     * Leaves out the clusters of virtual geometry that something in front hides, as Nanite does, in two steps: each cluster is
     * tested against a pyramid of last frame's depth, the scene's solid things and the clusters that passed are drawn into a
     * depth picture, and what failed is tested again against that, so what the camera moved to see is found the same frame.
     * It costs a depth pass of what is in view, so it pays where much is hidden (a city, a forest seen from inside it, a
     * room's walls) and costs where little is. Off by default. Needs a GPU whose depth can be read back, which desktop GPUs
     * can.
     */
    public Scene3D setVirtualGeometryOcclusion(boolean on) {
        this.virtualGeometryOcclusion = on;
        return this;
    }

    /** Whether the last frame drew a node as virtual geometry. */
    public boolean isUsingVirtualGeometry() {
        return usingVirtualGeometry;
    }

    void setUsingVirtualGeometry(boolean using) {
        this.usingVirtualGeometry = using;
    }

    /**
     * How a node changes from one level of detail to the next.
     */
    public enum LodTransition {
        /** At once: cheapest, but the change can be seen as a pop. */
        NONE,
        /**
         * Over {@link #setLodFadeTime a moment}, both levels drawn, each in a scattered half of the pixels that shifts from the
         * old level to the new: no pop and no see-through, as the two together always cover the surface once. With a temporal
         * upscaler the pattern changes every frame and blends into a smooth fade.
         */
        DITHER
    }

    public LodTransition getLodTransition() {
        return lodTransition;
    }

    /** How nodes change level ({@link LodTransition#DITHER} by default). */
    public Scene3D setLodTransition(LodTransition transition) {
        this.lodTransition = transition == null ? LodTransition.DITHER : transition;
        return this;
    }

    public float getLodFadeTime() {
        return lodFadeTime;
    }

    /** How long, in seconds, a {@link LodTransition#DITHER dithered} change of level takes: 0.25 by default. */
    public Scene3D setLodFadeTime(float seconds) {
        this.lodFadeTime = Float.isFinite(seconds) ? Math.max(0f, seconds) : 0.25f;
        return this;
    }

    public int getShadowLodBias() {
        return shadowLodBias;
    }

    /**
     * How many levels of detail simpler than what the camera sees a node's shadow is drawn with: 1 by default, as a shadow
     * shows its outline only, and blurred. 0 draws shadows with the same level as the picture.
     */
    public Scene3D setShadowLodBias(int levels) {
        this.shadowLodBias = Math.max(0, levels);
        return this;
    }

    public int getRayTracingLodBias() {
        return rayTracingLodBias;
    }

    /**
     * How many levels of detail simpler than what the camera sees rays hit, for traced shadows, reflections, occlusion and
     * bounced light: 0 by default, so traced shadows fit the shapes on screen. Raise it in a big scene to build and trace less.
     */
    public Scene3D setRayTracingLodBias(int levels) {
        this.rayTracingLodBias = Math.max(0, levels);
        return this;
    }

    public boolean isLodEnabled() {
        return lodEnabled;
    }

    /**
     * Whether meshes with {@linkplain Mesh#addLod levels of detail} draw a simpler level when they are small on screen (true by
     * default). Off, every node draws its mesh itself, apart from those with {@link Node3D#setForcedLod}. Meshes without levels
     * are drawn the same either way.
     */
    public Scene3D setLodEnabled(boolean enabled) {
        this.lodEnabled = enabled;
        return this;
    }

    public float getLodPixelError() {
        return lodPixelError;
    }

    /**
     * How far, in pixels of the picture, a simpler level of detail may be from the mesh itself before a more detailed level is
     * drawn: 1 by default, where the change is hard to see. Raise it to draw fewer triangles (2 to 4 still looks right in a busy
     * scene), lower it for stills.
     */
    public Scene3D setLodPixelError(float pixels) {
        if (!(pixels > 0f) || Float.isInfinite(pixels)) throw new IllegalArgumentException("The pixel error must be above 0, not " + pixels);
        this.lodPixelError = pixels;
        return this;
    }

    public float getLodBias() {
        return lodBias;
    }

    /**
     * Makes every node take simpler (above 0) or more detailed (below 0) levels of detail: each 1 doubles the error allowed on
     * screen. 0 by default. Each node adds its own {@link Node3D#setLodBias}.
     */
    public Scene3D setLodBias(float bias) {
        this.lodBias = Float.isFinite(bias) ? bias : 0f;
        return this;
    }

    public boolean isLodDebugColors() {
        return lodDebugColors;
    }

    /**
     * Colours each node by the level of detail it draws in place of its material's colour, to see where levels change: the
     * mesh itself is white, then green, yellow, orange, red, magenta, blue and cyan. Off by default.
     */
    public Scene3D setLodDebugColors(boolean on) {
        this.lodDebugColors = on;
        return this;
    }

    /**
     * How a scene's point and spot lights are shaded.
     */
    public enum LightMode {
        /** Clustered once the scene has more than {@link #MAX_LIGHTS} lights, direct below that. */
        AUTO,
        /** Every pixel tests every light that was chosen, up to {@link #MAX_LIGHTS}: the cheapest way to shade a handful. */
        DIRECT,
        /**
         * Directional lights and lights that cast shadows are tested by every pixel, as in {@link #DIRECT}; every other point
         * and spot light goes into a grid in front of the camera, and a pixel tests only the lights listed for its cell, up
         * to {@link #MAX_CLUSTERED_LIGHTS} of them.
         */
        CLUSTERED
    }

    /**
     * The most point and spot lights without shadows one frame shades when they are {@link LightMode#CLUSTERED clustered}.
     * They come on top of the {@link #MAX_LIGHTS} that every pixel tests.
     */
    public static final int MAX_CLUSTERED_LIGHTS = LightClusters.MAX_LIGHTS;

    /**
     * The most lights made in one frame from glowing surfaces ({@link Material#setGlow}). Surfaces past it glow without
     * lighting their surroundings.
     */
    public static final int MAX_GLOW_LIGHTS = 1024;

    private LightMode lightMode = LightMode.AUTO;
    private boolean occlusionCulling;

    boolean hasGlow() {
        return Material.anyGlow();
    }

    public LightMode getLightMode() {
        return lightMode;
    }

    /**
     * Chooses between testing every light at every pixel and sorting the lights into a grid first ({@link LightMode}).
     * {@link LightMode#AUTO} by default. The picture is the same either way; only the cost, and how many lights fit, differ.
     */
    public Scene3D setLightMode(LightMode mode) {
        this.lightMode = mode == null ? LightMode.AUTO : mode;
        return this;
    }

    public boolean isOcclusionCulling() {
        return occlusionCulling;
    }

    /**
     * Leaves out what is hidden behind the nodes marked with {@link Node3D#setOccluder}, before it is sent to the GPU (off by
     * default). Worth turning on for a built-up scene seen from inside, such as a city street or the rooms of a building, where
     * most of what is in front of the camera's frustum is behind a wall. A hidden node still casts its shadow.
     */
    public Scene3D setOcclusionCulling(boolean enabled) {
        this.occlusionCulling = enabled;
        return this;
    }

    public Stats getStats() {
        return stats;
    }

    void setStats(Stats stats) {
        this.stats = stats;
    }

    public Color getFogColor() {
        return fogColor;
    }

    public float getFogDensity() {
        return fogDensity;
    }

    public float getFogHeightFalloff() {
        return fogHeightFalloff;
    }

    /**
     * Fades distant things into {@code color}. The strength is {@code 1 - exp(-(distance * density)^2)}: nothing close
     * up, thick far away. {@code 0.02} hazes things 40 units away; {@code 0} switches fog off (the default). Match the
     * colour to the {@link Skybox} at the horizon so the world melts into the sky. Fog applies to everything but
     * the skybox.
     */
    public Scene3D setFog(Color color, float density) {
        return setFog(color, density, 0f);
    }

    /**
     * Fog that is thicker low down, like mist over a meadow. {@code heightFalloff} is how fast it thins with height:
     * 0 is the same at every height, {@code 0.3} halves it about every 2.3 units up.
     */
    public Scene3D setFog(Color color, float density, float heightFalloff) {
        this.fogColor = color;
        this.fogDensity = Math.max(0f, density);
        this.fogHeightFalloff = Math.max(0f, heightFalloff);
        return this;
    }

    public ToneMapping getToneMapping() {
        return toneMapping;
    }

    /**
     * Bends colours brighter than white into the range the screen shows ({@link ToneMapping#NONE} by default, which cuts
     * them off). Applies to everything lit, the fog included; the skybox is drawn as it is.
     */
    public Scene3D setToneMapping(ToneMapping toneMapping) {
        this.toneMapping = toneMapping == null ? ToneMapping.NONE : toneMapping;
        return this;
    }

    public float getExposure() {
        return exposure;
    }

    /**
     * Multiplies the light before tone mapping (1 by default): 2 is one stop brighter, 0.5 one darker. Works without a
     * tone mapper too, as a plain brightness.
     */
    public Scene3D setExposure(float exposure) {
        this.exposure = Math.max(0f, exposure);
        return this;
    }

    public float getBloom() {
        return bloom;
    }

    /**
     * How much light bleeds out of the brightest parts of the picture (0, off, by default): a glow round a lamp, a glint on
     * metal, the sun in a window. Try 0.3 to 1. Everything brighter than the {@link #setBloomThreshold threshold} glows,
     * judged in linear light after exposure and before tone mapping, so a lamp eight times brighter than white glows
     * more than one at white.
     * <p>
     * Bloom draws the scene in 16-bit floating point into a target of its own (multisampled like the viewport, so edges
     * stay smooth) and then through a few full-screen passes, which costs a few percent of the frame and a few textures.
     * The tone mapper and gamma are applied once, at the end, to the picture and its glow together; that includes
     * gradient and cube skies, which are tone mapped under bloom like everything else.
     */
    public Scene3D setBloom(float strength) {
        this.bloom = Math.max(0f, strength);
        return this;
    }

    public float getBloomThreshold() {
        return bloomThreshold;
    }

    /**
     * How bright, as a share of white in linear light before tone mapping, a pixel has to be before it glows (0.8 by
     * default; 1 is white, and only things brighter than that glow).
     */
    public Scene3D setBloomThreshold(float threshold) {
        this.bloomThreshold = Math.max(0f, threshold);
        return this;
    }

    public float getBloomRadius() {
        return bloomRadius;
    }

    /**
     * How far the glow spreads, 1 by default; 2 is about twice as wide, 0.5 half. It is a share of the picture's height, so
     * the glow looks the same at any resolution or display density (1 is a few pixels' blur on a 1080 pixel high picture).
     * A wide glow of more than about 3 shows its taps as faint copies of the light.
     */
    public Scene3D setBloomRadius(float radius) {
        this.bloomRadius = Math.clamp(radius, 0.1f, 8f);
        return this;
    }

    public float getSaturation() {
        return saturation;
    }

    /**
     * How vivid the picture is (1 by default): 0 is black and white, 1.3 pushes neon harder, 0.6 washes it out. Part of the
     * look applied to the finished picture, with {@link #setContrast contrast} and the {@link #setShadowTint tints}; see
     * {@link #setBloom} for what turning any of them on costs.
     */
    public Scene3D setSaturation(float saturation) {
        this.saturation = Math.clamp(saturation, 0f, 4f);
        return this;
    }

    public float getContrast() {
        return contrast;
    }

    /**
     * Pushes the picture away from middle grey (1 by default): above 1 darkens shadows and brightens highlights, below 1
     * flattens them.
     */
    public Scene3D setContrast(float contrast) {
        this.contrast = Math.clamp(contrast, 0f, 4f);
        return this;
    }

    public Color getShadowTint() {
        return shadowTint;
    }

    /**
     * Multiplies the dark parts of the picture by a colour (white, no change, by default): a teal or blue here is the
     * cold shadows of a neon street. The tint fades into the {@link #setHighlightTint highlight tint} with brightness.
     * Only the colour's red, green and blue count.
     */
    public Scene3D setShadowTint(Color tint) {
        this.shadowTint = tint == null ? Color.WHITE : tint;
        return this;
    }

    public Color getHighlightTint() {
        return highlightTint;
    }

    /**
     * Multiplies the bright parts of the picture by a colour (white, no change, by default): a warm magenta or orange
     * here, against teal shadows, is the cyberpunk split.
     */
    public Scene3D setHighlightTint(Color tint) {
        this.highlightTint = tint == null ? Color.WHITE : tint;
        return this;
    }

    public float getChromaticAberration() {
        return chromaticAberration;
    }

    /**
     * Splits red and blue apart toward the edges of the picture, like a cheap lens (0, off, by default). The value is how
     * far, as a share of the picture's width, the colours are pulled apart at a corner: 0.003 is subtle, 0.01 is loud.
     * The centre is untouched.
     */
    public Scene3D setChromaticAberration(float amount) {
        this.chromaticAberration = Math.clamp(amount, 0f, 0.05f);
        return this;
    }

    public float getVignette() {
        return vignette;
    }

    /**
     * Darkens the corners of the picture (0, off, by default; 0.4 is noticeable, 1 is heavy).
     */
    public Scene3D setVignette(float strength) {
        this.vignette = Math.clamp(strength, 0f, 2f);
        return this;
    }

    public float getLensFlare() {
        return lensFlare;
    }

    /**
     * What a camera's lens adds where something very bright is in the picture, such as the sun or an engine (0, off, by default; 1
     * is noticeable): ghosts of it on the other side of the middle, and a ring. It is made from the picture, so it goes away by
     * itself when something moves in front of the light, and when the light leaves the picture. How bright "very" is, is
     * {@link #setLensFlareThreshold}.
     */
    public Scene3D setLensFlare(float strength) {
        this.lensFlare = Math.clamp(strength, 0f, 8f);
        return this;
    }

    public float getLensFlareThreshold() {
        return lensFlareThreshold;
    }

    /**
     * How bright something has to be to flare (1.5 by default; 1 is white). Only what gives off or reflects more light than
     * white is above 1, so raise a sun's or an engine's glow rather than lowering this, which would have white walls flare.
     */
    public Scene3D setLensFlareThreshold(float threshold) {
        this.lensFlareThreshold = Math.clamp(threshold, 0f, 32f);
        return this;
    }

    public float getLensFlareStreak() {
        return lensFlareStreak;
    }

    /**
     * Adds a blue streak across each bright light to the {@link #setLensFlare lens flare}, as a widescreen film lens does (0, none,
     * by default; 1 is strong).
     */
    public Scene3D setLensFlareStreak(float strength) {
        this.lensFlareStreak = Math.clamp(strength, 0f, 4f);
        return this;
    }

    public float getMotionBlur() {
        return motionBlur;
    }

    /**
     * Smears what moves across the picture along its way, whether it moves or the camera does (0, off, by default). 0.5 is a film
     * camera's, 1 has the shutter open for a whole sixtieth of a second. The smear is as long at any frame rate, and never longer
     * than a twenty-fifth of the picture's height.
     * <p>
     * It costs a pass over the solid objects to find how each moved, which a temporal upscaler shares. See-through surfaces and
     * particles smear with what is behind them, and an animated skinned mesh with the camera's motion only. After a cut to another
     * place call {@link #resetTemporalHistory()}, or the first frame smears all the way there.
     */
    public Scene3D setMotionBlur(float strength) {
        this.motionBlur = Math.clamp(strength, 0f, 4f);
        return this;
    }

    public float getVolumetricLight() {
        return volumetricLight;
    }

    /**
     * Lets the air show the light that goes through it, as dust or mist does: beams from spot lights and windows, a glow round
     * lamps, and shadows through it behind whatever stands in the light (0, off, by default). The number is how much of the
     * light is caught for each unit it goes: 0.01 is a light haze in a hall, 0.05 is thick.
     * <p>
     * It is worked out at half the size, in steps from the camera to {@link #setVolumetricLightDistance a distance}, for the lights
     * that are shaded one by one: those that cast shadows and the few most important others. The rest of a scene with many
     * lights ({@link #setLightMode}) light no air. It adds light and darkens nothing; use {@link #setFog fog} for air that hides
     * what is far.
     */
    public Scene3D setVolumetricLight(float density) {
        this.volumetricLight = Math.clamp(density, 0f, 1f);
        return this;
    }

    public float getVolumetricLightDistance() {
        return volumetricLightDistance;
    }

    /**
     * How far from the camera {@link #setVolumetricLight light in the air} is worked out, in world units (60 by default). The steps
     * are spread over it, so a shorter one is finer: match it to the size of the place.
     */
    public Scene3D setVolumetricLightDistance(float distance) {
        this.volumetricLightDistance = Math.clamp(distance, 1f, 10_000f);
        return this;
    }

    public float getVolumetricLightDirectionality() {
        return volumetricLightDirectionality;
    }

    /**
     * How much the air throws light on the way it was going (0.6 by default): 0 throws it evenly every way, 0.9 shows it almost
     * only when looking toward the light.
     */
    public Scene3D setVolumetricLightDirectionality(float amount) {
        this.volumetricLightDirectionality = Math.clamp(amount, 0f, 0.95f);
        return this;
    }

    public float getAmbientOcclusion() {
        return ambientOcclusion;
    }

    /**
     * Darkens creases, corners and the gaps under things, where light would not reach (0, off, by default; try 0.5 to 1).
     * It is screen-space: it looks at the depth of what the camera sees, so it needs no setup but also can't see what is
     * behind an object or off screen, and a thin object in front of a far wall can leave a faint halo.
     * <p>
     * It is applied to the finished picture, so it darkens direct light as well as ambient light, and a moderate strength
     * looks better than a high one. It costs a second pass over the scene's solid objects and a few full-screen passes; see
     * {@link #setBloom} for what the offscreen picture means for anti-aliasing. Transparent surfaces and lines are not part
     * of it.
     */
    public Scene3D setAmbientOcclusion(float strength) {
        this.ambientOcclusion = Math.clamp(strength, 0f, 4f);
        return this;
    }

    public float getAmbientOcclusionRadius() {
        return ambientOcclusionRadius;
    }

    /**
     * How far, in world units, occlusion reaches from a surface (0.5 by default). Match it to the size of the detail you
     * want grounded: 0.2 for the gaps between props, 1 for walls and furniture.
     */
    public Scene3D setAmbientOcclusionRadius(float radius) {
        this.ambientOcclusionRadius = Math.clamp(radius, 0.01f, 20f);
        return this;
    }

    /**
     * True when the scene needs the offscreen path (bloom, the look, lens effects or occlusion).
     */
    boolean usesPostProcessing() {
        return bloom > 0f || ambientOcclusion > 0f || rayTracedGlobalIllumination || pathTracing || chromaticAberration > 0f || vignette > 0f
                || lensFlare > 0f || motionBlur > 0f || volumetricLight > 0f
                || saturation != 1f || contrast != 1f || !isWhite(shadowTint) || !isWhite(highlightTint)
                || renderScale < 1f || upscaler != null;
    }

    /**
     * How big the scene is drawn compared to the picture it is shown in, from 0.25 to 1 (1 by default). Below 1 the scene is
     * drawn at that share of the width and height (0.5 draws a quarter of the pixels) and enlarged to the viewport: with
     * the {@link #setUpscaler upscaler}, if there is one, and otherwise smoothly, which is soft. The bloom, occlusion and
     * colour grade work at the full size, so the picture keeps its crisp effects. Turns on the offscreen drawing the
     * effects use.
     */
    public Scene3D setRenderScale(float scale) {
        this.renderScale = Math.max(0.25f, Math.min(1f, scale));
        return this;
    }

    public float getRenderScale() {
        return renderScale;
    }

    /**
     * What enlarges the scene when it is drawn smaller than it is shown ({@link #setRenderScale}), and cleans up its edges
     * from one frame to the next; null (the default) for none. Take one from {@link me.piitex.engine.render3d.upscale.Upscalers}.
     * <p>
     * A temporal upscaler moves the camera by a fraction of a pixel every frame, so the picture a viewport shows is made
     * from several frames, which it needs the scene to draw without multisampling for, and a second pass of the solid objects
     * to find how far each pixel has moved. Even at a render scale of 1 it is worth using, as anti-aliasing. With one, the
     * viewport's {@link Viewport3D#setSamples samples} are not used.
     */
    public Scene3D setUpscaler(UpscalerProvider upscaler) {
        if (this.upscaler != upscaler) temporalResets++;
        this.upscaler = upscaler;
        return this;
    }

    public UpscalerProvider getUpscaler() {
        return upscaler;
    }

    /**
     * Drops what a temporal upscaler remembers of the frames before, so the next one is drawn from itself alone: call it
     * when the camera jumps somewhere else (a cut, a teleport), or the old place smears into the new one for a moment.
     */
    public void resetTemporalHistory() {
        temporalResets++;
    }

    /**
     * How many times the history has been asked to be dropped; a place that draws the scene drops its own when this is not
     * the number it saw last, so every viewport that shows the scene does.
     */
    int temporalResets() {
        return temporalResets;
    }

    private static boolean isWhite(Color c) {
        return c.getR() == 1f && c.getG() == 1f && c.getB() == 1f;
    }

    public float getShadowBias() {
        return shadowBias;
    }

    /**
     * Scales the offset that stops a surface from shadowing itself (1 by default). Raise it if a lit surface shows
     * stripes, lower it if shadows float away from what casts them.
     */
    public Scene3D setShadowBias(float bias) {
        this.shadowBias = Math.max(0f, bias);
        return this;
    }

    /**
     * Registers a player, which then advances once per frame, before the update handler.
     */
    public Scene3D animate(AnimationPlayer player) {
        if (!animators.contains(player)) animators.add(player);
        return this;
    }

    public Scene3D stopAnimating(AnimationPlayer player) {
        animators.remove(player);
        return this;
    }

    /**
     * Registers a blinking-light animation, which then advances once per frame, after the animation players and before
     * the update handler. While one is playing the scene asks its viewport for frames, so the lights keep blinking even
     * in a viewport that is not {@linkplain Viewport3D#setContinuous continuous}.
     */
    public Scene3D animate(LightAnimation animation) {
        if (!lightAnimations.contains(animation)) lightAnimations.add(animation);
        return this;
    }

    public Scene3D stopAnimating(LightAnimation animation) {
        lightAnimations.remove(animation);
        return this;
    }

    /**
     * The most times a second a registered screen is drawn again.
     */
    public static final float SCREEN_REFRESH_RATE = 30f;

    /**
     * Registers a screen, which the scene then draws again up to {@link #SCREEN_REFRESH_RATE} times a second, before the
     * update handler, so a clock or a hover on it shows without the game calling {@link UiScreen#refresh}. A scene loaded
     * from a file by {@code Scene3DFile.load} registers the screens its materials have. Pointing, pressing and typing
     * are still the game's to send to the screen. The scene does not close a screen.
     */
    public Scene3D addScreen(UiScreen screen) {
        if (!screens.contains(screen)) screens.add(screen);
        return this;
    }

    public Scene3D removeScreen(UiScreen screen) {
        screens.remove(screen);
        return this;
    }

    /**
     * The screens the scene draws again by itself, in the order they were added.
     */
    public List<UiScreen> screens() {
        return java.util.Collections.unmodifiableList(screens);
    }

    /**
     * The nearest thing the ray hits, or null. Only visible nodes with a mesh are tested, and a triangle that faces away
     * from the ray is skipped unless its material is double-sided, so a click goes through what you can't see. A node
     * is skipped when {@link Node3D#setPickable} is off.
     * <p>
     * Call it from the render thread or while the scene isn't drawing, as with any change to the scene. Each mesh keeps
     * a hierarchy of boxes (built the first time it is picked), so a ray tests only the triangles near its path. A
     * skinned mesh has no such hierarchy, because its shape changes with the pose: it is posed on the CPU and searched
     * afresh, which is fine for a click and not for thousands of rays per frame.
     */
    public Hit pick(Ray ray) {
        List<Hit> hits = pickAll(ray);
        return hits.isEmpty() ? null : hits.get(0);
    }

    /**
     * What is under a point of the picture, using the camera: {@code pick(camera().screenRay(...))}, limited to what the
     * camera can see. Pass a viewport's mouse position and size, in points from its top-left corner:
     * <pre>
     * public void clicked(double x, double y) {
     *     Hit hit = scene.pick(x, y, view.getWidth(), view.getHeight());
     * }
     * </pre>
     */
    public Hit pick(double x, double y, double width, double height) {
        List<Hit> hits = new ArrayList<>();
        Picking.cast(root, Mat4.identity(), camera.screenRay(x, y, width, height), camera.getFar(), hits);
        hits.sort((a, b) -> Float.compare(a.distance(), b.distance()));
        return hits.isEmpty() ? null : hits.get(0);
    }

    /**
     * Everything the ray hits, one {@link Hit} per node (its nearest), nearest first. For picking through glass or
     * listing what is stacked under the mouse.
     */
    public List<Hit> pickAll(Ray ray) {
        List<Hit> hits = new ArrayList<>();
        Picking.cast(root, Mat4.identity(), ray, Float.POSITIVE_INFINITY, hits);
        hits.sort((a, b) -> Float.compare(a.distance(), b.distance()));
        return hits;
    }

    public PhysicsWorld getPhysics() {
        return physics;
    }

    /**
     * A physics world to run once per frame, after the animations (so an animated node can push bodies) and before the
     * update handler (so it sees where the bodies ended up). Null, the default, runs none.
     */
    public Scene3D setPhysics(PhysicsWorld physics) {
        this.physics = physics;
        return this;
    }

    public Scene3D setUpdateHandler(UpdateHandler updateHandler) {
        this.updateHandler = updateHandler;
        return this;
    }

    /**
     * Uploads the node's meshes and textures, and its descendants', to the GPU over the next frames instead of all in the
     * frame that first draws them. Add the model hidden ({@link Node3D#setVisible}) or leave it out of the scene, call
     * this, and show it when {@link Preload#isDone} or {@link Preload#onDone} says it is ready. Hidden nodes are
     * included. Call it on the render thread; for a model loaded on a worker, from the result callback.
     */
    public Preload preload(Node3D root) {
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        List<Object> items = new ArrayList<>();
        root.traverse(node -> {
            if (node.getMesh() != null && seen.put(node.getMesh(), true) == null) {
                items.add(node.getMesh());
                LodChain lods = node.getMesh().getLods();
                if (lods != null) {
                    for (int i = 1; i < lods.size(); i++) if (seen.put(lods.level(i).mesh(), true) == null) items.add(lods.level(i).mesh());
                }
            }
            if (node.getParticles() != null) {
                TextureData sheet = node.getParticles().getEffect().getTexture();
                if (sheet != null && seen.put(sheet, true) == null) items.add(sheet);
            }
            Material m = node.getMaterial();
            if (m == null) return;
            for (TextureData t : new TextureData[]{m.getTexture(), m.getNormalTexture(), m.getMetallicRoughnessTexture(),
                    m.getOcclusionTexture(), m.getEmissiveTexture(), m.getHeightTexture(), m.getShaderTexture()}) {
                if (t != null && seen.put(t, true) == null) items.add(t);
            }
        });
        return queue(items);
    }

    /**
     * Uploads a skybox's pictures over the next frames, like {@link #preload(Node3D)}. A gradient sky has none.
     */
    public Preload preload(Skybox skybox) {
        return queue(skybox == null || skybox.kind == Skybox.Kind.GRADIENT ? List.of() : List.of(skybox));
    }

    private Preload queue(List<Object> items) {
        Preload preload = new Preload(items);
        if (!items.isEmpty()) preloads.add(preload);
        return preload;
    }

    /**
     * The most time in milliseconds a frame spends on {@link #preload uploads}, 4 by default. A frame always does at
     * least one item, so one very large mesh or texture still takes its whole time in one frame.
     */
    public float getPreloadBudget() {
        return preloadBudget;
    }

    public Scene3D setPreloadBudget(float milliseconds) {
        this.preloadBudget = Math.max(0f, milliseconds);
        return this;
    }

    /**
     * The time in seconds the material shaders are given; it starts again every hour, while a float still counts it finely.
     */
    float time() {
        return (float) clock;
    }

    @Override
    public boolean needsFrames() {
        if (!preloads.isEmpty()) return true;
        for (LightAnimation animation : lightAnimations) {
            if (animation.isPlaying()) return true;
        }
        return Particles3D.any() && hasParticles(root);
    }

    private static boolean hasParticles(Node3D node) {
        if (node.getParticles() != null && node.getParticles().active()) return true;
        for (Node3D child : node.getChildren()) if (hasParticles(child)) return true;
        return false;
    }

    private static void updateParticles(Node3D node, Mat4 parentWorld, boolean shown, float delta) {
        Mat4 world = parentWorld.mul(node.localMatrix());
        shown &= node.isVisible();
        if (node.getParticles() != null) node.getParticles().update(delta, world, shown);
        for (Node3D child : node.getChildren()) updateParticles(child, world, shown, delta);
    }

    private void runPreloads(GpuDevice device, Shared shared) {
        long deadline = System.nanoTime() + (long) (preloadBudget * 1_000_000f);
        boolean any = false;
        for (Preload preload : preloads) {
            int at = preload.next(device);
            while (at < preload.getTotal() && (!any || System.nanoTime() < deadline)) {
                shared.renderer.preload(preload.item(at), getEnvironmentLighting() > 0f);
                at++;
                any = true;
            }
            preload.advance(device, at);
            if (at < preload.getTotal()) break; // the budget is spent; later ones wait their turn
        }
        for (Preload preload : preloads) {
            if (preload.complete(renderers.keySet())) preloads.remove(preload);
        }
    }

    @Override
    public void init(GpuDevice device) {
        Shared shared = renderers.get(device);
        if (shared == null) {
            shared = new Shared(new SceneRenderer(device));
            renderers.put(device, shared);
        }
        shared.users++;
    }

    @Override
    public void render(GpuDevice device, RenderTarget target, float delta) {
        Shared shared = renderers.get(device);
        if (shared == null) throw new IllegalStateException("The scene was drawn before it was initialised for this device");
        // Several viewports can show the scene in one frame; only the first runs the update.
        long frame = device.frameNumber();
        if (shared.updatedFrame != frame) {
            if (!preloads.isEmpty()) runPreloads(device, shared);
            clock = (clock + delta) % 3600.0;
            for (AnimationPlayer player : new ArrayList<>(animators)) player.update(delta);
            for (LightAnimation animation : lightAnimations) animation.update(delta);
            if (physics != null) physics.update(delta);
            if (!screens.isEmpty()) {
                screenClock += delta;
                if (screenClock >= 1f / SCREEN_REFRESH_RATE) {
                    for (UiScreen screen : screens) screen.refresh(screenClock);
                    screenClock = 0f;
                }
            }
            if (updateHandler != null) updateHandler.update(this, delta);
            // After everything that moves nodes, so a trail starts where its ship is drawn.
            if (Particles3D.any()) updateParticles(root, Mat4.identity(), true, delta);
        }
        shared.updatedFrame = frame;
        shared.renderer.render(this, target, delta);
    }

    @Override
    public void dispose(GpuDevice device) {
        Shared shared = renderers.get(device);
        if (shared != null && --shared.users <= 0) {
            renderers.remove(device);
            shared.renderer.close();
        }
    }
}
