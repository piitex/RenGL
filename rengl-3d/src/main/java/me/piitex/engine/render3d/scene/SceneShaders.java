package me.piitex.engine.render3d.scene;

import me.piitex.engine.render3d.SoftRayShaders;

import java.util.List;

/**
 * The scene renderer's GLSL. One vertex and one fragment shader cover every material: classic or physically based
 * shading and unlit surfaces are chosen per draw from the instance data, so there is one program per kind of geometry
 * (static or skinned) and render state, not one per material.
 * <p>
 * Binding numbers are shared by every program: 0 is the frame block, 1 the joint matrices (skinned programs), 2 to 6
 * the material's textures (base colour, normal, metallic-roughness, occlusion, emissive), 7 the shadow map and 8 the
 * environment (the skybox, in programs that light from it). Programs that blend a mesh's blend shapes on the GPU also
 * read 9, the shapes' offsets as a texture, and 10, the shapes in use and their weights.
 */
final class SceneShaders {
    private SceneShaders() {
    }

    /**
     * Floats per instance in the instance stream: nine vec4s (the model matrix, the tint, the material's parameters, and the
     * texture transform). The normal matrix is worked out from the model matrix in the vertex shader.
     */
    static final int INSTANCE_FLOATS = 36;

    /**
     * The shadow views one frame can hold: up to {@link Scene3D#MAX_SHADOW_LIGHTS} lights of six (a point light's sides).
     */
    static final int MAX_SHADOW_VIEWS = Scene3D.MAX_SHADOW_LIGHTS * 6;
    /**
     * Bytes of one shadow view in the frame block: a matrix, the tile's place in the atlas, and the offsets.
     */
    static final int SHADOW_VIEW_BYTES = 96;

    static final int FLAG_NORMAL_MAP = 1;
    static final int FLAG_RECEIVE_SHADOW = 2;
    /**
     * The material's texture slots that read the second set of texture coordinates instead of the first, one bit each
     * from this one up: base colour, normal, metallic-roughness, occlusion, emissive.
     */
    static final int FLAG_UV1_SHIFT = 2;
    /**
     * A material's height map is on when the bits from here up, which hold its depth in thousandths of a unit, are not 0. The
     * slots' coordinate bits end at bit 7, and a float holds a whole number up to 2^24, which leaves room for a depth of 32.
     */
    static final int FLAG_HEIGHT_SHIFT = 8;
    static final int FLAG_HEIGHT_UNITS = 1000;
    /** The binding of a material's height map, after the ray tracing and light bounce bindings, which stay clear of the material's own. */
    static final int HEIGHT_BINDING = 19;

    /** In a record's additive and level of detail number ({@code iExtra2.y}), above both: the mesh is a decal. */
    static final int DECAL_BIT = 1 << 13;

    static final int MODE_CLASSIC = 0;
    static final int MODE_PBR = 1;
    static final int MODE_UNLIT = 2;

    /**
     * Per-vertex attributes at locations 0 to 2; instance attributes follow at 3 to 11, a second set of texture coordinates
     * at 12, and skin attributes at 14 and 15.
     */
    private static final String INPUTS = """
            layout(location = 0) in vec3 aPos;
            layout(location = 1) in vec3 aNormal;
            layout(location = 2) in vec2 aUv;
            layout(location = 3) in vec4 iModel0;
            layout(location = 4) in vec4 iModel1;
            layout(location = 5) in vec4 iModel2;
            layout(location = 6) in vec4 iModel3;
            layout(location = 7) in vec4 iTint;
            layout(location = 8) in vec4 iParams;
            layout(location = 9) in vec4 iExtra;
            layout(location = 10) in vec4 iExtra2;
            layout(location = 11) in vec4 iUv;
            """;

    private static final String UV2_INPUT = """
            layout(location = 12) in vec2 aUv2;
            """;

    /**
     * The material's texture transform: scale, then turn (its cosine and sine are in the record), then offset.
     */
    private static final String UV_TRANSFORM = """
            vec2 transformUv(vec2 uv) {
                vec2 s = uv * iUv.zw;
                return vec2(iExtra2.z * s.x + iExtra2.w * s.y, -iExtra2.w * s.x + iExtra2.z * s.y) + iUv.xy;
            }
            """;

    private static final String SKIN_INPUTS = """
            layout(location = 14) in vec4 aJoints;
            layout(location = 15) in vec4 aWeights;
            layout(set = 0, binding = 1) uniform Joints { mat4 joints[""" + Skin.MAX_JOINTS + """
            ]; };
            """;

    /**
     * Most blend shapes one draw can mix on the GPU; a node with more shapes switched on is blended on the CPU.
     */
    static final int MAX_ACTIVE_MORPHS = 16;
    /**
     * Bytes of the morph block: one vec4 of facts, then a vec4 per shape in use.
     */
    static final int MORPH_BLOCK_SIZE = 16 * (1 + MAX_ACTIVE_MORPHS);

    /**
     * The blend shapes' offsets, two texels (position, then normal change) for each shape and vertex, a shape's vertices
     * one after the other, laid out in rows of {@code morphInfo.z} texels. {@code morphInfo} is the number of shapes in
     * use, the mesh's vertex count, the row width, and 1 when a shape changes normals; each of {@code morphSlots} is a
     * shape's number and its weight.
     */
    private static final String MORPH_INPUTS = """
            layout(set = 0, binding = 9) uniform sampler2D morphTexture;
            layout(set = 0, binding = 10) uniform Morph { vec4 morphInfo; vec4 morphSlots[""" + MAX_ACTIVE_MORPHS + """
            ]; };
            """;

    /**
     * Declares {@code mPos} and {@code mNormal}, the vertex as the mesh has it with its blend shapes mixed in when the
     * program has them. Skinning and the model matrix act on these.
     */
    private static String morphed(boolean morph) {
        if (!morph) return """
                vec3 mPos = aPos;
                vec3 mNormal = aNormal;
                """;
        return """
                vec3 mPos = aPos;
                vec3 mNormal = aNormal;
                int rowWidth = int(morphInfo.z);
                for (int k = 0; k < int(morphInfo.x); k++) {
                    int texel = (int(morphSlots[k].x) * int(morphInfo.y) + gl_VertexIndex) * 2;
                    ivec2 at = ivec2(texel % rowWidth, texel / rowWidth);
                    mPos += morphSlots[k].y * texelFetch(morphTexture, at, 0).xyz;
                    if (morphInfo.w > 0.5) mNormal += morphSlots[k].y * texelFetch(morphTexture, at + ivec2(1, 0), 0).xyz;
                }
                if (morphInfo.w > 0.5 && dot(mNormal, mNormal) > 1e-16) mNormal = normalize(mNormal);
                """;
    }

    static final String FRAME_BLOCK = """
            struct ShadowView {
                mat4 viewProj;
                vec4 rect;
                vec4 params;
            };
            layout(set = 0, binding = 0) uniform Frame {
                mat4 viewProj;
                vec4 cameraPos;
                vec4 cameraFwd; // w: the bias added to every texture's level of detail, negative while drawing below the display size
                vec4 ambient;
                vec4 params;
                vec4 shadowGlobal;
                vec4 lightVec[""" + Scene3D.MAX_LIGHTS + """
            ];
                vec4 lightColor[""" + Scene3D.MAX_LIGHTS + """
            ];
                vec4 lightDir[""" + Scene3D.MAX_LIGHTS + """
            ];
                vec4 lightCone[""" + Scene3D.MAX_LIGHTS + """
            ];
                vec4 lightShape[""" + Scene3D.MAX_LIGHTS + """
            ];
                vec4 lightShadow[""" + Scene3D.MAX_LIGHTS + """
            ];
                vec4 lightSplits[""" + Scene3D.MAX_LIGHTS + """
            ];
                ShadowView views[""" + MAX_SHADOW_VIEWS + """
            ];
                vec4 fog;
                vec4 fogParams;
                vec4 envParams;
                vec4 envSh[9];
                vec4 envTop;
                vec4 envHorizon;
                vec4 envBottom;
                vec4 sceneInfo; // the scene's time in seconds, the near plane, the far plane
                vec4 screen;    // one over the picture's size, and +1 where its rows run bottom-up (OpenGL), -1 where they run top-down
            };
            """;

    /**
     * The scene's own vertex shader. {@code skinned} adds the joint blend, which replaces the instance's model matrix.
     */
    static String vertex(boolean skinned, boolean uv2, boolean morph) {
        return vertex(skinned, uv2, morph, false);
    }

    /**
     * The same, and with {@code local} the fragment shader is given the place in the mesh's own space too, for a
     * {@link MaterialShader}.
     */
    static String vertex(boolean skinned, boolean uv2, boolean morph, boolean local) {
        return "#version 450\n" + INPUTS + (uv2 ? UV2_INPUT : "") + (skinned ? SKIN_INPUTS : "") + (morph ? MORPH_INPUTS : "") + UV_TRANSFORM + FRAME_BLOCK + """
                layout(location = 0) out vec3 vWorldPos;
                layout(location = 1) out vec3 vNormal;
                layout(location = 2) out vec2 vUv;
                layout(location = 3) flat out vec4 vTint;
                layout(location = 4) flat out vec4 vParams;
                layout(location = 5) flat out vec4 vExtra;
                layout(location = 6) flat out vec4 vExtra2;
                layout(location = 7) out vec2 vUv1;
                """ + (local ? "layout(location = 8) out vec3 vLocalPos;\n" : "") + """
                void main() {
                """ + morphed(morph) + (local ? "vLocalPos = mPos;\n" : "") + (skinned ? """
                    mat4 skin = aWeights.x * joints[int(aJoints.x)] + aWeights.y * joints[int(aJoints.y)]
                              + aWeights.z * joints[int(aJoints.z)] + aWeights.w * joints[int(aJoints.w)];
                    vec4 world = skin * vec4(mPos, 1.0);
                    vNormal = mat3(skin) * mNormal;
                """ : """
                    mat4 model = mat4(iModel0, iModel1, iModel2, iModel3);
                    vec4 world = model * vec4(mPos, 1.0);
                    // The inverse transpose keeps normals square to the surface under stretching.
                    mat3 m3 = mat3(model);
                    vNormal = (abs(determinant(m3)) < 1e-20 ? m3 : transpose(inverse(m3))) * mNormal;
                """) + """
                    vWorldPos = world.xyz;
                    vUv = transformUv(aUv);
                    vUv1 = transformUv(""" + (uv2 ? "aUv2" : "aUv") + """
                );
                    vTint = iTint;
                    vParams = iParams;
                    vExtra = iExtra;
                    vExtra2 = iExtra2;
                    gl_Position = viewProj * world;
                    if (iExtra2.y > """ + (DECAL_BIT - 1) + """
                .5) {
                        // A decal lies in the surface it is on: its depth is that of the same point a little nearer to the camera,
                        // which is at the same place in the picture.
                        vec4 nearer = viewProj * vec4(mix(world.xyz, cameraPos.xyz, 0.002), 1.0);
                        gl_Position.z = nearer.z / nearer.w * gl_Position.w;
                    }
                }
                """;
    }

    /**
     * Reads the light grid: the cell a point is in, the lights listed for it, and one light's parameters. Everything is read
     * with {@code texelFetch} from RGBA8 textures; a float is its four bytes, put back together. See {@link LightClusters}.
     */
    private static final String CLUSTER_FUNCTIONS = """
            layout(set = 0, binding = 11) uniform sampler2D clusterLights;
            layout(set = 0, binding = 12) uniform sampler2D clusterHeaders;
            layout(set = 0, binding = 13) uniform sampler2D clusterIndices;

            float clusterFloat(int row, int texel) {
                uvec4 u = uvec4(texelFetch(clusterLights, ivec2(texel, row), 0) * 255.0 + 0.5);
                return uintBitsToFloat(u.x | (u.y << 8) | (u.z << 16) | (u.w << 24));
            }

            // The cell the point is in: where its offset into the index list starts and how many lights it lists.
            bool clusterCell(vec3 worldPos, out int offset, out int count) {
                vec4 clip = viewProj * vec4(worldPos, 1.0);
                vec2 ndc = clip.xy / clip.w;
                float viewZ = dot(worldPos - cameraPos.xyz, cameraFwd.xyz);
                int tx = clamp(int(floor((ndc.x * 0.5 + 0.5) * %TILES_X%.0)), 0, %TILES_X% - 1);
                int ty = clamp(int(floor((ndc.y * 0.5 + 0.5) * %TILES_Y%.0)), 0, %TILES_Y% - 1);
                int sl = clamp(int(floor(log(max(viewZ, params.y) / params.y) * params.z)), 0, %SLICES% - 1);
                int cell = (sl * %TILES_Y% + ty) * %TILES_X% + tx;
                uvec4 h = uvec4(texelFetch(clusterHeaders, ivec2(cell % %HEADER_WIDTH%, cell / %HEADER_WIDTH%), 0) * 255.0 + 0.5);
                offset = int(h.x | (h.y << 8) | (h.z << 16));
                count = int(h.w);
                return count > 0;
            }

            int clusterIndex(int entry) {
                int texel = entry >> 1;
                uvec4 u = uvec4(texelFetch(clusterIndices, ivec2(texel % %INDEX_WIDTH%, texel / %INDEX_WIDTH%), 0) * 255.0 + 0.5);
                return (entry & 1) == 0 ? int(u.x | (u.y << 8)) : int(u.z | (u.w << 8));
            }

            // The same as lightAt, for a light in the grid: the direction to it, its colour, and how much of it arrives.
            float clusterLight(int row, vec3 worldPos, out vec3 l, out vec3 rgb) {
                vec3 pos = vec3(clusterFloat(row, 0), clusterFloat(row, 1), clusterFloat(row, 2));
                float range = clusterFloat(row, 3);
                uvec4 c = uvec4(texelFetch(clusterLights, ivec2(4, row), 0) * 255.0 + 0.5);
                rgb = vec3(c.xyz) / 255.0 * clusterFloat(row, 5);
                vec3 d = pos - worldPos;
                float dist = length(d);
                l = d / max(dist, 0.0001);
                float atten = falloff(int(c.w >> 1), dist, range);
                if (atten > 0.0 && (c.w & 1u) != 0u) {
                    vec3 dir = vec3(clusterFloat(row, 6), clusterFloat(row, 7), clusterFloat(row, 8));
                    float outerCos = clusterFloat(row, 9);
                    float innerCos = clusterFloat(row, 10);
                    float cs = dot(-l, dir);
                    float curve = 1.0;
                    // Only a spot light with a curve or a shape has more to read.
                    if (clusterFloat(row, 11) > 0.5) {
                        curve = clusterFloat(row, 12);
                        float aspect = clusterFloat(row, 13);
                        float square = clusterFloat(row, 14);
                        if (aspect != 1.0 || square > 0.0) {
                            vec3 right = vec3(clusterFloat(row, 15), clusterFloat(row, 16), clusterFloat(row, 17));
                            cs = shapedCos(-l, cs, dir, right, aspect, square);
                        }
                    }
                    atten *= coneRamp(cs, outerCos, innerCos, curve);
                }
                return atten;
            }
            """.replace("%TILES_X%", "" + LightClusters.TILES_X).replace("%TILES_Y%", "" + LightClusters.TILES_Y)
            .replace("%SLICES%", "" + LightClusters.SLICES).replace("%HEADER_WIDTH%", "" + LightClusters.HEADER_WIDTH)
            .replace("%INDEX_WIDTH%", "" + LightClusters.INDEX_WIDTH);

    private static final String CLUSTER_PBR = """
                        int clusterOffset, clusterCount;
                        if (clusterCell(vWorldPos, clusterOffset, clusterCount)) {
                            for (int j = 0; j < clusterCount; j++) {
                                vec3 l, lightRgb;
                                float atten = clusterLight(clusterIndex(clusterOffset + j), vWorldPos, l, lightRgb);
                                if (atten <= 0.0) continue;
                                float nl = max(dot(n, l), 0.0);
                                if (nl <= 0.0) continue;
                                vec3 h = normalize(l + v);
                                float nh = max(dot(n, h), 0.0);
                                float vh = max(dot(v, h), 0.0);
                                vec3 f = f0 + (1.0 - f0) * pow(1.0 - vh, 5.0);
                                float g = (nv / (nv * (1.0 - k) + k)) * (nl / (nl * (1.0 - k) + k));
                                vec3 spec = distributionGGX(nh, a2) * g * f / max(4.0 * nv * nl, 1e-4);
                                lit += ((vec3(1.0) - f) * diffuseColor + PI * spec) * lightRgb * atten * nl;
                            }
                        }
            """;

    private static final String CLUSTER_CLASSIC = """
                        int clusterOffset, clusterCount;
                        if (clusterCell(vWorldPos, clusterOffset, clusterCount)) {
                            for (int j = 0; j < clusterCount; j++) {
                                vec3 l, lightRgb;
                                float atten = clusterLight(clusterIndex(clusterOffset + j), vWorldPos, l, lightRgb);
                                if (atten <= 0.0) continue;
                                float ndl = max(dot(n, l), 0.0);
                                if (ndl <= 0.0) continue;
                                vec3 radiance = lightRgb * atten;
                                lit += albedo * radiance * ndl;
                                vec3 h = normalize(l + v);
                                lit += radiance * vParams.x * pow(max(dot(n, h), 0.0), vParams.y);
                            }
                        }
            """;

    static final int ENV_NONE = 0, ENV_GRADIENT = 1, ENV_CUBE = 2, ENV_EQUIRECT = 3, ENV_EQUIRECT_HDR = 4;

    /**
     * The scene's fragment shader. {@code env} says what lights the scene from the sky: nothing, or a gradient, cube or
     * equirectangular skybox, each its own program.
     */
    static String fragment(int env) {
        return fragment(env, List.of(), List.of());
    }

    /**
     * The scene's fragment shader holding the given custom shadow filters and light falloffs, which take ids 3 and up in
     * the order given (0 to 2 are the built-in ones). A body that doesn't compile fails the program, so the caller checks.
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs) {
        return fragment(env, filters, falloffs, false);
    }

    /**
     * The same, and with {@code clustered} the lights listed for the pixel's cell of the light grid ({@link LightClusters})
     * are shaded after the ones every pixel tests. The grid is three textures at bindings 11 to 13.
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered) {
        return fragment(env, filters, falloffs, clustered, false);
    }

    /** The binding of the acceleration structure the ray traced shadows trace through. */
    static final int RAY_BINDING = 14;
    /** The binding of the block that tells a ray traced reflection where to read what it hit: the table of instances, and the settings. */
    static final int RAY_BLOCK_BINDING = 15;
    /** The binding of the array of base colour textures a ray traced reflection reads at what it hit. */
    static final int RAY_TEXTURES_BINDING = 16;
    /** How many textures a ray traced reflection can show at once; a frame with more shows the others in their colour alone. */
    static final int RAY_TEXTURES = 32;
    /** Bytes of the block at {@link #RAY_BLOCK_BINDING}: the table's address and two vec4s of settings. */
    static final int RAY_BLOCK_BYTES = 48;
    /** The binding of the picture of indirect light a surface reads in place of the flat or sky ambient light, with {@link #GI_APPLY}. */
    static final int GI_BINDING = 17;
    /** No global illumination: the diffuse ambient light is the flat colour or the sky's. */
    static final int GI_NONE = 0;
    /** The diffuse ambient light is read from the picture at {@link #GI_BINDING}. */
    static final int GI_APPLY = 1;
    /** The shader traces the indirect light a surface gets and writes it (with the depth in alpha) in place of the surface's colour. */
    static final int GI_TRACE = 2;
    /** As {@link #GI_TRACE}, but each ray goes on from what it hit, for as many bounces as the ray block says. */
    static final int GI_PATH = 3;

    /**
     * The same, and with {@code rayTraced} the lights marked as ray traced in the frame block (a filter id of -1 in
     * {@code lightShadow}) are shadowed by a ray query through the acceleration structure at {@link #RAY_BINDING}. Vulkan only,
     * on a GPU with ray queries.
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered, boolean rayTraced) {
        return fragment(env, filters, falloffs, clustered, rayTraced, false);
    }

    /**
     * The same, and with {@code reflections} the shiny parts of a surface (roughness under the limit in the ray block) reflect
     * what a ray from them hits, shaded where it landed, in place of the sky alone. Needs the blocks at {@link #RAY_BLOCK_BINDING}
     * and {@link #RAY_TEXTURES_BINDING} as well as the acceleration structure.
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered, boolean rayTraced, boolean reflections) {
        return fragment(env, filters, falloffs, clustered, rayTraced, reflections, GI_NONE);
    }

    /**
     * The same, and with {@code gi} {@link #GI_APPLY} the diffuse ambient light of a surface is the indirect light read from the
     * picture at {@link #GI_BINDING}, or with {@link #GI_TRACE} the shader does not shade the surface but works out the indirect
     * light it gets, by one or more rays over the hemisphere above it shaded where they land (the blocks of reflections are
     * needed for that), and writes it with the depth along the view axis in alpha.
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered, boolean rayTraced, boolean reflections, int gi) {
        return fragment(env, filters, falloffs, clustered, rayTraced, reflections, gi, GUIDE_NONE);
    }

    /** No guide: the shader shades the surface. */
    static final int GUIDE_NONE = 0;
    /** The shader writes the colour the surface reflects diffusely (none for a metal) in place of its shading. */
    static final int GUIDE_DIFFUSE = 1;
    /** The shader writes how much light the surface reflects like a mirror, in place of its shading. */
    static final int GUIDE_SPECULAR = 2;
    /** The shader writes the world normal and, in alpha, the roughness, in place of the surface's shading. */
    static final int GUIDE_NORMAL = 3;

    private static String guideUnlit(int guide) {
        return switch (guide) {
            case GUIDE_DIFFUSE -> "if (mode == 2) { outColor = vec4(albedo, 1.0); return; }\n";
            case GUIDE_SPECULAR -> "if (mode == 2) { outColor = vec4(0.0, 0.0, 0.0, 1.0); return; }\n";
            case GUIDE_NORMAL -> "if (mode == 2) { outColor = vec4(gl_FrontFacing ? normalize(vNormal) : -normalize(vNormal), 1.0); return; }\n";
            default -> "";
        };
    }

    private static String guidePbr(int guide) {
        return switch (guide) {
            case GUIDE_DIFFUSE -> "outColor = vec4(diffuseColor, 1.0); return;\n";
            case GUIDE_SPECULAR -> "outColor = vec4(envBrdf(f0, roughness, nv), 1.0); return;\n";
            case GUIDE_NORMAL -> "outColor = vec4(n, roughness); return;\n";
            default -> "";
        };
    }

    /** A classic material has a specular strength and a shininess exponent; its roughness is the one a GGX lobe of that width has. */
    private static String guideClassic(int guide) {
        return switch (guide) {
            case GUIDE_DIFFUSE -> "outColor = vec4(albedo, 1.0); return;\n";
            case GUIDE_SPECULAR -> "outColor = vec4(vec3(0.04 * clamp(vParams.x, 0.0, 1.0)), 1.0); return;\n";
            case GUIDE_NORMAL -> "outColor = vec4(n, clamp(pow(2.0 / (vParams.y + 2.0), 0.25), 0.05, 1.0)); return;\n";
            default -> "";
        };
    }

    /**
     * The same, and with {@code guide} not {@link #GUIDE_NONE} the shader does not shade the surface but writes one of the pictures a
     * denoiser is guided by (see {@link #GUIDE_DIFFUSE}). Nothing but the material and the camera is read for it.
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered, boolean rayTraced, boolean reflections, int gi,
                           int guide) {
        return fragment(env, filters, falloffs, clustered, rayTraced, reflections, gi, guide, false);
    }

    /** The binding of the buffer of every triangle a ray can hit, for the rays that are traced in shader code. */
    static final int RAY_GEOMETRY_BINDING = 18;

    /**
     * The same, and with {@code soft} the rays are walked in the shader through storage buffers ({@link SoftRayShaders}) in place
     * of ray queries: the scene at {@link #RAY_BINDING} and the triangles at {@link #RAY_GEOMETRY_BINDING}.
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered, boolean rayTraced, boolean reflections, int gi,
                           int guide, boolean soft) {
        return fragment(env, filters, falloffs, clustered, rayTraced, reflections, gi, guide, soft, false);
    }

    /** The scene's vertex shader for a picture card ({@link ImpostorShaders}). */
    static String impostorVertex() {
        return ImpostorShaders.vertex(INPUTS, UV_TRANSFORM, FRAME_BLOCK);
    }

    /**
     * The same, and with {@code impostor} for a picture card: the surface the card's pictures hold, at the depth they hold,
     * in place of the mesh's own ({@link ImpostorShaders}).
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered, boolean rayTraced, boolean reflections, int gi,
                           int guide, boolean soft, boolean impostor) {
        String source = fragmentSource(env, filters, falloffs, clustered, rayTraced, reflections, gi, guide, soft);
        if (!impostor) return source.replace("//@IMPOSTOR_SURFACE", "");
        String[][] swaps = {
                {"layout(location = 0) in vec3 vWorldPos;", "layout(location = 0) in vec3 vCardWorld;"},
                {"layout(location = 1) in vec3 vNormal;", "layout(location = 1) in vec3 vCardFacing;\n" + ImpostorShaders.FRAGMENT_DECLARATIONS},
                {"int mode = int(vParams.z + 0.5);", "vWorldPos = vCardWorld;\nvNormal = vCardFacing;\nint mode = int(vParams.z + 0.5);"},
                {"//@IMPOSTOR_SURFACE", ImpostorShaders.FRAGMENT_SURFACE}};
        for (String[] swap : swaps) {
            if (!source.contains(swap[0])) throw new IllegalStateException("The scene shader has changed: no " + swap[0].lines().findFirst().orElse(""));
            source = source.replace(swap[0], swap[1]);
        }
        return source;
    }

    /** The bindings of a {@link MaterialShader}: its material's values, its texture, the packed depth of the solid objects and their picture. */
    static final int SHADER_PARAMS_BINDING = 20, SHADER_TEXTURE_BINDING = 21, SCENE_DEPTH_BINDING = 22, BACKDROP_BINDING = 23;
    static final int SHADER_PARAMS_BYTES = MaterialShader.PARAMS * 16;

    /**
     * The packing of the depth pass: the distance along the view in world units, as the four bytes of its float in the four
     * channels of an ordinary colour target. It is as precise close to the camera whatever the far plane is, where a share of the
     * view range would come in steps of a 16-millionth of it: 6 mm for a far plane at 100 km. A white pixel, which is what the
     * target is cleared to, is no distance: {@code unpackDistance} gives {@code none} for it.
     */
    static final String DISTANCE_PACKING = """
            vec4 packDistance(float d) {
                uint bits = floatBitsToUint(d);
                return vec4(uvec4(bits, bits >> 8u, bits >> 16u, bits >> 24u) & 255u) / 255.0;
            }
            float unpackDistance(vec4 code, float none) {
                uvec4 b = uvec4(code * 255.0 + 0.5);
                uint bits = b.x | (b.y << 8u) | (b.z << 16u) | (b.w << 24u);
                return bits == 0xFFFFFFFFu ? none : uintBitsToFloat(bits);
            }
            """;

    /**
     * How far the solid object drawn at this pixel is along the view, from the picture the depth pass packs; a million where
     * there is none.
     */
    static final String SCENE_DISTANCE = DISTANCE_PACKING + """
            layout(set = 0, binding = """ + SCENE_DEPTH_BINDING + """
            ) uniform sampler2D sceneDepth;
            float sceneDistance() {
                ivec2 at = clamp(ivec2(gl_FragCoord.xy), ivec2(0), textureSize(sceneDepth, 0) - 1);
                return unpackDistance(texelFetch(sceneDepth, at, 0), 1e6);
            }
            """;

    /**
     * The scene's fragment shader with a material's own code in it: the surface is worked out first and handed to the code, and
     * what it makes of it is then lit.
     */
    static String fragment(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered, boolean rayTraced, boolean reflections, int gi,
                           boolean soft, MaterialShader shader) {
        String source = fragment(env, filters, falloffs, clustered, rayTraced, reflections, gi, GUIDE_NONE, soft, false);
        String[][] swaps = {
                {"//@SURFACE_FUNCTIONS", """
                        layout(location = 8) in vec3 vLocalPos;
                        layout(set = 0, binding = %d) uniform MaterialParams { vec4 param[%d]; };
                        layout(set = 0, binding = %d) uniform sampler2D shaderTexture;
                        struct Surface {
                            vec3 color;
                            float alpha;
                            vec3 emissive;
                            vec3 normal;
                            float metallic;
                            float roughness;
                        };
                        float surfaceDistance() {
                            return dot(vWorldPos - cameraPos.xyz, cameraFwd.xyz);
                        }
                        """.formatted(SHADER_PARAMS_BINDING, MaterialShader.PARAMS, SHADER_TEXTURE_BINDING)
                        + (shader.usesSceneDistance() ? SCENE_DISTANCE : "")
                        + (!shader.usesBackdrop() ? "" : """
                        layout(set = 0, binding = %d) uniform sampler2D backdropTexture;
                        vec3 backdrop(vec2 offset) {
                            vec2 at = gl_FragCoord.xy * screen.xy + vec2(offset.x, offset.y * screen.z);
                            // The picture has the exposure in it already, and this surface is about to get it again.
                            return textureLod(backdropTexture, at, 0.0).rgb / max(fogParams.y, 1e-4);
                        }
                        """.formatted(BACKDROP_BINDING))
                        + "void materialSurface(inout Surface s, vec2 uv, vec3 worldPos, vec3 localPos, vec3 viewDir, float time) {\n"
                        + shader.glsl() + "\n}\n"},
                {"//@SURFACE_CODE", """
                        Surface surface;
                        surface.color = albedo;
                        surface.alpha = alpha;
                        vec4 surfaceMr = texture(metalRoughTexture, uvMetalRough, cameraFwd.w);
                        surface.metallic = mode == 1 ? clamp(vParams.x * surfaceMr.b, 0.0, 1.0) : 0.0;
                        surface.roughness = mode == 1 ? clamp(vParams.y * surfaceMr.g, 0.04, 1.0) : 1.0;
                        surface.emissive = mode == 1 ? vExtra.xyz * pow(texture(emissiveTexture, uvEmissive, cameraFwd.w).rgb, vec3(2.2)) : vec3(0.0);
                        surface.normal = normalize(vNormal);
                        if (!gl_FrontFacing) surface.normal = -surface.normal;
                        vec3 surfaceNormal = surface.normal;
                        materialSurface(surface, uvBase, vWorldPos, vLocalPos, normalize(cameraPos.xyz - vWorldPos), sceneInfo.x);
                        albedo = max(surface.color, vec3(0.0));
                        alpha = clamp(surface.alpha, 0.0, 1.0);
                        """},
                {"//@SURFACE_NORMAL", "n = normalize(n + (surface.normal - surfaceNormal));"},
                {"//@SURFACE_PBR", "roughness = clamp(surface.roughness, 0.04, 1.0);\nmetallic = clamp(surface.metallic, 0.0, 1.0);"},
                {EMISSIVE, ""},
                {"//@SURFACE_LIT", "lit += max(surface.emissive, vec3(0.0));"},
                {"if (fog.a > 0.0) {", shader.usesBackdrop() ? "if (false) {" : "if (fog.a > 0.0) {"}};
        for (String[] swap : swaps) source = swap(source, swap[0], swap[1]);
        return source;
    }

    /** The light a physically based surface gives off by itself. */
    private static final String EMISSIVE = "lit += vExtra.xyz * pow(texture(emissiveTexture, uvEmissive, cameraFwd.w).rgb, vec3(2.2));";

    private static String fragmentSource(int env, List<CustomShadowFilter> filters, List<CustomLightFalloff> falloffs, boolean clustered, boolean rayTraced, boolean reflections, int gi,
                                         int guide, boolean soft) {
        boolean tracingGi = gi == GI_TRACE || gi == GI_PATH;
        reflections |= tracingGi;
        StringBuilder filterFunctions = new StringBuilder(), filterCases = new StringBuilder();
        for (int i = 0; i < filters.size(); i++) {
            filterFunctions.append("float customFilter").append(i).append("(vec2 uv, float depth, vec2 texel, float softness) {\n")
                    .append(filters.get(i).glsl()).append("\n}\n");
            filterCases.append("if (id == ").append(3 + i).append(") return customFilter").append(i).append("(uv, depth, texel, softness);\n");
        }
        StringBuilder falloffFunctions = new StringBuilder(), falloffCases = new StringBuilder();
        for (int i = 0; i < falloffs.size(); i++) {
            falloffFunctions.append("float customFalloff").append(i).append("(float dist, float range) {\n")
                    .append(falloffs.get(i).glsl()).append("\n}\n");
            falloffCases.append("if (id == ").append(3 + i).append(") return customFalloff").append(i).append("(dist, range);\n");
        }
        boolean rays = rayTraced || reflections;
        String header = !rays ? "#version 450\n" : soft
                ? "#version 450\n" + (reflections ? "#extension GL_EXT_nonuniform_qualifier : require\n" : "")
                : "#version 460\n#extension GL_EXT_ray_query : require\n"
                + (reflections ? "#extension GL_EXT_buffer_reference : require\n#extension GL_EXT_nonuniform_qualifier : require\n" : "");
        String rayDecls = !rays ? "" : soft
                ? SoftRayShaders.declarations(RAY_BINDING, RAY_GEOMETRY_BINDING)
                + (reflections ? SoftRayShaders.reflectionDeclarations(RAY_BLOCK_BINDING, RAY_TEXTURES_BINDING, RAY_TEXTURES) : "")
                : RAY_DECLS + (reflections ? RAY_REFLECT_DECLS : "");
        return header + "#define ENV_KIND " + env + "\n" + FRAGMENT_BODY
                .replace("//@RAY_DECLS", rayDecls)
                .replace("//@RAY_FUNCTIONS", !rays ? "" : soft ? SoftRayShaders.SHADOW : RAY_FUNCTIONS)
                .replace("//@RAY_REFLECT_FUNCTIONS", reflections
                        ? RAY_REFLECT_FUNCTIONS.replace("//@TRACE_SCENE", soft ? SoftRayShaders.TRACE_SCENE : TRACE_SCENE) : "")
                .replace("//@GI_FUNCTIONS", gi == GI_APPLY ? GI_APPLY_FUNCTIONS.replace("%GI%", "" + GI_BINDING) : gi == GI_PATH ? GI_PATH_FUNCTIONS : tracingGi ? GI_TRACE_FUNCTIONS : "")
                .replace("//@GI_UNLIT", tracingGi ? GI_TRACE_UNLIT : "")
                .replace("//@GI_OUTPUT", tracingGi ? GI_TRACE_OUTPUT : "")
                .replace("//@GUIDE_UNLIT", guideUnlit(guide))
                .replace("//@GUIDE_PBR", guidePbr(guide))
                .replace("//@GUIDE_CLASSIC", guideClassic(guide))
                .replace("//@CLASSIC_AMBIENT", gi == GI_APPLY ? "lit = giDiffuse(n) * albedo;\n" : CLASSIC_AMBIENT)
                .replace("//@PBR_AMBIENT", pbrAmbient(reflections, gi == GI_APPLY))
                .replace("//@RAY_SHADOW", rayTraced ? "if (info.z < -0.5) return rayShadow(i, worldPos, n, l);" : "")
                .replace("//@CLUSTER_FUNCTIONS", clustered ? CLUSTER_FUNCTIONS : "")
                .replace("//@CLUSTER_PBR", clustered ? CLUSTER_PBR : "")
                .replace("//@CLUSTER_CLASSIC", clustered ? CLUSTER_CLASSIC : "")
                .replace("//@FILTER_FUNCTIONS", filterFunctions)
                .replace("//@FILTER_CASES", filterCases)
                .replace("//@FALLOFF_FUNCTIONS", falloffFunctions)
                .replace("//@FALLOFF_CASES", falloffCases);
    }

    /** The sky or flat ambient light on a PBR surface: the part of its shading that does not come from a light. */
    private static final String PBR_AMBIENT = """
            #if ENV_KIND != 0
                        vec3 refl = reflect(-v, n);
                        refl = normalize(mix(refl, n, a));
                        vec3 reflectance = envBrdf(f0, roughness, nv);
                        lit = occlusion * (envDiffuse(n) * diffuseColor * (1.0 - reflectance) + envSpecular(refl, roughness) * reflectance);
            #else
                        lit = ambient.rgb * occlusion * (diffuseColor + f0 * mix(1.0, 0.3, roughness));
            #endif
            """;

    /**
     * The same where the smooth parts of the surface reflect what a ray from them hits. The reflection is what the sky (or the
     * flat ambient light, with no sky) would give wherever the ray hits nothing, and fades back to it from a roughness of half
     * the limit to the limit, since rougher surfaces blur what they reflect and one ray can not.
     */
    private static final String PBR_AMBIENT_TRACED = """
                        vec3 reflSharp = reflect(-v, n);
                        vec3 reflectance = envBrdf(f0, roughness, nv);
                        float traceWeight = 1.0 - smoothstep(0.5 * rayB.x, rayB.x, roughness);
            #if ENV_KIND != 0
                        vec3 reflSky = normalize(mix(reflSharp, n, a));
                        vec3 skyColor = envSpecular(reflSky, roughness);
                        vec3 specColor = traceWeight > 0.0 ? mix(skyColor, tracedReflection(vWorldPos, n, reflSharp, roughness, skyColor), traceWeight) : skyColor;
                        lit = occlusion * (envDiffuse(n) * diffuseColor * (1.0 - reflectance) + specColor * reflectance);
            #else
                        vec3 specColor = traceWeight > 0.0 ? mix(ambient.rgb, tracedReflection(vWorldPos, n, reflSharp, roughness, ambient.rgb), traceWeight) : ambient.rgb;
                        lit = occlusion * (ambient.rgb * diffuseColor + specColor * f0 * mix(1.0, 0.3, roughness));
            #endif
            """;

    /** The diffuse ambient light of a classic (not PBR) surface: the flat colour, or the sky's. */
    private static final String CLASSIC_AMBIENT = """
            #if ENV_KIND != 0
                        lit = envDiffuse(n) * albedo;
            #else
                        lit = ambient.rgb * albedo;
            #endif
            """;

    /**
     * The ambient light of a PBR surface, with its diffuse part read from the indirect light picture where {@code gi}: that
     * picture already holds the sky (or the flat ambient light) that reaches the surface, and what the rays found on the way.
     */
    private static String pbrAmbient(boolean reflections, boolean gi) {
        String ambient = reflections ? PBR_AMBIENT_TRACED : PBR_AMBIENT;
        if (!gi) return ambient;
        ambient = swap(ambient, "envDiffuse(n) * diffuseColor * (1.0 - reflectance)", "giDiffuse(n) * diffuseColor * (1.0 - reflectance)");
        return reflections
                ? swap(ambient, "ambient.rgb * diffuseColor + specColor", "giDiffuse(n) * diffuseColor + specColor")
                : swap(ambient, "lit = ambient.rgb * occlusion * (diffuseColor + f0 * mix(1.0, 0.3, roughness));",
                        "lit = occlusion * (giDiffuse(n) * diffuseColor + ambient.rgb * f0 * mix(1.0, 0.3, roughness));");
    }

    /**
     * The shader that adds up the light in the air ({@link LensShaders#SHAFTS}): the scene's own functions for what light reaches a
     * point, without the surface they are for, and with one look at the shadow map each time, since there are many.
     */
    static String shafts(List<CustomLightFalloff> falloffs, boolean rayTraced, boolean soft) {
        String source = fragmentSource(0, List.of(), falloffs, false, rayTraced, false, GI_NONE, GUIDE_NONE, soft);
        int end = source.indexOf("float distributionGGX(");
        if (end < 0) throw new IllegalStateException("The scene shader no longer has its reflection functions after its lights");
        source = swap(source.substring(0, end), "return filterShadow(int(info.z + 0.5), uv, depth - bias, shadowGlobal.xy, info.w);", "return shadowLit(uv, depth - bias);");
        // No surface: nothing comes from a vertex shader, and there are no textures but the shadow map.
        source = source.replaceAll("layout\\(location = \\d+\\) (flat )?in \\w+ \\w+;", "")
                .replaceAll("layout\\(set = 0, binding =\\s*([2-6]|" + HEIGHT_BINDING + ")\\s*\\) uniform sampler2D \\w+;", "");
        return source + LensShaders.SHAFTS;
    }

    private static String swap(String text, String from, String to) {
        if (!text.contains(from)) throw new IllegalStateException("The scene shader no longer has: " + from);
        return text.replace(from, to);
    }

    /**
     * Reading the indirect light: the picture is the size of the one being drawn, so a pixel reads its own texel. At the edge of
     * an object a texel can belong to the surface behind it (the picture is not multisampled), so one whose depth does not match
     * gives way to the neighbour that does, and where none matches the surface keeps the sky's or the flat ambient light.
     */
    private static final String GI_APPLY_FUNCTIONS = """
            layout(set = 0, binding = %GI%) uniform sampler2D giTexture;

            vec3 giDiffuse(vec3 n) {
                ivec2 p = ivec2(gl_FragCoord.xy);
                ivec2 last = textureSize(giTexture, 0) - 1;
                float z = dot(vWorldPos - cameraPos.xyz, cameraFwd.xyz);
                vec4 best = texelFetch(giTexture, clamp(p, ivec2(0), last), 0);
                float err = abs(best.a - z);
                float tol = 0.03 * z + 0.02;
                if (err > tol) {
                    for (int j = -1; j <= 1; j++) {
                        for (int i = -1; i <= 1; i++) {
                            vec4 c = texelFetch(giTexture, clamp(p + ivec2(i, j), ivec2(0), last), 0);
                            float e = abs(c.a - z);
                            if (e < err) {
                                err = e;
                                best = c;
                            }
                        }
                    }
                }
                if (err > tol) {
            #if ENV_KIND != 0
                    return envDiffuse(n);
            #else
                    return ambient.rgb;
            #endif
                }
                return best.rgb;
            }
            """;

    /**
     * Tracing the indirect light. A surface facing n gets, from each ray, what the ray finds along a direction chosen with more
     * of them near n (so the average is the light the surface receives, divided by pi like the sky's): what is lit where it lands,
     * or the sky, or the flat ambient light, where it finds nothing. The directions turn from pixel to pixel and from frame to
     * frame (rayA.z), and the picture that comes out is noisy by design: the post pass averages it over frames and neighbours.
     * rayB.y is how many rays, rayB.z how far they go and rayB.w the strength.
     */
    private static final String GI_TRACE_FUNCTIONS = """
            float giNoise(vec2 p) {
                return fract(52.9829189 * fract(dot(p + rayA.z * 5.588238, vec2(0.06711056, 0.00583715))));
            }

            vec3 giSky(vec3 dir) {
            #if ENV_KIND != 0
                return envSpecular(dir, 0.5);
            #else
                return ambient.rgb;
            #endif
            }

            vec3 giIrradiance(vec3 worldPos, vec3 n) {
                float dist = length(worldPos - cameraPos.xyz);
                float eps = 0.005 + 0.0005 * dist;
                vec3 t = normalize(abs(n.y) < 0.9 ? cross(n, vec3(0.0, 1.0, 0.0)) : cross(n, vec3(1.0, 0.0, 0.0)));
                vec3 bt = cross(n, t);
                int count = clamp(int(rayB.y + 0.5), 1, 8);
                vec3 sum = vec3(0.0);
                for (int s = 0; s < 8; s++) {
                    if (s >= count) break;
                    vec2 u = vec2(giNoise(gl_FragCoord.xy + float(s) * 19.19), giNoise(gl_FragCoord.yx + 41.7 + float(s) * 7.37));
                    float r = sqrt(u.x);
                    float phi = 6.2831853 * u.y;
                    vec3 dir = normalize(t * (r * cos(phi)) + bt * (r * sin(phi)) + n * sqrt(1.0 - u.x));
                    vec3 radiance;
                    RayHit hit;
                    if (traceScene(worldPos + n * eps, dir, eps, rayB.z, hit)) {
                        // The sky lights what the ray landed on only as far as it sees it: one more ray from there over its own
                        // hemisphere. Where that ray finds something the sky is hidden, and a share of the light that would
                        // arrive after more bounces stands in for it.
                        vec2 w = vec2(giNoise(gl_FragCoord.xy + 73.1 + float(s) * 11.3), giNoise(gl_FragCoord.yx + 29.9 + float(s) * 5.9));
                        vec3 ht = normalize(abs(hit.n.y) < 0.9 ? cross(hit.n, vec3(0.0, 1.0, 0.0)) : cross(hit.n, vec3(1.0, 0.0, 0.0)));
                        vec3 hb = cross(hit.n, ht);
                        float hr = sqrt(w.x);
                        vec3 up = normalize(ht * (hr * cos(6.2831853 * w.y)) + hb * (hr * sin(6.2831853 * w.y)) + hit.n * sqrt(1.0 - w.x));
                        float heps = 0.005 + 0.0005 * (dist + hit.t);
                        RayHit second;
                        hitAmbient = traceScene(hit.pos + hit.n * heps, up, heps, rayB.z, second) ? 0.15 : 1.0;
                        radiance = shadeHit(hit, dir, max(log2(0.25 * (dist + hit.t) + 1.0) + 2.0, 0.0));
                        hitAmbient = 1.0;
                    } else {
                        radiance = giSky(dir);
                    }
                    // A single very bright sample would take many frames to average away.
                    sum += min(radiance, vec3(32.0));
                }
                return sum / float(count);
            }
            """;

    /**
     * Tracing paths. Each sample starts as a ray over the hemisphere above the surface, as for one bounce, and goes on from
     * every surface it lands on: the lights and the glow of that surface are counted there (the lights shadowed by rays like
     * the surface's own, the sky not at all), the path keeps what the surface's colour leaves of it, and a new ray leaves in a
     * direction chosen with more of them near its normal. A ray that finds nothing adds the sky, or the flat ambient light, and
     * ends the path. After rayA.w surfaces the path counts no more of them: its last ray only looks for the sky, so a surface
     * the path ended on is lit by the sky it sees and not by a made-up share. From the third surface on, a path ends by chance
     * with the chance of what it still carries, and the ones that go on count for what the others lost.
     * rayB.y is how many paths, rayB.z how far a ray goes, rayB.w the strength.
     */
    private static final String GI_PATH_FUNCTIONS = """
            uint rngState;

            uint pcg(uint v) {
                uint s = v * 747796405u + 2891336453u;
                uint w = ((s >> ((s >> 28u) + 4u)) ^ s) * 277803737u;
                return (w >> 22u) ^ w;
            }

            float rnd() {
                rngState = pcg(rngState);
                return float(rngState) * (1.0 / 4294967296.0);
            }

            vec3 giSky(vec3 dir) {
            #if ENV_KIND != 0
                return envSpecular(dir, 0.5);
            #else
                return ambient.rgb;
            #endif
            }

            vec3 cosineDirection(vec3 n) {
                vec3 t = normalize(abs(n.y) < 0.9 ? cross(n, vec3(0.0, 1.0, 0.0)) : cross(n, vec3(1.0, 0.0, 0.0)));
                vec3 bt = cross(n, t);
                float u = rnd();
                float r = sqrt(u);
                float phi = 6.2831853 * rnd();
                return normalize(t * (r * cos(phi)) + bt * (r * sin(phi)) + n * sqrt(1.0 - u));
            }

            vec3 giIrradiance(vec3 worldPos, vec3 n) {
                ivec2 px = ivec2(gl_FragCoord.xy);
                rngState = pcg(uint(px.x) + pcg(uint(px.y) + pcg(uint(rayA.z + 0.5))));
                float dist = length(worldPos - cameraPos.xyz);
                int count = clamp(int(rayB.y + 0.5), 1, 8);
                int bounces = clamp(int(rayA.w + 0.5), 1, 8);
                vec3 sum = vec3(0.0);
                for (int s = 0; s < 8; s++) {
                    if (s >= count) break;
                    vec3 origin = worldPos;
                    vec3 normal = n;
                    vec3 dir = cosineDirection(n);
                    vec3 carried = vec3(1.0);
                    vec3 radiance = vec3(0.0);
                    float travelled = dist;
                    for (int k = 0; k <= 8; k++) {
                        float eps = 0.005 + 0.0005 * travelled;
                        RayHit hit;
                        if (!traceScene(origin + normal * eps, dir, eps, rayB.z, hit)) {
                            radiance += carried * giSky(dir);
                            break;
                        }
                        if (k >= bounces) break;
                        travelled += hit.t;
                        hitAmbient = 0.0;
                        radiance += carried * shadeHit(hit, dir, max(log2(0.25 * travelled + 1.0) + 2.0, 0.0));
                        hitAmbient = 1.0;
                        carried *= hitDiffuse;
                        float keep = max(carried.r, max(carried.g, carried.b));
                        if (keep < 0.003) break;
                        if (k >= 2) {
                            keep = clamp(keep, 0.05, 0.95);
                            if (rnd() > keep) break;
                            carried /= keep;
                        }
                        origin = hit.pos;
                        normal = hit.n;
                        dir = cosineDirection(normal);
                    }
                    // A single very bright sample would take many frames to average away.
                    sum += min(radiance, vec3(32.0));
                }
                return sum / float(count);
            }
            """;

    /** A surface that is not lit has no indirect light to receive; it still leaves its depth. */
    private static final String GI_TRACE_UNLIT = """
            if (mode == 2) {
                outColor = vec4(0.0, 0.0, 0.0, dot(vWorldPos - cameraPos.xyz, cameraFwd.xyz));
                return;
            }
            """;

    private static final String GI_TRACE_OUTPUT = """
                    outColor = vec4(giIrradiance(vWorldPos, n) * rayB.w, dot(vWorldPos - cameraPos.xyz, cameraFwd.xyz));
                    return;
            """;

    private static final String RAY_REFLECT_DECLS = """
            layout(buffer_reference) buffer RayVertices;
            layout(buffer_reference) buffer RayIndices;
            layout(buffer_reference, std430, buffer_reference_align = 4) readonly buffer RayVertices { float v[]; };
            layout(buffer_reference, std430, buffer_reference_align = 4) readonly buffer RayIndices { uint i[]; };
            struct RayRecord {
                RayVertices vertices;
                RayIndices indices;
                vec4 tint;
                vec4 params;   // the material's two parameters, its mode, and its base colour texture's place in rayTextures plus one (0 for none)
                vec4 emissive;
                vec4 uvA;      // the texture transform: offset, then scale
                vec4 uvB;      // the cosine and sine of its turn
            };
            layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer RayTable { RayRecord rec[]; };
            layout(set = 0, binding = %BLOCK%) uniform RayBlock {
                RayTable table;
                vec4 rayA; // x: which frame this is (the pattern the rays are scattered in turns with it), y: how far a reflection ray goes
                vec4 rayB; // x: the roughness up to which a surface reflects by ray
            };
            layout(set = 0, binding = %TEXTURES%) uniform sampler2D rayTextures[%COUNT%];
            vec4 rayTint(int id) { return table.rec[id].tint; }
            vec4 rayParams(int id) { return table.rec[id].params; }
            vec4 rayEmissive(int id) { return table.rec[id].emissive; }
            vec4 rayUvA(int id) { return table.rec[id].uvA; }
            vec4 rayUvB(int id) { return table.rec[id].uvB; }
            """.replace("%BLOCK%", "" + RAY_BLOCK_BINDING).replace("%TEXTURES%", "" + RAY_TEXTURES_BINDING).replace("%COUNT%", "" + RAY_TEXTURES);

    /**
     * Tracing a reflection and shading what it hit. A hit is read from the table the ray scene keeps: its triangle's three
     * vertices (position, normal, texture coordinates), interpolated, and its instance's material. It is lit by the lights the
     * frame holds, shadowed by rays where they have shadows, and by the sky (or the flat ambient light) for the rest; a light
     * from the clustered grid does not reach it, nor does a reflection show a second reflection.
     */
    private static final String RAY_REFLECT_FUNCTIONS = """
            struct RayHit {
                vec3 pos;
                vec3 n;
                vec2 uv;
                int id;
                float t;
            };

            //@TRACE_SCENE

            // How much of the sky (or flat ambient light) reaches the next hit shaded: 1 unless the caller found it hidden.
            float hitAmbient = 1.0;
            // The diffuse colour of the last surface shaded: what a path that goes on from there keeps of its light (none for an unlit one).
            vec3 hitDiffuse = vec3(0.0);

            // The light at a hit: the same models as the surface itself, from the lights every pixel tests.
            vec3 shadeHit(RayHit hit, vec3 dir, float lod) {
                vec4 tint = rayTint(hit.id);
                vec4 mp = rayParams(hit.id);
                int mode = int(mp.z + 0.5);
                int slot = int(mp.w + 0.5) - 1;
                vec3 colour = tint.rgb;
                vec4 glow = rayEmissive(hit.id);
                int glowSlot = int(glow.w + 0.5) - 1;
                vec2 uv = hit.uv;
                if (slot >= 0 || glowSlot >= 0) {
                    vec4 ta = rayUvA(hit.id), tb = rayUvB(hit.id);
                    vec2 s = hit.uv * ta.zw;
                    uv = vec2(tb.x * s.x + tb.y * s.y, -tb.y * s.x + tb.x * s.y) + ta.xy;
                }
                if (slot >= 0) colour *= textureLod(rayTextures[nonuniformEXT(slot)], uv, lod).rgb;
                // The glow picture says where the surface shines and in what colour, as the surface's own shader reads it
                vec3 emitted = glow.rgb;
                if (glowSlot >= 0) emitted *= pow(textureLod(rayTextures[nonuniformEXT(glowSlot)], uv, lod).rgb, vec3(2.2));
                vec3 albedo = pow(colour, vec3(2.2));
                hitDiffuse = vec3(0.0);
                if (mode == 2) return albedo;
                vec3 n = hit.n;
                vec3 v = -dir;
                bool pbr = mode == 1;
                float metallic = pbr ? clamp(mp.x, 0.0, 1.0) : 0.0;
                float roughness = pbr ? clamp(mp.y, 0.04, 1.0) : 1.0;
                vec3 f0 = mix(vec3(0.04), albedo, metallic);
                vec3 diffuseColor = albedo * (1.0 - metallic);
                hitDiffuse = diffuseColor;
                float a2 = roughness * roughness * roughness * roughness;
                float k = (roughness + 1.0) * (roughness + 1.0) / 8.0;
                float nv = max(dot(n, v), 1e-4);
            #if ENV_KIND != 0
                vec3 lit = envDiffuse(n) * diffuseColor * hitAmbient;
            #else
                vec3 lit = ambient.rgb * diffuseColor * hitAmbient;
            #endif
                int count = int(params.x);
                for (int i = 0; i < """ + Scene3D.MAX_LIGHTS + """
            ; i++) {
                    if (i >= count) break;
                    vec3 l;
                    float atten = lightAt(i, hit.pos, l);
                    if (atten <= 0.0) continue;
                    float nl = max(dot(n, l), 0.0);
                    if (nl <= 0.0) continue;
                    if (lightShadow[i].y > 0.5) atten *= rayShadow(i, hit.pos, n, l);
                    if (atten <= 0.0) continue;
                    vec3 radiance = lightColor[i].rgb * atten;
                    vec3 h = normalize(l + v);
                    float nh = max(dot(n, h), 0.0);
                    if (pbr) {
                        float vh = max(dot(v, h), 0.0);
                        vec3 f = f0 + (1.0 - f0) * pow(1.0 - vh, 5.0);
                        float g = (nv / (nv * (1.0 - k) + k)) * (nl / (nl * (1.0 - k) + k));
                        vec3 spec = distributionGGX(nh, a2) * g * f / max(4.0 * nv * nl, 1e-4);
                        lit += ((vec3(1.0) - f) * diffuseColor + PI * spec) * radiance * nl;
                    } else {
                        lit += albedo * radiance * nl + radiance * mp.x * pow(nh, mp.y) * nl;
                    }
                }
                return lit + emitted;
            }

            float scatter(vec2 p) {
                return fract(52.9829189 * fract(dot(p + rayA.x * 5.588238, vec2(0.06711056, 0.00583715))));
            }

            // What a surface at worldPos facing n shows along r: the first thing a ray finds, lit; or missColor where it finds nothing.
            // A surface that is not quite smooth sends the ray a little off r, a different way at each pixel.
            vec3 tracedReflection(vec3 worldPos, vec3 n, vec3 r, float roughness, vec3 missColor) {
                if (roughness > 0.04) {
                    vec3 t = normalize(abs(r.y) < 0.9 ? cross(r, vec3(0.0, 1.0, 0.0)) : cross(r, vec3(1.0, 0.0, 0.0)));
                    vec3 bt = cross(r, t);
                    float angle = 6.2831853 * scatter(gl_FragCoord.xy);
                    float spread = roughness * roughness * sqrt(scatter(gl_FragCoord.yx + 17.0));
                    r = normalize(r + (t * cos(angle) + bt * sin(angle)) * spread);
                    // A ray that would dive under the surface turns back to skim it.
                    float below = dot(r, n);
                    if (below < 0.02) r = normalize(r + n * (0.02 - below));
                }
                float dist = length(worldPos - cameraPos.xyz);
                float eps = 0.005 + 0.0005 * dist;
                RayHit hit;
                if (!traceScene(worldPos + n * eps, r, eps, rayA.y, hit)) return missColor;
                // A farther thing is seen smaller, so from a smaller level of its texture.
                float lod = max(log2(0.25 * (dist + hit.t) + 1.0) + roughness * 4.0, 0.0);
                return shadeHit(hit, r, lod);
            }
            """;

    /** {@code traceScene} by a ray query: the nearest thing a ray hits, read from the table the ray scene keeps. */
    private static final String TRACE_SCENE = """
            bool traceScene(vec3 origin, vec3 dir, float tmin, float tmax, out RayHit hit) {
                rayQueryEXT query;
                rayQueryInitializeEXT(query, sceneWorld, gl_RayFlagsOpaqueEXT, 0x02, origin, tmin, dir, tmax);
                while (rayQueryProceedEXT(query)) { }
                if (rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionNoneEXT) return false;
                hit.id = rayQueryGetIntersectionInstanceCustomIndexEXT(query, true);
                hit.t = rayQueryGetIntersectionTEXT(query, true);
                hit.pos = origin + dir * hit.t;
                int prim = rayQueryGetIntersectionPrimitiveIndexEXT(query, true);
                vec2 bc = rayQueryGetIntersectionBarycentricsEXT(query, true);
                vec3 w = vec3(1.0 - bc.x - bc.y, bc.x, bc.y);
                RayVertices verts = table.rec[hit.id].vertices;
                RayIndices ids = table.rec[hit.id].indices;
                uint o0 = ids.i[prim * 3] * 8u, o1 = ids.i[prim * 3 + 1] * 8u, o2 = ids.i[prim * 3 + 2] * 8u;
                vec3 n0 = vec3(verts.v[o0 + 3u], verts.v[o0 + 4u], verts.v[o0 + 5u]);
                vec3 n1 = vec3(verts.v[o1 + 3u], verts.v[o1 + 4u], verts.v[o1 + 5u]);
                vec3 n2 = vec3(verts.v[o2 + 3u], verts.v[o2 + 4u], verts.v[o2 + 5u]);
                hit.uv = vec2(verts.v[o0 + 6u], verts.v[o0 + 7u]) * w.x + vec2(verts.v[o1 + 6u], verts.v[o1 + 7u]) * w.y
                       + vec2(verts.v[o2 + 6u], verts.v[o2 + 7u]) * w.z;
                mat3 m3 = mat3(rayQueryGetIntersectionObjectToWorldEXT(query, true));
                vec3 local = n0 * w.x + n1 * w.y + n2 * w.z;
                // The inverse transpose keeps the normal square to the surface under stretching, like the vertex shader.
                vec3 world = (abs(determinant(m3)) < 1e-20 ? m3 : transpose(inverse(m3))) * local;
                hit.n = dot(world, world) > 1e-20 ? normalize(world) : -dir;
                // Both sides of a surface are shaded as the side the ray came from.
                if (dot(hit.n, dir) > 0.0) hit.n = -hit.n;
                return true;
            }
            """;

    private static final String RAY_DECLS = "layout(set = 0, binding = " + RAY_BINDING + ") uniform accelerationStructureEXT sceneWorld;\n";

    /**
     * A hard shadow by one ray from the point to the light: 1 when nothing solid is in the way. The ray starts a little off the
     * surface along its normal (more the farther the camera is, since a distant surface is seen with less precision) so that it
     * does not hit the triangle it starts on. A directional light's ray runs on far past the scene; a point or spot light's
     * stops at the light.
     */
    private static final String RAY_FUNCTIONS = """
            float rayShadow(int i, vec3 worldPos, vec3 n, vec3 l) {
                float reach = lightVec[i].w < 0.5 ? 100000.0 : max(length(lightVec[i].xyz - worldPos) - 0.02, 0.0);
                float eps = 0.005 + 0.0005 * length(worldPos - cameraPos.xyz);
                rayQueryEXT query;
                rayQueryInitializeEXT(query, sceneWorld, gl_RayFlagsTerminateOnFirstHitEXT | gl_RayFlagsOpaqueEXT, 0x01,
                        worldPos + n * eps, eps, l, reach);
                while (rayQueryProceedEXT(query)) { }
                return rayQueryGetIntersectionTypeEXT(query, true) == gl_RayQueryCommittedIntersectionNoneEXT ? 1.0 : 0.0;
            }
            """;

    /**
     * The tone mappers: 0 cuts off at white, 1 is c / (1 + c), 2 a fit of the ACES film curve (Narkowicz), which expects
     * the exposure already in.
     */
    static final String TONE_MAP = """
            vec3 toneMap(vec3 c, int mode) {
                if (mode == 1) return c / (1.0 + c);
                if (mode == 2) return clamp((c * (2.51 * c + 0.03)) / (c * (2.43 * c + 0.59) + 0.14), 0.0, 1.0);
                return c;
            }
            """;

    private static final String FRAGMENT_BODY = """
            layout(location = 0) in vec3 vWorldPos;
            layout(location = 1) in vec3 vNormal;
            layout(location = 2) in vec2 vUv;
            layout(location = 3) flat in vec4 vTint;
            layout(location = 4) flat in vec4 vParams;
            layout(location = 5) flat in vec4 vExtra;
            layout(location = 6) flat in vec4 vExtra2;
            layout(location = 7) in vec2 vUv1;
            """ + FRAME_BLOCK + """
            layout(set = 0, binding = 2) uniform sampler2D baseTexture;
            layout(set = 0, binding = 3) uniform sampler2D normalTexture;
            layout(set = 0, binding = 4) uniform sampler2D metalRoughTexture;
            layout(set = 0, binding = 5) uniform sampler2D occlusionTexture;
            layout(set = 0, binding = 6) uniform sampler2D emissiveTexture;
            layout(set = 0, binding = 7) uniform sampler2D shadowMap;
            layout(set = 0, binding = """ + HEIGHT_BINDING + """
            ) uniform sampler2D heightTexture;
            //@RAY_DECLS
            #if ENV_KIND == 2
            layout(set = 0, binding = 8) uniform samplerCube envMap;
            #elif ENV_KIND >= 3
            layout(set = 0, binding = 8) uniform sampler2D envMap;
            #endif
            layout(location = 0) out vec4 outColor;

            const float PI = 3.14159265;
            """ + TONE_MAP + """

            #if ENV_KIND != 0
            // The light the sky gives a surface facing n, divided by pi: spherical harmonics worked out on the CPU.
            vec3 envDiffuse(vec3 n) {
                vec3 e = envSh[0].rgb + envSh[1].rgb * n.y + envSh[2].rgb * n.z + envSh[3].rgb * n.x
                       + envSh[4].rgb * (n.x * n.y) + envSh[5].rgb * (n.y * n.z) + envSh[6].rgb * (3.0 * n.z * n.z - 1.0)
                       + envSh[7].rgb * (n.x * n.z) + envSh[8].rgb * (n.x * n.x - n.y * n.y);
                return max(e, vec3(0.0)) * envParams.x;
            }

            // The sky seen along r, blurred as much as roughness asks for, in linear colour.
            vec3 envSpecular(vec3 r, float roughness) {
            #if ENV_KIND == 1
                float t = mix(r.y, 0.0, roughness * roughness * 0.8);
                vec3 c = t >= 0.0 ? mix(envHorizon.rgb, envTop.rgb, pow(t, 0.6)) : mix(envHorizon.rgb, envBottom.rgb, pow(-t, 0.6));
            #elif ENV_KIND == 2
                vec3 c = textureLod(envMap, r, roughness * envParams.z).rgb;
            #else
                vec2 uv = vec2(atan(r.x, -r.z) / (2.0 * PI) + 0.5, acos(clamp(r.y, -1.0, 1.0)) / PI);
                vec3 c = textureLod(envMap, uv, roughness * envParams.z).rgb;
            #endif
            #if ENV_KIND == 4
                return c * envParams.w * envParams.x; // already linear light
            #else
                return pow(c, vec3(2.2)) * envParams.w * envParams.x;
            #endif
            }

            #endif

            // How much of a surface's reflection the sky supplies: a fit to the split-sum integral.
            vec3 envBrdf(vec3 f0, float roughness, float nv) {
                const vec4 c0 = vec4(-1.0, -0.0275, -0.572, 0.022);
                const vec4 c1 = vec4(1.0, 0.0425, 1.04, -0.04);
                vec4 r = roughness * c0 + c1;
                float a004 = min(r.x * r.x, exp2(-9.28 * nv)) * r.x + r.y;
                vec2 ab = vec2(-1.04, 1.04) * a004 + r.zw;
                return f0 * ab.x + ab.y;
            }

            float unpackDepth(vec3 c) {
                return dot(c, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0));
            }

            // The part of the shadow atlas the current lookup may read, in texture coordinates, so a soft edge never
            // reaches into a neighbouring tile.
            vec2 tileMin;
            vec2 tileMax;

            // 1 if a point at the given depth is lit as seen through the atlas at tap, 0 if something is in front of it.
            float shadowLit(vec2 tap, float depth) {
                tap = clamp(tap, tileMin + 0.5 * shadowGlobal.xy, tileMax - 0.5 * shadowGlobal.xy);
                float stored = unpackDepth(textureLod(shadowMap, tap, 0.0).rgb);
                return depth > stored ? 0.0 : 1.0;
            }

            //@FILTER_FUNCTIONS

            // The edge of a shadow worked out from the map: 0 is one lookup, 1 a 4x4 block weighted like a bilinear
            // filter so the edge moves smoothly instead of in steps, 2 a wider 6x6 block. The pattern is stretched about
            // the point by the light's softness, 1 for the plain filter.
            float filterShadow(int id, vec2 uv, float depth, vec2 texel, float softness) {
                //@FILTER_CASES
                if (id == 0) return shadowLit(uv, depth);
                vec2 size = 1.0 / texel;
                vec2 t = uv * size - 0.5;
                vec2 base = (floor(t) + 0.5) / size;
                vec2 f = fract(t);
                int r = id == 2 ? 2 : 1;
                float lit = 0.0;
                float total = 0.0;
                for (int x = -r; x <= r + 1; x++) {
                    float wx = x == -r ? 1.0 - f.x : (x == r + 1 ? f.x : 1.0);
                    for (int y = -r; y <= r + 1; y++) {
                        float wy = y == -r ? 1.0 - f.y : (y == r + 1 ? f.y : 1.0);
                        vec2 tap = uv + ((base - uv) + vec2(float(x), float(y)) * texel) * softness;
                        lit += wx * wy * shadowLit(tap, depth);
                        total += wx * wy;
                    }
                }
                return lit / total;
            }

            //@RAY_FUNCTIONS

            // 1 where light i reaches the point, 0 where something is in the way, with a soft edge. Picks the light's view:
            // a directional light's cascade by how far the point is from the camera, a point light's side by the direction
            // from the light. A spot or point light's map is perspective and holds the distance along the view axis scaled
            // to 0..1; a directional light's holds depth.
            float shadowFor(int i, vec3 worldPos, vec3 n, vec3 l) {
                vec4 info = lightShadow[i];
                //@RAY_SHADOW
                int first = int(info.x + 0.5);
                int count = int(info.y + 0.5);
                int kind = int(lightVec[i].w + 0.5);
                int view = first;
                if (kind == 0) {
                    if (count > 1) {
                        float depthAlong = dot(worldPos - cameraPos.xyz, cameraFwd.xyz);
                        view = -1;
                        for (int k = 0; k < 4; k++) {
                            if (k >= count) break;
                            if (depthAlong <= lightSplits[i][k]) {
                                view = first + k;
                                break;
                            }
                        }
                        if (view < 0) return 1.0;
                    }
                } else if (kind == 1) {
                    vec3 d = worldPos - lightVec[i].xyz;
                    vec3 a = abs(d);
                    int face = (a.x >= a.y && a.x >= a.z) ? (d.x > 0.0 ? 0 : 1) : (a.y >= a.z ? (d.y > 0.0 ? 2 : 3) : (d.z > 0.0 ? 4 : 5));
                    view = first + face;
                }
                ShadowView sv = views[view];
                bool persp = kind != 0;
                float ndl = clamp(dot(n, l), 0.0, 1.0);
                float scale = persp ? (sv.viewProj * vec4(worldPos, 1.0)).w : 1.0;
                vec3 p = worldPos + n * (sv.params.x * scale * (1.0 - ndl * 0.5));
                vec4 lp = sv.viewProj * vec4(p, 1.0);
                if (persp && lp.w <= sv.params.z) return 1.0;
                vec3 proj = lp.xyz / lp.w;
                // Where the point lands in its tile, from the tile's top-left corner.
                vec2 inTile = vec2(proj.x * 0.5 + 0.5, 0.5 - proj.y * 0.5);
                float depth = persp ? (lp.w - sv.params.z) / (sv.params.w - sv.params.z) : proj.z;
                if (inTile.x < 0.0 || inTile.x > 1.0 || inTile.y < 0.0 || inTile.y > 1.0 || depth > 1.0) return 1.0;
                float bias = sv.params.y * scale * (1.0 + (1.0 - ndl) * 2.0);
                // Atlas coordinates run from the top; an OpenGL texture's rows run from the bottom.
                vec2 uv = sv.rect.xy + inTile * sv.rect.zw;
                tileMin = sv.rect.xy;
                tileMax = sv.rect.xy + sv.rect.zw;
                if (shadowGlobal.z > 0.5) {
                    uv.y = 1.0 - uv.y;
                    float t = tileMin.y;
                    tileMin.y = 1.0 - tileMax.y;
                    tileMax.y = 1.0 - t;
                }
                return filterShadow(int(info.z + 0.5), uv, depth - bias, shadowGlobal.xy, info.w);
            }

            //@FALLOFF_FUNCTIONS

            // How much of a light's strength is left at a distance from it: 0 is a smooth window to nothing at the
            // range, 1 a straight line to nothing at the range, 2 no fading.
            float falloff(int id, float dist, float range) {
                //@FALLOFF_CASES
                if (id == 1) return clamp(1.0 - dist / range, 0.0, 1.0);
                if (id == 2) return 1.0;
                float x = clamp(1.0 - (dist * dist) / (range * range), 0.0, 1.0);
                return x * x;
            }

            // The cosine, to the axis, of the round cone that would just reach a point seen along v (a unit vector from the
            // light) from a cone of another shape: aspect is its height over its width, square 0 for oval to 1 for a
            // rectangle, and right the way across its width. c is the cosine of v to the axis. Used for a round cone as is.
            float shapedCos(vec3 v, float c, vec3 axis, vec3 right, float aspect, float square) {
                if (c <= 0.0) return -1.0;
                float x = dot(v, right) / c;
                float y = dot(v, cross(right, axis)) / c / aspect;
                float t = mix(sqrt(x * x + y * y), max(abs(x), abs(y)), square);
                return inversesqrt(1.0 + t * t);
            }

            // How much of a spot light's strength a point at cosine c to the axis gets: a ramp from the outer cosine to the
            // inner one, bent by curve (1 is straight).
            float coneRamp(float c, float outerCos, float innerCos, float curve) {
                float s = clamp((c - outerCos) / max(innerCos - outerCos, 1e-4), 0.0, 1.0);
                return curve == 1.0 ? s : pow(s, curve);
            }

            // The direction to light i from a point, and how much of it arrives before the surface's angle and shadow.
            float lightAt(int i, vec3 worldPos, out vec3 l) {
                if (lightVec[i].w < 0.5) {
                    l = normalize(lightVec[i].xyz);
                    return 1.0;
                }
                vec3 d = lightVec[i].xyz - worldPos;
                float dist = length(d);
                l = d / max(dist, 0.0001);
                float atten = falloff(int(lightCone[i].y + 0.5), dist, lightColor[i].a);
                if (lightVec[i].w > 1.5) {
                    float c = dot(-l, lightDir[i].xyz);
                    if (lightCone[i].z != 1.0 || lightShape[i].w > 0.0) {
                        c = shapedCos(-l, c, lightDir[i].xyz, lightShape[i].xyz, lightCone[i].z, lightShape[i].w);
                    }
                    atten *= coneRamp(c, lightDir[i].w, lightCone[i].x, lightCone[i].w);
                }
                return atten;
            }

            //@CLUSTER_FUNCTIONS

            float distributionGGX(float nh, float a2) {
                float d = nh * nh * (a2 - 1.0) + 1.0;
                return a2 / (PI * d * d);
            }

            //@RAY_REFLECT_FUNCTIONS

            //@GI_FUNCTIONS

            // How far a texture coordinate moves for the point it reads to move by d, a distance along the surface in the world.
            // The surface's directions of increasing u and v come from the screen-space derivatives of the coordinate, and d is
            // put in terms of them (it is Cramer's rule on the plane of the surface, so a stretched or skewed mapping is right).
            vec2 uvShift(vec2 uv, vec3 n, vec3 d) {
                vec3 dp1 = dFdx(vWorldPos);
                vec3 dp2 = dFdy(vWorldPos);
                vec2 duv1 = dFdx(uv);
                vec2 duv2 = dFdy(uv);
                float det = duv1.x * duv2.y - duv1.y * duv2.x;
                if (abs(det) < 1e-20) return vec2(0.0);
                float invDet = 1.0 / det;
                vec3 pu = (dp1 * duv2.y - dp2 * duv1.y) * invDet;
                vec3 pv = (dp2 * duv1.x - dp1 * duv2.x) * invDet;
                float area = dot(cross(pu, pv), n);
                if (abs(area) < 1e-20) return vec2(0.0);
                return vec2(dot(cross(d, pv), n), dot(cross(pu, d), n)) / area;
            }

            // The fraction of the height map's depth where a view ray, going down into the surface, meets it (parallax occlusion
            // mapping): stepped along in layers until the ray is under the surface, then the last two steps are blended to find
            // where it crossed. full is the shift of the texture coordinate when the ray has gone all the way down.
            float parallaxDepth(vec2 uv, vec2 full, vec2 ddx, vec2 ddy, float facing) {
                int layers = int(mix(48.0, 12.0, facing));
                float prevS = 0.0;
                float prevF = textureGrad(heightTexture, uv, ddx, ddy).r - 1.0;
                for (int i = 1; i <= layers; i++) {
                    float s = float(i) / float(layers);
                    float f = s + textureGrad(heightTexture, uv + full * s, ddx, ddy).r - 1.0;
                    if (f >= 0.0) return mix(prevS, s, clamp(-prevF / max(f - prevF, 1e-5), 0.0, 1.0));
                    prevS = s;
                    prevF = f;
                }
                return 1.0;
            }

            //@SURFACE_FUNCTIONS

            void main() {
                int mode = int(vParams.z + 0.5);
                int flags = int(vExtra.w + 0.5);
                // Each texture reads the first set of texture coordinates or the second, as its material says.
                vec2 uvBase = (flags & 4) != 0 ? vUv1 : vUv;
                vec2 uvNormal = (flags & 8) != 0 ? vUv1 : vUv;
                vec2 uvMetalRough = (flags & 16) != 0 ? vUv1 : vUv;
                vec2 uvOcclusion = (flags & 32) != 0 ? vUv1 : vUv;
                vec2 uvEmissive = (flags & 64) != 0 ? vUv1 : vUv;
                // The normal map's frame is worked out from the coordinates the surface really has, not the ones a height map moved.
                vec2 uvFrame = uvNormal;
                float heightDepth = float(flags >> """ + FLAG_HEIGHT_SHIFT + """
            ) / """ + (float) FLAG_HEIGHT_UNITS + """
            ;
                if (heightDepth > 0.0) {
                    // The height map moves where every texture is read, as if the surface were deep: a point lower down is seen
                    // further along the line of sight, so it shifts away from the camera as the camera goes round.
                    vec2 uvHeight = (flags & 128) != 0 ? vUv1 : vUv;
                    vec3 sn = normalize(vNormal);
                    if (!gl_FrontFacing) sn = -sn;
                    vec3 toEye = normalize(cameraPos.xyz - vWorldPos);
                    float facing = clamp(dot(toEye, sn), 0.0, 1.0);
                    // The ray's way along the surface for each unit it goes down; the last of the angle is left out so that a surface
                    // seen edge on does not fling the texture across itself.
                    vec3 along = -(toEye - sn * dot(toEye, sn)) / max(facing, 0.2) * heightDepth;
                    vec2 full = uvShift(uvHeight, sn, along);
                    float s = parallaxDepth(uvHeight, full, dFdx(uvHeight), dFdy(uvHeight), facing);
                    vec2 shift = full * s;
                    // The other set of coordinates, for the textures that read it, is moved by the same distance along the surface.
                    vec3 moved = along * s;
                    bool heightOn1 = (flags & 128) != 0;
                    vec2 shift0 = heightOn1 ? ((flags & 124) != 124 ? uvShift(vUv, sn, moved) : vec2(0.0)) : shift;
                    vec2 shift1 = heightOn1 ? shift : ((flags & 124) != 0 ? uvShift(vUv1, sn, moved) : vec2(0.0));
                    uvBase += (flags & 4) != 0 ? shift1 : shift0;
                    uvNormal += (flags & 8) != 0 ? shift1 : shift0;
                    uvMetalRough += (flags & 16) != 0 ? shift1 : shift0;
                    uvOcclusion += (flags & 32) != 0 ? shift1 : shift0;
                    uvEmissive += (flags & 64) != 0 ? shift1 : shift0;
                }
                vec4 tex = texture(baseTexture, uvBase, cameraFwd.w);
                vec3 albedo = pow(tex.rgb * vTint.rgb, vec3(2.2));
                float alpha = tex.a * vTint.a;
                //@SURFACE_CODE
                if (alpha < vParams.w) discard;
                // A node changing level of detail draws both levels for a moment, each in the pixels the other leaves.
                int lodFade = (int(vExtra2.y + 0.5) >> 1) & 4095;
                if (lodFade != 0) {
                    float share = float((lodFade >> 4) & 255) / 255.0;
                    vec2 cell = gl_FragCoord.xy + float((lodFade >> 1) & 7) * vec2(5.588238, 3.149);
                    float h = fract(52.9829189 * fract(dot(cell, vec2(0.06711056, 0.00583715))));
                    if ((lodFade & 1) != 0 ? h < share : h >= share) discard;
                }
                //@IMPOSTOR_SURFACE

                //@GI_UNLIT
                //@GUIDE_UNLIT
                vec3 lit = albedo;
                if (mode != 2) {
                    vec3 n = normalize(vNormal);
                    if (!gl_FrontFacing) n = -n;
                    vec3 dp1 = dFdx(vWorldPos);
                    vec3 dp2 = dFdy(vWorldPos);
                    vec2 duv1 = dFdx(uvFrame);
                    vec2 duv2 = dFdy(uvFrame);
                    if ((flags & 1) != 0) {
                        // The surface's own directions of increasing u and v, solved from the screen-space derivatives
                        // (the same on both APIs, whichever way the screen's y runs). Image rows run down, so the
                        // bitangent, the direction of increasing green, is minus the direction of increasing v.
                        float det = duv1.x * duv2.y - duv1.y * duv2.x;
                        float invDet = abs(det) < 1e-20 ? 0.0 : 1.0 / det;
                        vec3 t = (dp1 * duv2.y - dp2 * duv1.y) * invDet;
                        vec3 b = -((dp2 * duv1.x - dp1 * duv2.x) * invDet);
                        t = t - n * dot(n, t);
                        b = b - n * dot(n, b);
                        float invMax = inversesqrt(max(max(dot(t, t), dot(b, b)), 1e-20));
                        vec3 tn = texture(normalTexture, uvNormal, cameraFwd.w).xyz * 2.0 - 1.0;
                        tn.xy *= vExtra2.x;
                        n = normalize(mat3(t * invMax, b * invMax, n) * tn);
                    }
                    //@SURFACE_NORMAL
                    //@GI_OUTPUT
                    vec3 v = normalize(cameraPos.xyz - vWorldPos);
                    int count = int(params.x);
                    bool receives = (flags & 2) != 0;

                    if (mode == 1) {
                        vec4 mr = texture(metalRoughTexture, uvMetalRough, cameraFwd.w);
                        float roughness = clamp(vParams.y * mr.g, 0.04, 1.0);
                        float metallic = clamp(vParams.x * mr.b, 0.0, 1.0);
                        //@SURFACE_PBR
                        float occlusion = texture(occlusionTexture, uvOcclusion, cameraFwd.w).r;
                        vec3 f0 = mix(vec3(0.04), albedo, metallic);
                        vec3 diffuseColor = albedo * (1.0 - metallic);
                        float a = roughness * roughness;
                        float a2 = a * a;
                        float k = (roughness + 1.0) * (roughness + 1.0) / 8.0;
                        float nv = max(dot(n, v), 1e-4);
                        //@GUIDE_PBR
                        //@PBR_AMBIENT
                        for (int i = 0; i < """ + Scene3D.MAX_LIGHTS + """
            ; i++) {
                            if (i >= count) break;
                            vec3 l;
                            float atten = lightAt(i, vWorldPos, l);
                            if (atten <= 0.0) continue;
                            float nl = max(dot(n, l), 0.0);
                            if (nl <= 0.0) continue;
                            if (receives && lightShadow[i].y > 0.5) atten *= shadowFor(i, vWorldPos, n, l);
                            vec3 h = normalize(l + v);
                            float nh = max(dot(n, h), 0.0);
                            float vh = max(dot(v, h), 0.0);
                            vec3 f = f0 + (1.0 - f0) * pow(1.0 - vh, 5.0);
                            float g = (nv / (nv * (1.0 - k) + k)) * (nl / (nl * (1.0 - k) + k));
                            vec3 spec = distributionGGX(nh, a2) * g * f / max(4.0 * nv * nl, 1e-4);
                            // The light's intensity is irradiance over pi, so a white light of 1 lights a white surface to 1.
                            lit += ((vec3(1.0) - f) * diffuseColor + PI * spec) * lightColor[i].rgb * atten * nl;
                        }
                        //@CLUSTER_PBR
                        lit += vExtra.xyz * pow(texture(emissiveTexture, uvEmissive, cameraFwd.w).rgb, vec3(2.2));
                    } else {
                        //@GUIDE_CLASSIC
                        //@CLASSIC_AMBIENT
                        for (int i = 0; i < """ + Scene3D.MAX_LIGHTS + """
            ; i++) {
                            if (i >= count) break;
                            vec3 l;
                            float atten = lightAt(i, vWorldPos, l);
                            if (atten <= 0.0) continue;
                            float ndl = max(dot(n, l), 0.0);
                            if (ndl <= 0.0) continue;
                            if (receives && lightShadow[i].y > 0.5) atten *= shadowFor(i, vWorldPos, n, l);
                            vec3 radiance = lightColor[i].rgb * atten;
                            lit += albedo * radiance * ndl;
                            vec3 h = normalize(l + v);
                            lit += radiance * vParams.x * pow(max(dot(n, h), 0.0), vParams.y);
                        }
                        //@CLUSTER_CLASSIC
                    }
                }
                //@SURFACE_LIT
                if (fog.a > 0.0) {
                    float dist = length(cameraPos.xyz - vWorldPos);
                    float height = 0.5 * (cameraPos.y + vWorldPos.y);
                    float k = dist * fog.a * exp(-fogParams.x * max(height, 0.0));
                    float amount = 1.0 - exp(-k * k);
                    lit = (int(vExtra2.y + 0.5) & 1) != 0 ? lit * (1.0 - amount) : mix(lit, fog.rgb, amount);
                }
                vec3 exposed = lit * fogParams.y;
                // Bloom keeps the light as it is (fogParams.w is 1) and tone maps the whole picture afterwards.
                outColor = fogParams.w > 0.5 ? vec4(min(exposed, vec3(65000.0)), alpha)
                        : vec4(pow(toneMap(exposed, int(fogParams.z + 0.5)), vec3(1.0 / 2.2)), alpha);
            }
            """;

    /**
     * The previous frame's model matrix of each instance, at locations 12 to 15 of a vertex buffer of its own. A skinned
     * mesh has none (its joints are the transform), and its previous position is taken to be this one.
     */
    private static final String PREV_INPUTS = """
            layout(location = 12) in vec4 iPrev0;
            layout(location = 13) in vec4 iPrev1;
            layout(location = 14) in vec4 iPrev2;
            layout(location = 15) in vec4 iPrev3;
            """;

    /**
     * What the velocity pass and its sky read: the jittered view-projection the picture is drawn with, the same without the
     * jitter, last frame's without it, and {@code screen}: the render size and, in z, +1 where the image's rows run up
     * the picture (OpenGL) and -1 where they run down (Vulkan).
     */
    private static final String VELOCITY_BLOCK = """
            layout(set = 0, binding = 0) uniform Velocity {
                mat4 viewProj;
                mat4 unjittered;
                mat4 previous;
                vec4 screen;
            };
            """;

    /**
     * Draws the solid objects where the scene does (with the same jitter) and works out in the fragment shader how far each
     * pixel moved since the last frame: the clip position of the point now and of the same point in the previous frame,
     * both without jitter, interpolated across the triangle and divided there.
     */
    static String velocityVertex(boolean skinned, boolean morph) {
        return "#version 450\n" + INPUTS + (skinned ? SKIN_INPUTS : PREV_INPUTS) + (morph ? MORPH_INPUTS : "") + UV_TRANSFORM + VELOCITY_BLOCK + """
                layout(location = 0) out vec2 vUv;
                layout(location = 1) flat out vec4 vTint;
                layout(location = 2) flat out vec4 vParams;
                layout(location = 3) out vec4 vCurrent;
                layout(location = 4) out vec4 vPrevious;
                void main() {
                """ + morphed(morph) + (skinned ? """
                    mat4 skin = aWeights.x * joints[int(aJoints.x)] + aWeights.y * joints[int(aJoints.y)]
                              + aWeights.z * joints[int(aJoints.z)] + aWeights.w * joints[int(aJoints.w)];
                    vec4 world = skin * vec4(mPos, 1.0);
                    vec4 worldBefore = world;
                """ : """
                    vec4 world = mat4(iModel0, iModel1, iModel2, iModel3) * vec4(mPos, 1.0);
                    vec4 worldBefore = mat4(iPrev0, iPrev1, iPrev2, iPrev3) * vec4(mPos, 1.0);
                """) + """
                    vUv = transformUv(aUv);
                    vTint = iTint;
                    vParams = iParams;
                    gl_Position = viewProj * world;
                    vCurrent = unjittered * world;
                    vPrevious = previous * worldBefore;
                }
                """;
    }

    /**
     * The motion in render pixels along the image's own axes, previous position minus this one, in the first two channels.
     */
    static final String VELOCITY_FRAGMENT = "#version 450\n" + """
            layout(location = 0) in vec2 vUv;
            layout(location = 1) flat in vec4 vTint;
            layout(location = 2) flat in vec4 vParams;
            layout(location = 3) in vec4 vCurrent;
            layout(location = 4) in vec4 vPrevious;
            """ + VELOCITY_BLOCK + """
            layout(set = 0, binding = 2) uniform sampler2D baseTexture;
            layout(location = 0) out vec4 outColor;
            void main() {
                if (vParams.w > 0.0 && texture(baseTexture, vUv).a * vTint.a < vParams.w) discard;
                vec2 delta = vec2(0.0);
                // A point behind the camera last frame has no position on the screen to come from.
                if (vPrevious.w > 1e-4) delta = vPrevious.xy / vPrevious.w - vCurrent.xy / vCurrent.w;
                outColor = vec4(delta.x * 0.5 * screen.x, delta.y * 0.5 * screen.y * screen.z, 0.0, 1.0);
            }
            """;

    /**
     * The sky for the velocity pass: a triangle over the whole picture, a hair in front of the far plane, whose motion is
     * the turning of the camera alone. The direction through each pixel is found with the inverse of the view-projection,
     * and put through last frame's as a direction (w of 0), which has no position, since the sky is infinitely far.
     * {@code eye} is the camera's position now.
     */
    static final String SKY_MOTION_VERTEX = "#version 450\n" + """
            layout(location = 0) in vec2 aPos;
            layout(location = 0) out vec2 vNdc;
            void main() {
                vNdc = aPos;
                gl_Position = vec4(aPos, 0.99999994, 1.0);
            }
            """;

    static final String SKY_MOTION_FRAGMENT = "#version 450\n" + """
            layout(location = 0) in vec2 vNdc;
            layout(set = 0, binding = 0) uniform SkyMotion {
                mat4 invViewProj;
                mat4 prevViewProj;
                vec4 eye;
                vec4 screen;
            };
            layout(location = 0) out vec4 outColor;
            void main() {
                vec4 farPoint = invViewProj * vec4(vNdc, 1.0, 1.0);
                vec3 direction = farPoint.xyz / farPoint.w - eye.xyz;
                vec4 before = prevViewProj * vec4(direction, 0.0);
                vec2 delta = vec2(0.0);
                if (before.w > 1e-4) delta = before.xy / before.w - vNdc;
                outColor = vec4(delta.x * 0.5 * screen.x, delta.y * 0.5 * screen.y * screen.z, 0.0, 1.0);
            }
            """;

    static String shadowVertex(boolean skinned, boolean morph) {
        return "#version 450\n" + INPUTS + (skinned ? SKIN_INPUTS : "") + (morph ? MORPH_INPUTS : "") + UV_TRANSFORM + """
                layout(set = 0, binding = 0) uniform ShadowFrame { mat4 lightViewProj; vec4 shadowMode; };
                layout(location = 0) out vec2 vUv;
                layout(location = 1) flat out vec4 vTint;
                layout(location = 2) flat out vec4 vParams;
                void main() {
                """ + morphed(morph) + (skinned ? """
                    mat4 skin = aWeights.x * joints[int(aJoints.x)] + aWeights.y * joints[int(aJoints.y)]
                              + aWeights.z * joints[int(aJoints.z)] + aWeights.w * joints[int(aJoints.w)];
                    vec4 world = skin * vec4(mPos, 1.0);
                """ : """
                    vec4 world = mat4(iModel0, iModel1, iModel2, iModel3) * vec4(mPos, 1.0);
                """) + """
                    vUv = transformUv(aUv);
                    vTint = iTint;
                    vParams = iParams;
                    gl_Position = lightViewProj * world;
                }
                """;
    }

    /**
     * Writes the depth, packed into the three colour channels because the shadow map is an ordinary colour target. For the depth
     * pass ({@code shadowMode.w}) it writes the distance itself, see {@link #DISTANCE_PACKING}.
     */
    static final String SHADOW_FRAGMENT = "#version 450\n" + DISTANCE_PACKING + """
            layout(location = 0) in vec2 vUv;
            layout(location = 1) flat in vec4 vTint;
            layout(location = 2) flat in vec4 vParams;
            layout(set = 0, binding = 0) uniform ShadowFrame { mat4 lightViewProj; vec4 shadowMode; };
            layout(set = 0, binding = 2) uniform sampler2D baseTexture;
            layout(location = 0) out vec4 outColor;
            void main() {
                if (vParams.w > 0.0 && texture(baseTexture, vUv).a * vTint.a < vParams.w) discard;
                if (shadowMode.w > 0.5) {
                    outColor = packDistance(1.0 / gl_FragCoord.w);
                    return;
                }
                float d = gl_FragCoord.z;
                // A perspective (spot light) map stores the distance along the axis, scaled to 0..1, so the bias is even.
                if (shadowMode.x > 0.5) d = clamp((1.0 / gl_FragCoord.w - shadowMode.y) / (shadowMode.z - shadowMode.y), 0.0, 1.0);
                vec3 enc = fract(d * vec3(1.0, 255.0, 65025.0));
                enc -= enc.yzz * vec3(1.0 / 255.0, 1.0 / 255.0, 0.0);
                outColor = vec4(enc, 1.0);
            }
            """;

    static final String SKY_VERTEX = "#version 450\n" + """
            layout(location = 0) in vec2 aPos;
            layout(set = 0, binding = 0) uniform Sky {
                vec4 forward;
                vec4 right;
                vec4 up;
                vec4 top;
                vec4 horizon;
                vec4 bottom;
            };
            layout(location = 0) out vec3 vDir;
            void main() {
                vDir = forward.xyz + aPos.x * right.xyz * right.w + aPos.y * up.xyz * up.w;
                gl_Position = vec4(aPos, 1.0, 1.0);
            }
            """;

    private static final String SKY_BLOCK = """
            layout(location = 0) in vec3 vDir;
            layout(set = 0, binding = 0) uniform Sky {
                vec4 forward;
                vec4 right;
                vec4 up;
                vec4 top;
                vec4 horizon;
                vec4 bottom;
            };
            layout(location = 0) out vec4 outColor;
            // forward.w is 1 when bloom keeps the light linear: a sky of 8-bit colours is decoded then, and tone mapped
            // with the rest of the picture.
            vec3 fromDisplay(vec3 c) { return forward.w > 0.5 ? pow(c, vec3(2.2)) : c; }
            """;

    static final String SKY_GRADIENT_FRAGMENT = "#version 450\n" + SKY_BLOCK + """
            void main() {
                float t = normalize(vDir).y;
                vec3 color = t >= 0.0 ? mix(horizon.rgb, top.rgb, pow(t, 0.6)) : mix(horizon.rgb, bottom.rgb, pow(-t, 0.6));
                outColor = vec4(fromDisplay(color * top.a), 1.0);
            }
            """;

    static final String SKY_CUBE_FRAGMENT = "#version 450\n" + SKY_BLOCK + """
            layout(set = 0, binding = 1) uniform samplerCube skyTexture;
            void main() {
                outColor = vec4(fromDisplay(texture(skyTexture, normalize(vDir)).rgb * top.a), 1.0);
            }
            """;

    /**
     * A sky of linear light with no upper limit: it takes the scene's exposure and tone mapping (the sky block's horizon
     * holds them: x the exposure, y the tone mapper) and the sky's brightness (top.a), and is gamma encoded at the end.
     */
    static final String SKY_EQUIRECT_HDR_FRAGMENT = "#version 450\n" + SKY_BLOCK + """
            layout(set = 0, binding = 1) uniform sampler2D skyTexture;
            """ + TONE_MAP + """
            void main() {
                vec3 d = normalize(vDir);
                vec2 uv = vec2(atan(d.x, -d.z) / (2.0 * 3.14159265) + 0.5, acos(clamp(d.y, -1.0, 1.0)) / 3.14159265);
                vec3 c = textureLod(skyTexture, uv, 0.0).rgb * top.a * horizon.x;
                outColor = forward.w > 0.5 ? vec4(min(c, vec3(65000.0)), 1.0)
                        : vec4(pow(toneMap(c, int(horizon.y + 0.5)), vec3(1.0 / 2.2)), 1.0);
            }
            """;

    static final String SKY_EQUIRECT_FRAGMENT = "#version 450\n" + SKY_BLOCK + """
            layout(set = 0, binding = 1) uniform sampler2D skyTexture;
            void main() {
                vec3 d = normalize(vDir);
                vec2 uv = vec2(atan(d.x, -d.z) / (2.0 * 3.14159265) + 0.5, acos(clamp(d.y, -1.0, 1.0)) / 3.14159265);
                outColor = vec4(fromDisplay(textureLod(skyTexture, uv, 0.0).rgb * top.a), 1.0);
            }
            """;
}
