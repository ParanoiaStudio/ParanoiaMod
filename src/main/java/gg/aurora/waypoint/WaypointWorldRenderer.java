package gg.aurora.waypoint;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gg.aurora.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.List;

/** World rendering: the highlighted block or zone (outer faces and real edges only) and outline boxes. */
public final class WaypointWorldRenderer {
    private WaypointWorldRenderer() {}

    private static final int FULL_BRIGHT = 0xF000F0;

    // ---- maillage : seules les faces extérieures et les vraies arêtes, pas la grille entre deux blocs voisins

    /** Coordinates relative to origin (a block of the zone): floats stay precise far from 0 0 0. */
    record Mesh(BlockPos origin, float[] faces, float[] edges) {}

    private static final net.minecraft.core.Direction[] DIRS = net.minecraft.core.Direction.values();

    private static Mesh buildMesh(java.util.Collection<Long> cells) {
        java.util.Set<Long> set = cells instanceof java.util.Set<Long> st ? st : new java.util.HashSet<>(cells);
        it.unimi.dsi.fastutil.floats.FloatArrayList faces = new it.unimi.dsi.fastutil.floats.FloatArrayList();
        it.unimi.dsi.fastutil.floats.FloatArrayList edges = new it.unimi.dsi.fastutil.floats.FloatArrayList();
        java.util.Set<Long> seenEdges = new java.util.HashSet<>();
        final float eps = 0.004f;
        BlockPos origin = BlockPos.of(set.iterator().next());
        for (long c : set) {
            BlockPos p = BlockPos.of(c);
            int[] o = {p.getX() - origin.getX(), p.getY() - origin.getY(), p.getZ() - origin.getZ()};
            for (net.minecraft.core.Direction d : DIRS) {
                if (set.contains(p.relative(d).asLong())) continue;
                int a = d.getAxis().ordinal(), u = (a + 1) % 3, v = (a + 2) % 3;
                int sa = d.getAxisDirection().getStep();
                float pa = o[a] + (sa > 0 ? 1 + eps : -eps);
                float[][] q = new float[4][3];
                int[][] uv = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
                for (int i = 0; i < 4; i++) {
                    q[i][a] = pa;
                    q[i][u] = o[u] + uv[i][0];
                    q[i][v] = o[v] + uv[i][1];
                    faces.add(q[i][0]);
                    faces.add(q[i][1]);
                    faces.add(q[i][2]);
                }
                for (net.minecraft.core.Direction e : DIRS) {
                    if (e.getAxis() == d.getAxis()) continue;
                    BlockPos pe = p.relative(e);
                    boolean side = set.contains(pe.asLong()), diag = set.contains(pe.relative(d).asLong());
                    if (side && !diag) continue; // la face continue à plat sur le voisin : pas d'arête
                    int b = e.getAxis().ordinal(), w = 3 - a - b;
                    int se = e.getAxisDirection().getStep();
                    int[] min = o.clone();
                    if (sa > 0) min[a] += 1;
                    if (se > 0) min[b] += 1;
                    long key = BlockPos.asLong(min[0] + origin.getX(), min[1] + origin.getY(), min[2] + origin.getZ()) * 3 + w;
                    if (!seenEdges.add(key)) continue;
                    // décalée vers l'extérieur ; dans un creux (bloc en diagonale) on recule du côté e
                    float[] s0 = {min[0], min[1], min[2]};
                    s0[a] += sa * eps;
                    s0[b] += (diag ? -se : se) * eps;
                    float[] s1 = s0.clone();
                    s1[w] += 1;
                    for (float f : s0) edges.add(f);
                    for (float f : s1) edges.add(f);
                }
            }
        }
        return new Mesh(origin, faces.toFloatArray(), edges.toFloatArray());
    }

    private static Mesh mesh(Waypoint w) {
        if (w.mesh instanceof Mesh m && w.meshSize == w.blocks.size()) return m;
        java.util.List<Long> cells = new ArrayList<>(w.blocks.size());
        for (int[] b : w.blocks) cells.add(BlockPos.asLong(b[0], b[1], b[2]));
        Mesh m = buildMesh(cells);
        w.mesh = m;
        w.meshSize = w.blocks.size();
        return m;
    }

    private static final float[] EA = new float[3], EB = new float[3];

    private static void drawMesh(VertexConsumer vc, Matrix4f mat, Vec3 cam, Mesh m, int fill, int line) {
        // camera → origin in double, then small float offsets
        float cx = (float) (cam.x - m.origin().getX()), cy = (float) (cam.y - m.origin().getY()), cz = (float) (cam.z - m.origin().getZ());
        float[] f = m.faces();
        if ((fill >>> 24) > 0) for (int i = 0; i < f.length; i += 12)
            face(vc, mat, f[i] - cx, f[i + 1] - cy, f[i + 2] - cz, f[i + 3] - cx, f[i + 4] - cy, f[i + 5] - cz,
                    f[i + 6] - cx, f[i + 7] - cy, f[i + 8] - cz, f[i + 9] - cx, f[i + 10] - cy, f[i + 11] - cz, fill);
        float[] e = m.edges();
        if ((line >>> 24) > 0) for (int i = 0; i < e.length; i += 6) {
            EA[0] = e[i] - cx;
            EA[1] = e[i + 1] - cy;
            EA[2] = e[i + 2] - cz;
            EB[0] = e[i + 3] - cx;
            EB[1] = e[i + 4] - cy;
            EB[2] = e[i + 5] - cz;
            edge(vc, mat, EA, EB, line);
        }
    }

    // ===================================================================== bloc en surbrillance (monde)

    private static RenderType fillType, wallType;

    public static void renderWorld(PoseStack pose, MultiBufferSource consumers, Vec3 cam) {
        Minecraft mc = Minecraft.getInstance();
        if (!Settings.wpEnabled || Waypoints.hidden && Settings.wpHideRange <= 0 || consumers == null || mc.level == null || (WaypointStore.LIST.isEmpty() && !ZoneEditor.zonePicking && !ZoneEditor.blockPicking)) return;
        if (fillType == null) {
            fillType = RenderTypes.debugQuads();
            wallType = RenderTypes.textBackgroundSeeThrough();
        }
        String dim = mc.level.dimension().identifier().toString();
        double max = Settings.wpMaxDistance > 0 ? Settings.wpMaxDistance : 512;
        double hideMax = Waypoints.hideLimit(Double.MAX_VALUE);
        Matrix4f mat = pose.last().pose();
        if (ZoneEditor.zonePicking && mc.player != null) {
            BlockPos aim = Waypoints.target(mc);
            boolean confirming = ZoneEditor.zoneEnd != null;
            BlockPos a = ZoneEditor.zoneStart != null ? ZoneEditor.zoneStart : aim, b = confirming ? ZoneEditor.zoneEnd : aim;
            float pulse = 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 180.0);
            VertexConsumer pv = consumers.getBuffer(wallType);
            // zone : bleue en cours de visée, verte (plus franche) en attente de confirmation
            int tint = confirming ? 0x34C759 : 0x4DA3FF;
            box(pv, mat, (float) (Math.min(a.getX(), b.getX()) - cam.x) - 0.01f, (float) (Math.min(a.getY(), b.getY()) - cam.y) - 0.01f,
                    (float) (Math.min(a.getZ(), b.getZ()) - cam.z) - 0.01f, (float) (Math.max(a.getX(), b.getX()) + 1 - cam.x) + 0.01f,
                    (float) (Math.max(a.getY(), b.getY()) + 1 - cam.y) + 0.01f, (float) (Math.max(a.getZ(), b.getZ()) + 1 - cam.z) + 0.01f,
                    argbA(tint, (confirming ? 0.12f : 0.08f) + 0.06f * pulse), argbA(confirming ? tint : 0xFFFFFF, 0.9f));
            // coins posés : cube plein de couleur pour bien voir les deux blocs choisis
            if (ZoneEditor.zoneStart != null) cornerBox(pv, mat, cam, ZoneEditor.zoneStart, 0xFFD43A);
            if (confirming) cornerBox(pv, mat, cam, ZoneEditor.zoneEnd, 0xFFD43A);
            // bloc visé : contour qui épouse sa forme (dalle, escalier…), tant qu'on choisit un coin
            else blockOutline(pv, mat, cam, mc, aim, argbA(0xFFFFFF, 0.10f + 0.08f * pulse), 0xFFFFFFFF);
        }
        if (ZoneEditor.blockPicking && mc.player != null) {
            BlockPos aim = Waypoints.target(mc);
            float pulse = 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 180.0);
            VertexConsumer pv = consumers.getBuffer(wallType);
            if (!ZoneEditor.PICKED.isEmpty()) {
                if (ZoneEditor.pickMesh == null) ZoneEditor.pickMesh = buildMesh(ZoneEditor.PICKED);
                drawMesh(pv, mat, cam, ZoneEditor.pickMesh, argbA(0x4DA3FF, 0.16f + 0.06f * pulse), argbA(0xFFFFFF, 0.9f));
            }
            // bloc visé : vert = sera ajouté, orange = sera retiré, rouge = ne touche pas la sélection
            long ap = aim.asLong();
            int tint = ZoneEditor.PICKED.contains(ap) ? 0xFF9A2E : ZoneEditor.PICKED.isEmpty() || ZoneEditor.touches(ZoneEditor.PICKED, ap) ? 0x34C759 : 0xE8473E;
            blockOutline(pv, mat, cam, mc, aim, argbA(tint, 0.14f + 0.08f * pulse), argbA(tint, 1f));
        }
        for (int pass = 0; pass < 2; pass++) {
            VertexConsumer vc = null;
            for (Waypoint w : WaypointStore.LIST) {
                if (!w.block || !WaypointStore.shown(w) || !w.dim.equals(dim) || w.walls != (pass == 1) || !LabelStyles.block(w)) continue;
                double dx = w.x + 0.5 - cam.x, dy = w.y + 0.5 - cam.y, dz = w.z + 0.5 - cam.z;
                double d2 = dx * dx + dy * dy + dz * dz;
                if (!w.area && d2 > max * max || d2 > hideMax * hideMax) continue;
                if (vc == null) vc = consumers.getBuffer(pass == 1 ? wallType : fillType);
                if (w.area && w.blocks != null && !w.blocks.isEmpty()) {
                    drawMesh(vc, mat, cam, mesh(w), argbA(w.color, w.fill), argbA(w.color, w.outline));
                    continue;
                }
                if (w.area) {
                    box(vc, mat, (float) (w.minX() - cam.x) - 0.004f, (float) (w.minY() - cam.y) - 0.004f, (float) (w.minZ() - cam.z) - 0.004f,
                            (float) (w.maxX() + 1 - cam.x) + 0.004f, (float) (w.maxY() + 1 - cam.y) + 0.004f, (float) (w.maxZ() + 1 - cam.z) + 0.004f,
                            argbA(w.color, w.fill), argbA(w.color, w.outline));
                    continue;
                }
                BlockPos bp = new BlockPos(w.x, w.y, w.z);
                BlockState st = mc.level.getBlockState(bp);
                VoxelShape shape = st.getShape(mc.level, bp);
                List<AABB> boxes = shape.isEmpty() ? List.of(new AABB(0, 0, 0, 1, 1, 1)) : shape.toAabbs();
                for (AABB b : boxes) {
                    float x0 = (float) (w.x + b.minX - cam.x) - 0.002f, y0 = (float) (w.y + b.minY - cam.y) - 0.002f, z0 = (float) (w.z + b.minZ - cam.z) - 0.002f;
                    float x1 = (float) (w.x + b.maxX - cam.x) + 0.002f, y1 = (float) (w.y + b.maxY - cam.y) + 0.002f, z1 = (float) (w.z + b.maxZ - cam.z) + 0.002f;
                    box(vc, mat, x0, y0, z0, x1, y1, z1, argbA(w.color, w.fill), argbA(w.color, w.outline));
                }
            }
        }
        if (consumers instanceof MultiBufferSource.BufferSource bs) bs.endBatch();
    }

    private static void cornerBox(VertexConsumer vc, Matrix4f mat, Vec3 cam, BlockPos p, int rgb) {
        float x = (float) (p.getX() - cam.x), y = (float) (p.getY() - cam.y), z = (float) (p.getZ() - cam.z);
        box(vc, mat, x - 0.02f, y - 0.02f, z - 0.02f, x + 1.02f, y + 1.02f, z + 1.02f, argbA(rgb, 0.22f), argbA(rgb, 1f));
    }

    /** Contour du bloc selon sa forme réelle (cube plein si le bloc n'a pas de forme, ex. air). */
    private static void blockOutline(VertexConsumer vc, Matrix4f mat, Vec3 cam, Minecraft mc, BlockPos p, int fill, int line) {
        VoxelShape shape = mc.level.getBlockState(p).getShape(mc.level, p);
        List<AABB> boxes = shape.isEmpty() ? List.of(new AABB(0, 0, 0, 1, 1, 1)) : shape.toAabbs();
        for (AABB b : boxes) {
            box(vc, mat, (float) (p.getX() + b.minX - cam.x) - 0.006f, (float) (p.getY() + b.minY - cam.y) - 0.006f, (float) (p.getZ() + b.minZ - cam.z) - 0.006f,
                    (float) (p.getX() + b.maxX - cam.x) + 0.006f, (float) (p.getY() + b.maxY - cam.y) + 0.006f, (float) (p.getZ() + b.maxZ - cam.z) + 0.006f,
                    fill, line);
        }
    }

    private static int argbA(int rgb, float a) {
        return (Math.round(Math.max(0, Math.min(1, a)) * 255) << 24) | (rgb & 0xFFFFFF);
    }

    private static final Vector3f TA = new Vector3f(), TB = new Vector3f(), TC = new Vector3f(), TD = new Vector3f();

    /** Boîte : 6 faces orientées vers la caméra (aucune en double), arêtes en bandes face caméra. */
    private static final float[][] CORNERS = new float[8][3];
    private static final int[][] EDGES = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};

    public static void box(VertexConsumer vc, Matrix4f m, float x0, float y0, float z0, float x1, float y1, float z1, int fill, int line) {
        if ((fill >>> 24) > 0) {
            face(vc, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, fill);
            face(vc, m, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, fill);
            face(vc, m, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, fill);
            face(vc, m, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, fill);
            face(vc, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, fill);
            face(vc, m, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, fill);
        }
        if ((line >>> 24) > 0) {
            float[][] c = CORNERS; // render thread only
            for (int i = 0; i < 8; i++) {
                c[i][0] = i == 1 || i == 2 || i == 5 || i == 6 ? x1 : x0;
                c[i][1] = i < 4 ? y0 : y1;
                c[i][2] = i == 2 || i == 3 || i == 6 || i == 7 ? z1 : z0;
            }
            for (int[] k : EDGES) edge(vc, m, c[k[0]], c[k[1]], line);
        }
    }

    private static void face(VertexConsumer vc, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz, int col) {
        // normale · direction vers la caméra (à l'origine) : on retourne la face si elle s'éloigne
        TA.set(bx - ax, by - ay, bz - az);
        TB.set(dx - ax, dy - ay, dz - az);
        TA.cross(TB);
        boolean front = TA.dot(-ax, -ay, -az) > 0;
        if (front) quad(vc, m, ax, ay, az, bx, by, bz, cx, cy, cz, dx, dy, dz, col);
        else quad(vc, m, dx, dy, dz, cx, cy, cz, bx, by, bz, ax, ay, az, col);
    }

    private static void edge(VertexConsumer vc, Matrix4f m, float[] a, float[] b, int col) {
        TA.set(b[0] - a[0], b[1] - a[1], b[2] - a[2]);
        TB.set(a[0] + b[0], a[1] + b[1], a[2] + b[2]).mul(0.5f);
        float dist = Math.max(0.5f, TB.length());
        TC.set(TA).cross(TB);
        if (TC.lengthSquared() < 1e-8f) return;
        // constant on screen up close, then fixed in the world: it thins out with distance, never thickens
        TC.normalize(Math.min(0.0012f * dist, 0.0045f));
        face(vc, m, a[0] - TC.x, a[1] - TC.y, a[2] - TC.z, a[0] + TC.x, a[1] + TC.y, a[2] + TC.z,
                b[0] + TC.x, b[1] + TC.y, b[2] + TC.z, b[0] - TC.x, b[1] - TC.y, b[2] - TC.z, col);
    }

    private static void quad(VertexConsumer vc, Matrix4f m, float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz, int col) {
        vc.addVertex(m, ax, ay, az).setColor(col).setLight(FULL_BRIGHT);
        vc.addVertex(m, bx, by, bz).setColor(col).setLight(FULL_BRIGHT);
        vc.addVertex(m, cx, cy, cz).setColor(col).setLight(FULL_BRIGHT);
        vc.addVertex(m, dx, dy, dz).setColor(col).setLight(FULL_BRIGHT);
    }
}
