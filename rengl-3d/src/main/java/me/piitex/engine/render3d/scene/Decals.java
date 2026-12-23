package me.piitex.engine.render3d.scene;

import me.piitex.engine.render3d.math.Mat4;
import me.piitex.engine.render3d.math.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Pictures laid onto the surface of a model: burn marks and bullet holes where shots land, a ship's name, a logo, worn paint.
 * <p>
 * A decal is projected: a box is put on the surface, and the part of the model's triangles inside it is cut out and given the
 * picture, so it follows corners and curves. The cut-out is a node of its own, a child of the model, so it moves with it, and it
 * is lit by the scene with its own {@link Material}: any material works, with a normal map for dents or an emissive one for
 * embers. The material's alpha is the decal's shape. Cutting is work for the CPU, done once; a small mark on a detailed model
 * takes well under a millisecond.
 * <pre>{@code
 * Decals marks = new Decals(200);
 * Hit hit = scene.pick(shot);
 * if (hit != null) marks.add(hit, scorch, 0.6f);
 * }</pre>
 * {@link #project} makes a single one that nothing removes, for a name on a hull. Skinned meshes take no decals: their surface
 * bends with the pose and the cut-out would not. Not thread-safe with drawing; add them on the render thread.
 */
public final class Decals {
    /** The steepest a triangle may be to the decal's own direction, as a cosine: past it the picture is only smeared along it. */
    private static final float MIN_FACING = 0.2f;

    private final int max;
    private final Deque<Node3D> nodes = new ArrayDeque<>();

    /**
     * @param max how many to keep; past that each new one takes the oldest away
     */
    public Decals(int max) {
        this.max = Math.max(1, max);
    }

    /**
     * Puts a square mark where a shot landed, turned at random so that repeated ones look different.
     *
     * @param size how wide it is, in the scene's units
     * @return the decal's node, or null when nothing was there to put it on
     */
    public Node3D add(Hit hit, Material material, float size) {
        return add(hit, material, size, size, (float) (Math.random() * 360.0));
    }

    /**
     * @param width   across, in the scene's units
     * @param height  up
     * @param degrees how far the picture is turned, counter-clockwise; at 0 its top points up in the scene
     * @return the decal's node, or null when nothing was there to put it on
     */
    public Node3D add(Hit hit, Material material, float width, float height, float degrees) {
        return keep(project(hit.node(), hit.instance(), hit.point(), hit.normal(), material, width, height, Math.max(width, height) * 0.5f, degrees));
    }

    private Node3D keep(Node3D decal) {
        if (decal == null) return null;
        nodes.addLast(decal);
        while (nodes.size() > max) detach(nodes.removeFirst());
        return decal;
    }

    private static void detach(Node3D decal) {
        if (decal.getParent() != null) decal.getParent().remove(decal);
    }

    /**
     * Takes one away before its time.
     */
    public void remove(Node3D decal) {
        if (nodes.remove(decal)) detach(decal);
    }

    /**
     * Takes all of them away.
     */
    public void clear() {
        for (Node3D decal : nodes) detach(decal);
        nodes.clear();
    }

    public int size() {
        return nodes.size();
    }

    /**
     * Lays one picture onto a node's mesh and adds it to the node. Take it off again with {@link Node3D#remove}.
     *
     * @param point   the middle of the picture, in the scene
     * @param normal  the way the surface faces there, in the scene: the picture is seen from that side
     * @param width   across, in the scene's units
     * @param height  up
     * @param depth   how far in front of and behind the point the surface may be and still get the picture: small for a mark on
     *                one side of a thin wing, larger for a curved hull
     * @param degrees how far the picture is turned, counter-clockwise; at 0 its top points up in the scene
     * @return the decal's node, or null when no surface was inside the box, or the node has no mesh or a skinned one
     */
    public static Node3D project(Node3D node, Vec3 point, Vec3 normal, Material material, float width, float height, float depth, float degrees) {
        return project(node, -1, point, normal, material, width, height, depth, degrees);
    }

    private static Node3D project(Node3D node, int instance, Vec3 point, Vec3 normal, Material material, float width, float height, float depth, float degrees) {
        Mesh mesh = node.getMesh();
        if (mesh == null || mesh.isLines() || (node.getSkin() != null && mesh.isSkinned())) return null;
        if (!(width > 0f && height > 0f && depth > 0f)) throw new IllegalArgumentException("A decal needs a size: " + width + " by " + height + " by " + depth);
        // The mesh is cut in its own space; for a copy of an instanced node the result is then put where the copy is.
        Mat4 placed = instance < 0 || node.getInstances() == null ? Mat4.identity()
                : new Mat4(java.util.Arrays.copyOfRange(node.getInstances().matrixData(), instance * 16, instance * 16 + 16));
        Mat4 world = node.worldMatrix().mul(placed);

        Vec3 n = normal.normalized();
        Vec3 side = (Math.abs(n.y()) < 0.99f ? Vec3.UP : Vec3.Z.negate()).cross(n).normalized(), top = n.cross(side);
        float cos = (float) Math.cos(Math.toRadians(degrees)), sin = (float) Math.sin(Math.toRadians(degrees));
        Vec3 right = side.mul(cos).add(top.mul(sin)), up = top.mul(cos).sub(side.mul(sin));
        // The box, from -1 to 1 on each axis, in the scene.
        Vec3 x = right.mul(width * 0.5f), y = up.mul(height * 0.5f), z = n.mul(depth);
        Mat4 box = new Mat4(new float[]{x.x(), x.y(), x.z(), 0f, y.x(), y.y(), y.z(), 0f, z.x(), z.y(), z.z(), 0f, point.x(), point.y(), point.z(), 1f});
        Mat4 boxInverse = box.inverse(), worldInverse = world.inverse();
        if (boxInverse == null || worldInverse == null) return null;
        Mat4 toBox = boxInverse.mul(world), fromBox = worldInverse.mul(box);

        float[] morph = node.activeMorph();
        float[] v = morph == null ? mesh.vertices() : mesh.morph(morph);
        int[] idx = mesh.indices();
        int[] candidates = morph == null ? mesh.bvh().overlapping(corners(fromBox)) : null;
        int count = candidates == null ? idx.length / 3 : candidates.length;
        Mat4 normals = world.normalMatrix(), placedNormals = placed.normalMatrix();
        List<float[]> out = new ArrayList<>();
        List<Integer> triangles = new ArrayList<>();
        for (int c = 0; c < count; c++) {
            int t = (candidates == null ? c : candidates[c]) * 3;
            float[][] polygon = new float[3][];
            Vec3[] corner = new Vec3[3];
            for (int k = 0; k < 3; k++) {
                int o = idx[t + k] * Mesh.FLOATS_PER_VERTEX;
                corner[k] = new Vec3(v[o], v[o + 1], v[o + 2]);
                Vec3 b = toBox.transformPoint(corner[k]);
                polygon[k] = new float[]{b.x(), b.y(), b.z(), v[o], v[o + 1], v[o + 2], v[o + 3], v[o + 4], v[o + 5]};
            }
            Vec3 face = normals.transformDirection(corner[1].sub(corner[0]).cross(corner[2].sub(corner[0])));
            float length = face.length();
            if (!(length > 0f) || face.dot(n) < MIN_FACING * length) continue;
            float[][] cut = clip(polygon);
            for (int k = 0; k < cut.length; k++) {
                if (k >= 2) {
                    triangles.add(out.size() - k);
                    triangles.add(out.size() - 1);
                    triangles.add(out.size());
                }
                out.add(cut[k]);
            }
        }
        if (triangles.isEmpty()) return null;

        float[] positions = new float[out.size() * 3], newNormals = new float[out.size() * 3], uvs = new float[out.size() * 2];
        for (int i = 0; i < out.size(); i++) {
            float[] p = out.get(i);
            Vec3 at = placed.transformPoint(new Vec3(p[3], p[4], p[5])), facing = placedNormals.transformDirection(new Vec3(p[6], p[7], p[8])).normalized();
            positions[i * 3] = at.x();
            positions[i * 3 + 1] = at.y();
            positions[i * 3 + 2] = at.z();
            newNormals[i * 3] = facing.x();
            newNormals[i * 3 + 1] = facing.y();
            newNormals[i * 3 + 2] = facing.z();
            uvs[i * 2] = p[0] * 0.5f + 0.5f;
            uvs[i * 2 + 1] = 0.5f - p[1] * 0.5f;
        }
        Mesh cutOut = new Mesh(positions, newNormals, uvs, triangles.stream().mapToInt(Integer::intValue).toArray());
        Node3D decal = new Node3D("decal", cutOut, material).setDecal(true).setPickable(false).setCastShadow(false).setReceiveShadow(node.isReceiveShadow());
        node.add(decal);
        return decal;
    }

    /** The box around the decal's box in the mesh's own space: {min xyz, max xyz}. */
    private static float[] corners(Mat4 fromBox) {
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int i = 0; i < 8; i++) {
            Vec3 p = fromBox.transformPoint(new Vec3((i & 1) == 0 ? -1f : 1f, (i & 2) == 0 ? -1f : 1f, (i & 4) == 0 ? -1f : 1f));
            b[0] = Math.min(b[0], p.x());
            b[1] = Math.min(b[1], p.y());
            b[2] = Math.min(b[2], p.z());
            b[3] = Math.max(b[3], p.x());
            b[4] = Math.max(b[4], p.y());
            b[5] = Math.max(b[5], p.z());
        }
        return b;
    }

    /**
     * The part of a polygon inside the box from -1 to 1 on the first three of each corner's numbers; the others are blended along
     * with them. Empty when none of it is.
     */
    static float[][] clip(float[][] polygon) {
        for (int plane = 0; plane < 6 && polygon.length > 0; plane++) {
            int axis = plane >> 1;
            float sign = (plane & 1) == 0 ? 1f : -1f;
            List<float[]> kept = new ArrayList<>(polygon.length + 1);
            for (int i = 0; i < polygon.length; i++) {
                float[] a = polygon[i], b = polygon[(i + 1) % polygon.length];
                float da = 1f - sign * a[axis], db = 1f - sign * b[axis];
                if (da >= 0f) kept.add(a);
                if ((da > 0f && db < 0f) || (da < 0f && db > 0f)) {
                    float f = da / (da - db);
                    float[] p = new float[a.length];
                    for (int k = 0; k < p.length; k++) p[k] = a[k] + (b[k] - a[k]) * f;
                    kept.add(p);
                }
            }
            polygon = kept.size() < 3 ? new float[0][] : kept.toArray(new float[0][]);
        }
        return polygon;
    }
}
