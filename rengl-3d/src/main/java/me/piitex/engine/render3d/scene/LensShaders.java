package me.piitex.engine.render3d.scene;

/**
 * The GLSL of the full-screen passes behind {@link Scene3D#setLensFlare}, {@link Scene3D#setMotionBlur} and
 * {@link Scene3D#setVolumetricLight}. Each has the uniform block and first texture of {@link PostPass}'s own passes.
 */
final class LensShaders {
    private LensShaders() {
    }

    private static final String HEAD = """
            #version 450
            layout(set = 0, binding = 0) uniform Post {
                vec4 a;
                vec4 b;
                vec4 c;
                vec4 d;
            };
            layout(set = 0, binding = 1) uniform sampler2D src;
            layout(location = 0) out vec4 outColor;
            """;

    /**
     * What is brighter than the threshold (a.z), at a quarter of the size: the mean of the sixteen pixels under each one, so a
     * small sun does not blink as it moves. b.xy is one over the full size.
     */
    static final String FLARE_BRIGHT = HEAD + """
            void main() {
                vec2 uv = gl_FragCoord.xy * a.xy;
                vec3 sum = vec3(0.0);
                for (int y = -1; y <= 1; y += 2) {
                    for (int x = -1; x <= 1; x += 2) {
                        vec3 c = min(texture(src, uv + vec2(float(x), float(y)) * b.xy).rgb, vec3(64.0));
                        float peak = max(c.r, max(c.g, c.b));
                        // Levels off toward 8, so a sun a hundred times brighter than white does not wash the picture out.
                        float over = max(peak - a.z, 0.0);
                        sum += c / max(peak, 1e-4) * over / (1.0 + over / 8.0);
                    }
                }
                outColor = vec4(sum * 0.25, 1.0);
            }
            """;

    /**
     * What a lens makes of the bright parts: ghosts of them through the middle of the picture, a ring, and a streak across.
     * a.xy is one over the size, a.z the width of the picture over its height, a.w the strength of the streak.
     */
    static final String FLARE = HEAD + """
            vec3 bright(vec2 at) {
                vec2 inside = step(vec2(0.0), at) * step(at, vec2(1.0));
                return texture(src, at).rgb * inside.x * inside.y;
            }
            // Fades out toward the edge of the picture, so a ghost does not end at a line as its light leaves.
            float reach(vec2 at) {
                vec2 m = abs(at - 0.5) * 2.0;
                return smoothstep(1.0, 0.6, max(m.x, m.y));
            }
            vec3 ghost(vec2 off, float scale, vec3 tint) {
                // The colours land in slightly different places, as through glass.
                vec2 r = 0.5 + off * scale * 0.985, g = 0.5 + off * scale, b = 0.5 + off * scale * 1.015;
                return vec3(bright(r).r, bright(g).g, bright(b).b) * tint * reach(g);
            }
            void main() {
                vec2 uv = gl_FragCoord.xy * a.xy;
                vec2 off = uv - 0.5;
                vec3 sum = ghost(off, -1.0, vec3(0.5, 0.7, 1.0)) * 0.10
                         + ghost(off, -0.55, vec3(0.6, 1.0, 0.7)) * 0.05
                         + ghost(off, -1.9, vec3(1.0, 0.6, 0.35)) * 0.12
                         + ghost(off, -3.4, vec3(0.5, 0.6, 1.0)) * 0.14
                         + ghost(off, 2.4, vec3(1.0, 0.8, 0.5)) * 0.10
                         + ghost(off, 5.0, vec3(0.7, 0.5, 1.0)) * 0.12;
                // The ring: light thrown a fixed way from its source, toward the middle.
                vec2 round = off * vec2(a.z, 1.0);
                float far = length(round);
                if (far > 1e-4) {
                    vec2 toward = -round / far * 0.42 / vec2(a.z, 1.0);
                    vec2 at = uv + toward;
                    float middle = 1.0 - smoothstep(0.0, 0.35, length((at - 0.5) * vec2(a.z, 1.0)));
                    sum += vec3(bright(uv + toward * 0.97).r, bright(at).g, bright(uv + toward * 1.03).b) * middle * 0.12;
                }
                if (a.w > 0.0) {
                    vec3 streak = vec3(0.0);
                    for (int i = -24; i <= 24; i++) {
                        float t = float(i) / 24.0;
                        streak += bright(uv + vec2(t * 0.35, 0.0)) * exp(-5.0 * abs(t));
                    }
                    sum += streak * vec3(0.45, 0.65, 1.0) * (a.w * 0.12);
                }
                outColor = vec4(sum, 1.0);
            }
            """;

    /**
     * The longest motion in each tile. src is the motion, in pixels; b.x is how many pixels a tile is across.
     */
    static final String MOTION_TILES = HEAD + """
            void main() {
                int tile = int(b.x + 0.5);
                ivec2 from = ivec2(gl_FragCoord.xy) * tile, last = textureSize(src, 0) - 1;
                vec2 most = vec2(0.0);
                float length2 = 0.0;
                for (int y = 0; y < tile; y++) {
                    for (int x = 0; x < tile; x++) {
                        vec2 v = texelFetch(src, min(from + ivec2(x, y), last), 0).xy;
                        float l = dot(v, v);
                        if (l > length2) { length2 = l; most = v; }
                    }
                }
                outColor = vec4(most, 0.0, 1.0);
            }
            """;

    /** The longest motion in each tile and the eight round it: what moves there may smear into this one. */
    static final String MOTION_AROUND = HEAD + """
            void main() {
                ivec2 at = ivec2(gl_FragCoord.xy), last = textureSize(src, 0) - 1;
                vec2 most = vec2(0.0);
                float length2 = 0.0;
                for (int y = -1; y <= 1; y++) {
                    for (int x = -1; x <= 1; x++) {
                        vec2 v = texelFetch(src, clamp(at + ivec2(x, y), ivec2(0), last), 0).xy;
                        float l = dot(v, v);
                        if (l > length2) { length2 = l; most = v; }
                    }
                }
                outColor = vec4(most, 0.0, 1.0);
            }
            """;

    /**
     * The picture smeared along the motion. a.xy is one over its size, a.zw one over the motion picture's; b.x what the motion is
     * multiplied by, b.y the longest a smear may be in the motion's pixels, b.zw the near and far plane.
     * <p>
     * Looks along the longest motion nearby. What it finds there counts if it is in front and its own smear reaches this pixel, or if
     * it is behind and this pixel's own smear lets it show, after McGuire's reconstruction filter: a moving ship smears over a
     * still wall, and a still one in front of a moving background keeps its edge.
     */
    static final String MOTION_BLUR = HEAD + """
            layout(set = 0, binding = 2) uniform sampler2D motionTex;
            layout(set = 0, binding = 3) uniform sampler2D depthTex;
            layout(set = 0, binding = 4) uniform sampler2D around;
            vec2 smear(vec2 v) {
                v *= b.x;
                float l = length(v);
                return l > b.y ? v * (b.y / l) : v;
            }
            float viewZ(vec2 uv) {
                float d = textureLod(depthTex, uv, 0.0).r;
                return b.z * b.w / max(b.w - d * (b.w - b.z), 1e-6);
            }
            float cone(float dist, float half_) { return clamp(1.0 - dist / max(half_, 1e-4), 0.0, 1.0); }
            float cylinder(float dist, float half_) { return 1.0 - smoothstep(0.95 * half_, 1.05 * half_ + 1e-4, dist); }
            void main() {
                vec2 uv = gl_FragCoord.xy * a.xy;
                vec3 here = textureLod(src, uv, 0.0).rgb;
                vec2 span = smear(textureLod(around, uv, 0.0).xy);
                float spanLength = length(span);
                if (spanLength < 0.5) {
                    outColor = vec4(here, 1.0);
                    return;
                }
                float z = viewZ(uv);
                float mine = 0.5 * length(smear(textureLod(motionTex, uv, 0.0).xy));
                float weight = 1.0 / max(mine, 0.5);
                vec3 sum = here * weight;
                float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5;
                const int TAPS = 15;
                for (int i = 0; i < TAPS; i++) {
                    if (i == TAPS / 2) continue;
                    float t = (float(i) + noise + 0.5) / float(TAPS) - 0.5;
                    vec2 at = uv + span * t * a.zw;
                    if (at.x < 0.0 || at.y < 0.0 || at.x > 1.0 || at.y > 1.0) continue;
                    float dist = abs(t) * spanLength;
                    float zThere = viewZ(at);
                    float theirs = 0.5 * length(smear(textureLod(motionTex, at, 0.0).xy));
                    // How surely it is in front of this pixel or behind it: both count in part when they are about as far.
                    float gap = (zThere - z) / (0.05 * min(z, zThere));
                    float front = clamp(1.0 - gap, 0.0, 1.0), behind = clamp(1.0 + gap, 0.0, 1.0);
                    float w = front * cone(dist, theirs) + behind * cone(dist, mine) + cylinder(dist, theirs) * cylinder(dist, mine) * 2.0;
                    sum += textureLod(src, at, 0.0).rgb * w;
                    weight += w;
                }
                outColor = vec4(sum / weight, 1.0);
            }
            """;

    /**
     * Smooths the light in the air along one direction, b.xy, without mixing what is at different distances (in alpha).
     */
    static final String SHAFT_BLUR = HEAD + """
            void main() {
                vec2 uv = gl_FragCoord.xy * a.xy;
                vec4 here = textureLod(src, uv, 0.0);
                vec3 sum = here.rgb;
                float weight = 1.0;
                for (int i = 1; i <= 4; i++) {
                    float w = exp(-0.12 * float(i * i));
                    for (int side = -1; side <= 1; side += 2) {
                        vec4 there = textureLod(src, uv + b.xy * float(i * side), 0.0);
                        float same = w * max(1.0 - abs(there.a - here.a) / (0.1 * here.a), 0.0);
                        sum += there.rgb * same;
                        weight += same;
                    }
                }
                outColor = vec4(sum / weight, here.a);
            }
            """;

    /**
     * The end of the shader that adds up the light in the air, after the scene shader's own light and shadow functions: steps
     * from the camera to what is solid, asking at each what light arrives. The distance goes in alpha for the passes after.
     */
    static final String SHAFTS = """
            layout(set = 0, binding = 1) uniform sampler2D solidDepth;
            layout(set = 0, binding = 20) uniform Shafts {
                vec4 marchSize;  // one over this picture's size, the density, how far to go
                vec4 marchRight; // the camera's right, as long as half the picture is wide at a distance of 1; the way light is thrown
                vec4 marchUp;    // and its up; a number for the pattern, which changes where frames are blended
            };
            void main() {
                vec2 uv = gl_FragCoord.xy * marchSize.xy;
                ivec2 size = textureSize(solidDepth, 0);
                float code = dot(texelFetch(solidDepth, clamp(ivec2(uv * vec2(size)), ivec2(0), size - 1), 0).rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0));
                float solid = code >= 0.9999 ? 60000.0 : sceneInfo.y + code * (sceneInfo.z - sceneInfo.y);
                vec2 ndc = vec2(uv.x * 2.0 - 1.0, (uv.y * 2.0 - 1.0) * screen.z);
                vec3 ray = cameraFwd.xyz + marchRight.xyz * ndc.x + marchUp.xyz * ndc.y;
                float stretch = length(ray);
                vec3 dir = ray / stretch;
                float end = min(solid * stretch, marchSize.w);
                const int STEPS = 28;
                float stepLength = end / float(STEPS);
                vec2 cell = gl_FragCoord.xy + 5.588238 * marchUp.w;
                float start = fract(52.9829189 * fract(dot(cell, vec2(0.06711056, 0.00583715))));
                float g = marchRight.w;
                int count = int(params.x);
                vec3 sum = vec3(0.0);
                for (int s = 0; s < STEPS; s++) {
                    float t = (float(s) + start) * stepLength;
                    vec3 at = cameraPos.xyz + dir * t;
                    vec3 arrives = vec3(0.0);
                    for (int i = 0; i < """ + Scene3D.MAX_LIGHTS + """
            ; i++) {
                        if (i >= count) break;
                        vec3 l;
                        float atten = lightAt(i, at, l);
                        if (atten <= 0.0) continue;
                        if (lightShadow[i].y > 0.5) atten *= shadowFor(i, at, l, l);
                        // Henyey and Greenstein's phase function, 1 all round when g is 0.
                        float k = 1.0 + g * g - 2.0 * g * dot(dir, l);
                        arrives += lightColor[i].rgb * (atten * (1.0 - g * g) / (k * sqrt(k)));
                    }
                    sum += arrives * exp(-marchSize.z * t);
                }
                // Exposed here, as the picture it is added to is.
                vec3 light = sum * stepLength * marchSize.z * fogParams.y;
                outColor = vec4(min(light, vec3(60000.0)), min(solid, 60000.0));
            }
            """;
}
