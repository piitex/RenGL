package me.piitex.engine.render3d.scene;

/**
 * The GLSL of {@link Particles3D}: a square for each particle, turned to the camera, with its frame of the sheet on it, faded where
 * it comes close to a solid surface or to the camera. It is fogged and exposed like the scene's own surfaces.
 */
final class ParticleShaders {
    private ParticleShaders() {
    }

    /** The binding of the picture, which is where the scene's shader has a material's. */
    static final int TEXTURE_BINDING = 2;

    static final String VERTEX = "#version 450\n" + """
            layout(location = 0) in vec2 aCorner; // -1 to 1
            layout(location = 1) in vec4 iPlace;  // where, and how wide
            layout(location = 2) in vec4 iColor;  // linear light, and alpha
            layout(location = 3) in vec4 iFrame;  // the turn, the frame, the next one, how far between them
            layout(location = 4) in vec4 iStreak; // the way it is drawn out, and 1 where its light is added
            layout(location = 5) in vec4 iSheet;  // columns, rows, softness
            """ + SceneShaders.FRAME_BLOCK + """
            layout(location = 0) out vec3 vWorldPos;
            layout(location = 1) out vec2 vCell;
            layout(location = 2) flat out vec4 vColor;
            layout(location = 3) flat out vec4 vFrame;
            layout(location = 4) flat out vec4 vSheet;
            void main() {
                vec3 fwd = cameraFwd.xyz;
                // The first row of the view-projection is the camera's right, scaled; a jittered one has a little of the forward in it.
                vec3 right = vec3(viewProj[0][0], viewProj[1][0], viewProj[2][0]);
                right = normalize(right - fwd * dot(right, fwd));
                vec3 up = cross(right, fwd);
                float r = 0.5 * iPlace.w;
                vec3 at = iPlace.xyz;
                vec3 streak = iStreak.xyz - fwd * dot(iStreak.xyz, fwd);
                float len = length(streak);
                if (len > 1e-5) {
                    // Drawn out behind the particle, which is at the front end.
                    vec3 along = streak / len;
                    vec3 across = cross(along, fwd);
                    at += along * (aCorner.y * (r + 0.5 * len) - 0.5 * len) + across * (aCorner.x * r);
                } else {
                    float c = cos(iFrame.x), s = sin(iFrame.x);
                    vec2 p = vec2(c * aCorner.x - s * aCorner.y, s * aCorner.x + c * aCorner.y) * r;
                    at += right * p.x + up * p.y;
                }
                vWorldPos = at;
                vCell = vec2(aCorner.x * 0.5 + 0.5, 0.5 - aCorner.y * 0.5);
                vColor = iColor;
                vFrame = vec4(iFrame.yzw, iStreak.w);
                vSheet = iSheet;
                gl_Position = viewProj * vec4(at, 1.0);
            }
            """;

    static final String FRAGMENT = "#version 450\n" + """
            layout(location = 0) in vec3 vWorldPos;
            layout(location = 1) in vec2 vCell;
            layout(location = 2) flat in vec4 vColor;
            layout(location = 3) flat in vec4 vFrame;
            layout(location = 4) flat in vec4 vSheet;
            """ + SceneShaders.FRAME_BLOCK + SceneShaders.SCENE_DISTANCE + SceneShaders.TONE_MAP + """
            layout(set = 0, binding = 2) uniform sampler2D sheet;
            layout(location = 0) out vec4 outColor;
            vec4 frameAt(float number, vec2 cell, vec2 dx, vec2 dy) {
                // Half a texel in from the edge of the frame, so its neighbours don't show at the border.
                vec2 inset = 0.5 * vSheet.xy / vec2(textureSize(sheet, 0));
                cell = clamp(cell, inset, 1.0 - inset);
                vec2 corner = vec2(mod(number, vSheet.x), floor(number / vSheet.x));
                return textureGrad(sheet, (corner + cell) / vSheet.xy, dx, dy);
            }
            void main() {
                vec2 dx = dFdx(vCell) / vSheet.xy, dy = dFdy(vCell) / vSheet.xy;
                vec4 tex = mix(frameAt(vFrame.x, vCell, dx, dy), frameAt(vFrame.y, vCell, dx, dy), vFrame.z);
                vec3 lit = pow(tex.rgb, vec3(2.2)) * vColor.rgb;
                float alpha = tex.a * vColor.a;
                if (vSheet.z > 0.0) {
                    float here = dot(vWorldPos - cameraPos.xyz, cameraFwd.xyz);
                    alpha *= smoothstep(0.0, 1.0, (sceneDistance() - here) / vSheet.z);
                    // And as the camera flies through it, so it does not pop at the near plane.
                    alpha *= clamp((here - sceneInfo.y) / vSheet.z, 0.0, 1.0);
                }
                if (alpha <= 0.0) discard;
                if (fog.a > 0.0) {
                    float height = 0.5 * (cameraPos.y + vWorldPos.y);
                    float k = length(cameraPos.xyz - vWorldPos) * fog.a * exp(-fogParams.x * max(height, 0.0));
                    float amount = 1.0 - exp(-k * k);
                    lit = vFrame.w > 0.5 ? lit * (1.0 - amount) : mix(lit, fog.rgb, amount);
                }
                vec3 exposed = lit * fogParams.y;
                outColor = fogParams.w > 0.5 ? vec4(min(exposed, vec3(65000.0)), alpha)
                        : vec4(pow(toneMap(exposed, int(fogParams.z + 0.5)), vec3(1.0 / 2.2)), alpha);
            }
            """;
}
