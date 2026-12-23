# Effects

[Documentation](../README.md) › [3D](README.md) › Effects

What makes a scene look alive once it is lit: smoke, sparks and exhaust, marks where shots land, materials with a shader of
their own, and what a camera and dusty air add to the picture. Everything here works on OpenGL and Vulkan and is off, or not
there, until you ask for it.

- [Particles](#particles)
- [Decals](#decals)
- [Shaders on a material](#shaders-on-a-material)
- [Lens flare](#lens-flare)
- [Motion blur](#motion-blur)
- [Light in the air](#light-in-the-air)

## Particles

A `ParticleEffect3D` is the recipe: speed, lifetime, size, colours. A `Particles3D` is a system that follows it, put on a
node, which it is let go from.

```java nocompile
ParticleEffect3D exhaust = new ParticleEffect3D()
        .speed(5f, 7f).spread(5f)                  // a narrow jet
        .lifetime(0.25f, 0.45f)
        .size(0.45f, 0.6f).endScale(0.2f)          // shrinks to a fifth
        .color(new Color(0.7f, 0.85f, 1f, 1f), new Color(0.2f, 0.45f, 1f, 1f))
        .brightness(3f, 1f)                        // brighter than white, so bloom makes it glow
        .additive(true);

engine.setParticles(new Particles3D(exhaust, 800)  // at most 800 alive
        .setRate(500f)                             // a second
        .setDirection(new Vec3(1, 0, 0)));         // in the node's own space, so it turns with the ship
```

An explosion is a burst, with a sheet of animated frames:

```java nocompile
ParticleEffect3D explosion = new ParticleEffect3D().texture(sheet).sheet(8, 8) // 64 frames, played once over the life
        .speed(2f, 6f).drag(2f).lifetime(0.6f, 1.1f).size(0.8f, 1.4f).endScale(2.5f)
        .brightness(8f, 0.5f).softness(0.5f);

Particles3D explosions = new Particles3D(explosion, 400);
scene.add(new Node3D("explosions").setParticles(explosions));
explosions.burstAt(point, normal, 40);             // anywhere in the scene, as often as you like
```

| `ParticleEffect3D` | |
|---|---|
| `texture`, `sheet`, `framesPerSecond` | The picture, or a grid of frames melting into each other. Without one a particle is a soft dot |
| `speed`, `spread`, `drag`, `gravity` | How it flies. A spread of 0 is a straight jet, 180 (the default) is every way |
| `size`, `endScale`, `rotation`, `spin` | How big, and how it grows and turns |
| `color`, `brightness`, `fade` | The colours it goes through, how much light it gives, how it appears and vanishes |
| `additive` | Adds light (fire, sparks) in place of covering what is behind (smoke) |
| `softness` | How far in front of a solid surface it starts to fade, so smoke has no hard line where it cuts into a hull |
| `stretch` | Draws it out along its flight, for sparks |
| `spawnRadius`, `inheritVelocity` | Where it starts, and how much of the emitter's speed it takes along |

- **Particles stay in the world** where they were let go, so a ship leaves a trail, spread evenly along the way it flew even when
  it is fast. `setLocal(true)` keeps them with the node.
- **They are not lit.** A particle has its own colour and brightness; pick smoke colours to match the scene. They cast no shadows.
- **Order:** a system is drawn in one call, sorted as a whole among the see-through surfaces by its middle. Two large systems that
  overlap are drawn one after the other, not mixed.
- **Cost:** they are moved on the CPU, once a frame. `softness` above 0 (the default is 0.25) needs a depth pass over the solid objects,
  shared by everything that reads it.
- Particles are made in code; they are not saved in scene files. A copied node gets a system of its own with none alive.

## Decals

A decal lays a picture onto a model: the triangles under it are cut out and given the picture, so it follows corners and curves, moves
with the model and is lit like it.

```java nocompile
Decals marks = new Decals(200);                    // keeps the newest 200

Hit hit = scene.pick(mouseX, mouseY, width, height);
if (hit != null) marks.add(hit, scorch, 0.6f);     // 0.6 units wide, turned at random

// A name on the hull, which nothing removes:
Decals.project(hull, new Vec3(0, 1, 2), Vec3.Z, nameMaterial, 3f, 0.6f, 0.5f, 0f);
```

The material's alpha is the mark's shape. Any material works: a normal map makes dents, an emissive one glowing embers.

- `project` takes the middle, the way the surface faces, the width and height, a **depth** (how far in front of and behind the point
  the surface may be) and a turn in degrees. It returns the new node, a child of the one it lies on, or null when there was nothing there.
- Faces steeper than about 78 degrees to the decal are left out; the picture would only be smeared along them.
- Cutting is CPU work done once, using the tree picking uses. Each decal is a node with a small mesh, so keep hundreds, not many
  thousands.
- **Skinned meshes take no decals**: their surface bends with the pose and the cut-out would not.
- `Node3D.setDecal(true)` draws a mesh of your own the same way, for markings you model yourself, such as lines on a runway.

## Shaders on a material

`MaterialShader.surface` puts your own GLSL into a normal scene material. The object is still culled, instanced, shadowed and fogged
as before, and lit, unless the material is unlit; your code only changes what the surface is.

```java nocompile
MaterialShader hot = MaterialShader.surface("hot_metal", """
        float d = distance(localPos, param[0].xyz);
        float heat = param[0].w * exp(-d * d * 8.0);
        s.emissive += vec3(4.0, 1.0, 0.15) * heat * heat;
        """);
Material hull = new Material(steel).setShader(hot);
Vec3 at = ship.worldMatrix().inverse().transformPoint(hit.point()); // localPos is in the mesh's own space
hull.setShaderParam(0, at.x(), at.y(), at.z(), heat);              // every frame, as it cools
```

`s` holds the surface: `color`, `alpha`, `emissive`, `normal`, `metallic`, `roughness`. Colours are linear light. Also there:

| | |
|---|---|
| `uv`, `worldPos`, `localPos`, `viewDir`, `time` | Where the pixel is, the way to the camera, and the scene's clock in seconds |
| `param[0]` to `param[7]` | Your values, from `Material.setShaderParam` |
| `shaderTexture` | A texture of your own, from `setShaderTexture` |
| `backdrop(offset)` | The solid things behind the surface, shifted by a share of the picture: heat shimmer, glass, a cloak |
| `surfaceDistance()`, `sceneDistance()` | How far this surface and the solid thing behind it are, for a glow where a shield meets a hull |

- Make the shader **once** and share it; objects differ by their parameters. Shaders with the same name and code are the same.
- A shader that does not compile is reported once in the log with the compiler's message, and its objects are drawn with the plain material.
- `backdrop` and `sceneDistance` make the surface see-through: it is drawn after the solid ones, and doesn't show other see-through
  surfaces or particles behind it. `backdrop` turns on the offscreen path the effects below use.
- Shadows, bounced light and reflections see the plain material.

## Lens flare

```java nocompile
scene.setLensFlare(1f);              // ghosts across the middle, and a ring
scene.setLensFlareStreak(0.6f);      // a blue streak, as from a widescreen film lens
scene.setLensFlareThreshold(3f);     // how bright something has to be; 1 is white
```

It is made from the finished picture, so it goes when something covers the light, and when the light leaves the picture. Give a sun or an
engine an emissive strength well above the threshold: `new Material(Color.BLACK).setEmissive(Color.WHITE, 30f)`. White walls and
an ordinary sky stay below the default of 1.5.

## Motion blur

```java nocompile
scene.setMotionBlur(0.5f);           // a film camera's; 1 is strong
```

Objects and the camera's own movement both smear, by the same length at any frame rate and never more than a twenty-fifth of
the picture's height. A moving ship smears over a still station, and the station keeps its edge.

- It costs a pass over the solid objects to find how each moved, which a [temporal upscaler](upscaling.md) shares.
- See-through surfaces and particles smear with whatever solid is behind them. A skinned mesh smears with the camera's movement only.
- Call `scene.resetTemporalHistory()` when the camera cuts to another place, or the first frame smears all the way there.

## Light in the air

```java nocompile
scene.setVolumetricLight(0.01f);             // how much of the light the air catches: 0.01 is a haze, 0.05 is thick
scene.setVolumetricLightDistance(24f);       // how far from the camera, in world units (60 by default)
scene.setVolumetricLightDirectionality(0.6f); // 0 glows evenly, 0.9 only when looking toward the light
```

Beams from spot lights, halos round lamps, and shafts between pillars, with shadows through the air behind whatever casts them
(a light needs `setCastShadow(true)` for that).

- The picture is made at half the size with 28 steps from the camera, for each light that is shaded one by one. The distance is what those
  steps are spread over, so set it to the size of the place: a shorter one is finer. Lights of the [light grid](lighting.md) light no air.
- It only adds light. Use [fog](lighting.md#fog) as well for air that hides what is far.

## In scene files

The last three are the [world's](scene-files.md) `lensFlare`, `lensFlareThreshold`, `lensFlareStreak`, `motionBlur`,
`volumetricLight`, `volumetricLightDistance` and `volumetricLightDirectionality`. Particles, decals and shaders are made in code.
