package gg.aurora.waypoint;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gg.aurora.AuroraClient;
import gg.aurora.Settings;
import gg.aurora.ui.Draw;
import gg.aurora.ui.Toasts;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Système de waypoints : un fichier par monde / serveur (config/aurora/waypoints), dossiers,
 * étiquettes projetées à l'écran (taille constante, toujours lisibles), surbrillance du bloc
 * qui épouse sa forme réelle (dalles, portes, échelles…), waypoint de mort automatique.
 */
public final class Waypoints {
    private Waypoints() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("aurora").resolve("waypoints");
    private static final int FULL_BRIGHT = 0xF000F0;

    public static final List<Waypoint> LIST = new ArrayList<>();
    public static final List<Waypoint.Folder> FOLDERS = new ArrayList<>();
    private static String key;
    private static boolean wasDead;

    public static KeyMapping openKey, addKey, toggleKey, zoneKey, blockKey;
    /** Sélection de zone en cours : premier coin choisi (null = pas de sélection). */
    public static BlockPos zoneStart;
    /** Second coin figé : la zone attend une confirmation (null = on vise encore). */
    public static BlockPos zoneEnd;
    private static boolean zonePicking;
    private static boolean enterWas, backWas;
    /** Zone existante (ou brouillon non créé) dont on refait les coins : gardée intacte si on annule. */
    private static Waypoint zoneEdit;
    /** Masquage global rapide (touche). */
    public static boolean hidden;

    private static class Data {
        int version = 2;
        List<Waypoint.Folder> folders = new ArrayList<>();
        List<Waypoint> waypoints = new ArrayList<>();
    }

    public static void init(KeyMapping.Category category) {
        openKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoints", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, category));
        addKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_add", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, category));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_toggle", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), category));
        zoneKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_zone", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_U, category));
        blockKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_zone_blocks", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_I, category));
        Pings.init(category);
    }

    /** Bloc visé par la caméra (jusqu'à 160 blocs), ou la position du joueur. */
    public static BlockPos target(Minecraft mc) {
        HitResult hit = mc.player.pick(160, 0, false);
        if (hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK) return bh.getBlockPos();
        return mc.player.blockPosition().below();
    }

    /** Démarre la sélection d'une zone à la caméra (depuis le menu ou la touche). */
    public static void startZone() {
        startZone(null);
    }

    /** Resélection des coins d'une zone : la zone n'est modifiée qu'à la confirmation. */
    public static void startZone(Waypoint edit) {
        cancelBlocks();
        zoneEdit = edit;
        zonePicking = true;
        zoneStart = null;
        zoneEnd = null;
        Toasts.push(gg.aurora.ui.Icons.PIN, "Zone", "Aim at the 1st corner and press " + zoneKeyName(), false);
    }

    public static void cancelZone() {
        zoneEdit = null;
        zonePicking = false;
        zoneStart = null;
        zoneEnd = null;
    }

    /** Échap pendant la sélection : annule la zone au lieu d'ouvrir le menu pause (appelé par le mixin setScreen). */
    public static boolean escapeCancelsZone(Minecraft mc) {
        if (!zonePicking && !blockPicking || !InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_ESCAPE)) return false;
        cancelZone();
        cancelBlocks();
        Toasts.push(gg.aurora.ui.Icons.PIN, "Zone", "Selection cancelled", false);
        return true;
    }

    private static String zoneKeyName() {
        return zoneKey.getTranslatedKeyMessage().getString();
    }

    /** Touche zone ou Entrée : pose le coin courant, puis valide la zone en attente de confirmation. */
    private static void zoneKeyPressed(Minecraft mc) {
        if (!zonePicking) {
            startZone();
            zoneStart = target(mc);
            Toasts.push(gg.aurora.ui.Icons.PIN, "Zone", "1st corner set · aim at the 2nd corner then " + zoneKeyName(), false);
            return;
        }
        if (zoneStart == null) {
            zoneStart = target(mc);
            return;
        }
        if (zoneEnd == null) {
            // 2e coin figé : la boîte reste affichée jusqu'à la confirmation
            zoneEnd = target(mc);
            return;
        }
        confirmZone(mc);
    }

    private static void setCorners(Waypoint w, BlockPos a, BlockPos b) {
        w.area = true;
        w.x = a.getX();
        w.y = a.getY();
        w.z = a.getZ();
        w.x2 = b.getX();
        w.y2 = b.getY();
        w.z2 = b.getZ();
    }

    /** Retour arrière : en confirmation on revient au choix du 2e coin, sinon au 1er. */
    private static void zoneUndo() {
        if (zoneEnd != null) zoneEnd = null;
        else if (zoneStart != null) zoneStart = null;
        else cancelZone();
    }

    private static void confirmZone(Minecraft mc) {
        BlockPos b = zoneEnd;
        Waypoint edit = zoneEdit;
        if (edit != null) {
            setCorners(edit, zoneStart, b);
            boolean saved = LIST.contains(edit);
            cancelZone();
            if (saved) {
                save();
                mc.setScreen(WaypointsScreen.editing(edit));
            } else mc.setScreen(new WaypointsScreen(null, edit));
            return;
        }
        Waypoint w = create(mc);
        setCorners(w, zoneStart, b);
        w.name = "Zone " + (LIST.size() + 1);
        w.fill = Math.min(w.fill, 0.12f);
        cancelZone();
        mc.setScreen(new WaypointsScreen(null, w));
    }

    // ===================================================================== zone bloc par bloc

    /** Sélection bloc par bloc en cours : blocs choisis, dans l'ordre (Retour arrière retire le dernier). */
    private static boolean blockPicking;
    private static final java.util.LinkedHashSet<Long> PICKED = new java.util.LinkedHashSet<>();
    private static Waypoint blockEdit;
    /** Touche maintenue : on « peint » en ajoutant (true) ou en retirant (false) ; null = pas de geste en cours. */
    private static Boolean paintAdd;
    private static BlockPos lastPaint;
    private static Mesh pickMesh;
    private static final int MAX_BLOCKS = 4096;

    /** Démarre (ou reprend, pour une zone existante) la sélection bloc par bloc. */
    public static void startBlocks(Waypoint edit) {
        cancelZone();
        blockPicking = true;
        blockEdit = edit;
        PICKED.clear();
        if (edit != null && edit.blocks != null) for (int[] b : edit.blocks) PICKED.add(BlockPos.asLong(b[0], b[1], b[2]));
        pickMesh = null;
        Toasts.push(gg.aurora.ui.Icons.PIN, "Zone", "Aim at a block and press " + blockKeyName() + " to add or remove it", false);
    }

    public static void cancelBlocks() {
        blockPicking = false;
        blockEdit = null;
        PICKED.clear();
        pickMesh = null;
        paintAdd = null;
    }

    private static String blockKeyName() {
        return blockKey.getTranslatedKeyMessage().getString();
    }

    private static boolean touches(java.util.Set<Long> set, long p) {
        BlockPos b = BlockPos.of(p);
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) if (set.contains(b.relative(d).asLong())) return true;
        return false;
    }

    /** Vrai si tous les blocs sont reliés par une face (parcours en largeur). */
    private static boolean connected(java.util.Set<Long> set) {
        if (set.size() < 2) return true;
        java.util.Set<Long> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<Long> todo = new java.util.ArrayDeque<>();
        long first = set.iterator().next();
        seen.add(first);
        todo.add(first);
        while (!todo.isEmpty()) {
            BlockPos b = BlockPos.of(todo.poll());
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                long n = b.relative(d).asLong();
                if (set.contains(n) && seen.add(n)) todo.add(n);
            }
        }
        return seen.size() == set.size();
    }

    /** loud = appui franc sur la touche : explique pourquoi le bloc est refusé (pas pendant qu'on peint). */
    private static boolean addBlock(long p, boolean loud) {
        if (PICKED.contains(p)) return false;
        if (PICKED.size() >= MAX_BLOCKS) {
            if (loud) Toasts.push(gg.aurora.ui.Icons.INFO, "Zone", "Limit reached (" + MAX_BLOCKS + " blocks)", false);
            return false;
        }
        if (!PICKED.isEmpty() && !touches(PICKED, p)) {
            if (loud) Toasts.push(gg.aurora.ui.Icons.INFO, "Zone", "The block must touch the selection", false);
            return false;
        }
        PICKED.add(p);
        pickMesh = null;
        return true;
    }

    private static boolean removeBlock(long p, boolean loud) {
        if (!PICKED.contains(p)) return false;
        java.util.Set<Long> rest = new java.util.HashSet<>(PICKED);
        rest.remove(p);
        if (!connected(rest)) {
            if (loud) Toasts.push(gg.aurora.ui.Icons.INFO, "Zone", "Removing this block would split the zone", false);
            return false;
        }
        PICKED.remove(p);
        pickMesh = null;
        return true;
    }

    private static void blockKeyPressed(Minecraft mc) {
        if (!blockPicking) startBlocks(null);
        BlockPos aim = target(mc);
        long p = aim.asLong();
        paintAdd = !PICKED.contains(p);
        lastPaint = aim;
        if (paintAdd) addBlock(p, true);
        else removeBlock(p, true);
    }

    /** Touche maintenue : chaque nouveau bloc visé est ajouté (ou retiré) comme au premier appui. */
    private static void paint(Minecraft mc) {
        BlockPos aim = target(mc);
        if (aim.equals(lastPaint)) return;
        lastPaint = aim;
        if (paintAdd) addBlock(aim.asLong(), false);
        else removeBlock(aim.asLong(), false);
    }

    private static void blocksUndo() {
        if (PICKED.isEmpty()) {
            cancelBlocks();
            return;
        }
        long last = PICKED.getLast();
        if (!removeBlock(last, false)) {
            // le dernier bloc relie d'autres blocs : on retire le plus récent qui peut partir
            java.util.List<Long> order = new java.util.ArrayList<>(PICKED);
            for (int i = order.size() - 1; i >= 0; i--) if (removeBlock(order.get(i), false)) return;
        }
    }

    public static void setBlocks(Waypoint w, java.util.Collection<Long> cells) {
        w.area = true;
        w.blocks = new ArrayList<>();
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (long c : cells) {
            BlockPos b = BlockPos.of(c);
            w.blocks.add(new int[]{b.getX(), b.getY(), b.getZ()});
            x0 = Math.min(x0, b.getX());
            y0 = Math.min(y0, b.getY());
            z0 = Math.min(z0, b.getZ());
            x1 = Math.max(x1, b.getX());
            y1 = Math.max(y1, b.getY());
            z1 = Math.max(z1, b.getZ());
        }
        // boîte englobante : sert à l'étiquette, à la distance et à la liste
        w.x = x0;
        w.y = y0;
        w.z = z0;
        w.x2 = x1;
        w.y2 = y1;
        w.z2 = z1;
        w.mesh = null;
    }

    private static void confirmBlocks(Minecraft mc) {
        if (PICKED.isEmpty()) {
            cancelBlocks();
            return;
        }
        java.util.List<Long> cells = new ArrayList<>(PICKED);
        Waypoint edit = blockEdit;
        if (edit != null) {
            setBlocks(edit, cells);
            boolean saved = LIST.contains(edit);
            cancelBlocks();
            if (saved) {
                save();
                mc.setScreen(WaypointsScreen.editing(edit));
            } else mc.setScreen(new WaypointsScreen(null, edit));
            return;
        }
        Waypoint w = create(mc);
        setBlocks(w, cells);
        w.name = "Zone " + (LIST.size() + 1);
        w.fill = Math.min(w.fill, 0.12f);
        cancelBlocks();
        mc.setScreen(new WaypointsScreen(null, w));
    }

    /**
     * Fusionne des zones (coins ou bloc par bloc) dans la première : les autres sont supprimées.
     * Résultat en boîte si l'union remplit exactement sa boîte englobante, sinon en zone bloc par bloc.
     * Renvoie la raison du refus, ou null si c'est fait.
     */
    public static String merge(List<Waypoint> ws) {
        if (ws.size() < 2) return "Select at least 2 zones";
        Waypoint first = ws.get(0);
        long volume = 0;
        for (Waypoint w : ws) {
            if (!w.area) return "Only zones can be merged";
            if (!w.dim.equals(first.dim)) return "The zones are in different dimensions";
            Waypoint.Folder f = folder(w.folder);
            if (w != first && f != null && f.locked) return "« " + w.name + " » is in a locked folder";
            volume += w.blocks != null ? w.blocks.size() : (long) (w.maxX() - w.minX() + 1) * (w.maxY() - w.minY() + 1) * (w.maxZ() - w.minZ() + 1);
        }
        if (volume > 1_000_000) return "These zones are too big to merge";
        java.util.LinkedHashSet<Long> cells = new java.util.LinkedHashSet<>();
        for (Waypoint w : ws) {
            if (w.blocks != null) for (int[] b : w.blocks) cells.add(BlockPos.asLong(b[0], b[1], b[2]));
            else for (int y = w.minY(); y <= w.maxY(); y++) for (int z = w.minZ(); z <= w.maxZ(); z++)
                for (int x = w.minX(); x <= w.maxX(); x++) cells.add(BlockPos.asLong(x, y, z));
        }
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
        for (long c : cells) {
            BlockPos b = BlockPos.of(c);
            x0 = Math.min(x0, b.getX());
            y0 = Math.min(y0, b.getY());
            z0 = Math.min(z0, b.getZ());
            x1 = Math.max(x1, b.getX());
            y1 = Math.max(y1, b.getY());
            z1 = Math.max(z1, b.getZ());
        }
        if (cells.size() == (long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1)) {
            // l'union est une boîte pleine : on garde une zone à coins (pas de limite de blocs)
            first.blocks = null;
            first.mesh = null;
            first.x = x0;
            first.y = y0;
            first.z = z0;
            first.x2 = x1;
            first.y2 = y1;
            first.z2 = z1;
        } else {
            if (cells.size() > MAX_BLOCKS) return "Too many blocks for a block-by-block zone (" + cells.size() + " / " + MAX_BLOCKS + ")";
            if (!connected(cells)) return "The zones do not touch";
            setBlocks(first, cells);
        }
        for (Waypoint w : ws) if (w != first) LIST.remove(w);
        save();
        return null;
    }

    /** Point de téléportation « pile au-dessus » : sur le bloc, le haut de la boîte, ou le bloc le plus haut de la zone près de son centre. */
    public static double[] topOf(Waypoint w) {
        if (w.blocks != null && !w.blocks.isEmpty()) {
            double cx = 0, cz = 0;
            for (int[] b : w.blocks) {
                cx += b[0] + 0.5;
                cz += b[2] + 0.5;
            }
            cx /= w.blocks.size();
            cz /= w.blocks.size();
            int[] best = w.blocks.get(0);
            double bd = Double.MAX_VALUE;
            for (int[] b : w.blocks) {
                double dx = b[0] + 0.5 - cx, dz = b[2] + 0.5 - cz, d = dx * dx + dz * dz;
                if (d < bd - 1e-9 || Math.abs(d - bd) < 1e-9 && b[1] > best[1]) {
                    bd = d;
                    best = b;
                }
            }
            int top = best[1];
            for (int[] b : w.blocks) if (b[0] == best[0] && b[2] == best[2]) top = Math.max(top, b[1]);
            return new double[]{best[0] + 0.5, top + 1, best[2] + 0.5};
        }
        if (w.area) return new double[]{(w.minX() + w.maxX() + 1) / 2.0, w.maxY() + 1, (w.minZ() + w.maxZ() + 1) / 2.0};
        return new double[]{w.x + 0.5, w.y + 1, w.z + 0.5};
    }

    // ---- maillage : seules les faces extérieures et les vraies arêtes, pas la grille entre deux blocs voisins

    /** Coordinates relative to origin (a block of the zone): floats stay precise far from 0 0 0. */
    private record Mesh(BlockPos origin, float[] faces, float[] edges) {}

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

    // ===================================================================== stockage

    /** Identifiant du monde courant : adresse du serveur ou nom de la sauvegarde solo. */
    private static Object keyLevel;
    private static String keyCached;

    /** Clé du monde/serveur : recalculée seulement au changement de monde (plus de regex à chaque tick). */
    private static String currentKey(Minecraft mc) {
        if (mc.level == null) {
            keyLevel = null;
            return null;
        }
        if (mc.level == keyLevel) return keyCached;
        keyLevel = mc.level;
        return keyCached = computeKey(mc);
    }

    private static String computeKey(Minecraft mc) {
        String k;
        if (mc.getSingleplayerServer() != null) {
            // dossier de la sauvegarde (unique) plutôt que son nom affiché (deux mondes peuvent avoir le même)
            Path root = mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
            k = "solo_" + root.getFileName();
        } else if (mc.getCurrentServer() != null) {
            String ip = mc.getCurrentServer().ip.trim().toLowerCase(java.util.Locale.ROOT);
            if (ip.endsWith(":25565")) ip = ip.substring(0, ip.length() - 6);
            k = "srv_" + ip;
        } else k = "autre";
        return sanitize(k);
    }

    private static String sanitize(String k) {
        return k.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** Ancienne clé (avant la v2 : nom affiché du monde, adresse brute) : ses waypoints sont repris une fois. */
    private static String legacyKey(Minecraft mc) {
        if (mc.getSingleplayerServer() != null) return sanitize("solo_" + mc.getSingleplayerServer().getWorldData().getLevelName());
        if (mc.getCurrentServer() != null) return sanitize("srv_" + mc.getCurrentServer().ip);
        return null;
    }

    private static Path file(String k) {
        return DIR.resolve(k + ".json");
    }

    private static void load(Minecraft mc, String k) {
        LIST.clear();
        FOLDERS.clear();
        dirty = false;
        Path f = file(k);
        if (!Files.exists(f)) {
            String old = legacyKey(mc);
            if (old == null || old.equals(k) || !Files.exists(file(old))) return;
            f = file(old);
            dirty = true; // réécrit sous la nouvelle clé au prochain enregistrement
        }
        try (Reader r = Files.newBufferedReader(f)) {
            Data d = GSON.fromJson(r, Data.class);
            if (d != null) {
                if (d.folders != null) FOLDERS.addAll(d.folders);
                if (d.waypoints != null) for (Waypoint w : d.waypoints) if (w != null) LIST.add(w);
            }
        } catch (Exception e) {
            // fichier abîmé : mis de côté au lieu d'être écrasé par une liste vide
            AuroraClient.LOGGER.warn("Waypoints illisibles ({}): {}", f, e.toString());
            try {
                Path aside = f.resolveSibling(f.getFileName().toString().replace(".json", ".broken-" + System.currentTimeMillis() + ".json"));
                Files.move(f, aside);
                Toasts.push(gg.aurora.ui.Icons.INFO, "Waypoints", "Unreadable file kept aside: " + aside.getFileName(), false);
            } catch (Exception ignored) {
                // pas de déplacement possible : on n'écrira pas par-dessus
                blocked = k;
            }
            LIST.clear();
            FOLDERS.clear();
            dirty = false;
        }
    }

    /** Sauvegarde différée : regroupe les modifications rapprochées (frappe au clavier, curseurs) en une écriture. */
    private static boolean dirty;
    private static long dirtyAt;
    /** Clé dont le fichier illisible n'a pas pu être mis de côté : jamais réécrite pendant la session. */
    private static String blocked;

    public static void save() {
        if (key == null) return;
        dirty = true;
        dirtyAt = System.currentTimeMillis();
    }

    /** Écrit tout de suite si quelque chose a changé (fermeture du menu, changement de monde, arrêt du jeu). */
    public static void flush() {
        if (!dirty || key == null || key.equals(blocked)) return;
        dirty = false;
        try {
            Files.createDirectories(DIR);
            Data d = new Data();
            d.folders = FOLDERS;
            for (Waypoint w : LIST) if (!w.temp || Settings.wpDeath) d.waypoints.add(w);
            Path target = file(key), tmp = DIR.resolve(key + ".json.tmp");
            try (Writer w = Files.newBufferedWriter(tmp)) {
                GSON.toJson(d, w);
            }
            // écriture atomique : un arrêt brutal laisse l'ancien fichier intact, jamais un fichier à moitié écrit
            try {
                Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            AuroraClient.LOGGER.warn("Sauvegarde des waypoints impossible: {}", e.toString());
        }
    }

    /** Même position (et même zone) dans la même dimension. */
    public static Waypoint duplicateOf(Waypoint w) {
        for (Waypoint o : LIST) {
            if (o.temp || !o.dim.equals(w.dim) || o.area != w.area) continue;
            if (o.minX() == w.minX() && o.minY() == w.minY() && o.minZ() == w.minZ()
                    && o.maxX() == w.maxX() && o.maxY() == w.maxY() && o.maxZ() == w.maxZ()) return o;
        }
        return null;
    }

    public static Waypoint.Folder folder(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Waypoint.Folder f : FOLDERS) if (f.id.equals(id)) return f;
        return null;
    }

    public static boolean shown(Waypoint w) {
        if (!w.visible) return false;
        Waypoint.Folder f = folder(w.folder);
        return f == null || f.visible;
    }

    // ===================================================================== création

    private static final int[] PALETTE = {0xFFFFFF, 0xE8473E, 0xFF9A2E, 0xFFD43A, 0x34C759, 0x3AB7F0, 0x6B5CFF, 0xFF5FB0};

    /** Nouveau waypoint pré-rempli : bloc visé (ou position du joueur), réglages par défaut. */
    public static Waypoint create(Minecraft mc) {
        Waypoint w = new Waypoint();
        BlockPos pos = mc.player.blockPosition().below();
        HitResult hit = mc.player.pick(64, 0, false);
        if (hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK) pos = bh.getBlockPos();
        w.x = pos.getX();
        w.y = pos.getY();
        w.z = pos.getZ();
        w.dim = mc.level.dimension().identifier().toString();
        w.preset = Settings.wpDefaultPreset;
        w.fill = Settings.wpFill;
        w.outline = Settings.wpOutline;
        w.walls = Settings.wpThroughWalls;
        w.color = PALETTE[(int) (Math.random() * PALETTE.length)];
        Item item = mc.level.getBlockState(pos).getBlock().asItem();
        w.icon = item == Items.AIR ? "minecraft:grass_block" : BuiltInRegistries.ITEM.getKey(item).toString();
        w.name = "Waypoint " + (LIST.size() + 1);
        return w;
    }

    public static ItemStack iconStack(Waypoint w) {
        try {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(w.icon));
            return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
        } catch (Exception e) {
            return ItemStack.EMPTY;
        }
    }

    // ===================================================================== tick

    public static void tick(Minecraft mc) {
        Pings.tick(mc);
        String k = currentKey(mc);
        if (k == null) {
            flush();
            key = null;
            return;
        }
        if (!k.equals(key)) {
            flush();
            key = k;
            load(mc, k);
        }
        if (dirty && System.currentTimeMillis() - dirtyAt > 1500) flush();
        while (openKey.consumeClick()) if (mc.screen == null) mc.setScreen(new WaypointsScreen(null, null));
        while (addKey.consumeClick()) if (mc.screen == null && mc.player != null) mc.setScreen(new WaypointsScreen(null, create(mc)));
        while (zoneKey.consumeClick()) if (mc.screen == null && mc.player != null) zoneKeyPressed(mc);
        while (blockKey.consumeClick()) if (mc.screen == null && mc.player != null) blockKeyPressed(mc);
        if (blockPicking && paintAdd != null && blockKey.isDown() && mc.screen == null && mc.player != null) paint(mc);
        if (!blockKey.isDown()) paintAdd = null;
        // Entrée = même effet que la touche zone, Retour arrière = annule le dernier coin (fronts montants)
        boolean enter = mc.screen == null && (InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_ENTER)
                || InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_KP_ENTER));
        boolean back = mc.screen == null && InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_BACKSPACE);
        if (zonePicking && mc.player != null) {
            if (enter && !enterWas) zoneKeyPressed(mc);
            else if (back && !backWas) zoneUndo();
        } else if (blockPicking && mc.player != null) {
            if (enter && !enterWas) confirmBlocks(mc);
            else if (back && !backWas) blocksUndo();
        }
        enterWas = enter;
        backWas = back;
        if ((zonePicking || blockPicking) && mc.player != null && mc.player.isShiftKeyDown() && mc.options.keyAttack.isDown()) {
            cancelZone();
            cancelBlocks();
            Toasts.push(gg.aurora.ui.Icons.PIN, "Zone", "Selection cancelled", false);
        }
        while (toggleKey.consumeClick()) {
            hidden = !hidden;
            Toasts.push(gg.aurora.ui.Icons.PIN, "Waypoints", hidden ? "Hidden" : "Shown", false);
        }
        if (mc.player == null) return;
        boolean dead = mc.player.isDeadOrDying();
        if (dead && !wasDead && Settings.wpEnabled && Settings.wpDeath) {
            LIST.removeIf(w -> w.temp);
            Waypoint w = new Waypoint();
            BlockPos p = mc.player.blockPosition();
            w.x = p.getX();
            w.y = p.getY();
            w.z = p.getZ();
            w.dim = mc.level.dimension().identifier().toString();
            w.name = "Death";
            w.color = 0xE8473E;
            w.icon = "minecraft:skeleton_skull";
            w.preset = 1;
            w.block = false;
            w.temp = true;
            LIST.add(w);
            save();
        }
        wasDead = dead;
        // waypoint de mort atteint : retiré
        if (!dead && mc.level.getGameTime() % 10 == 0) {
            String dim = mc.level.dimension().identifier().toString();
            boolean removed = LIST.removeIf(w -> w.temp && w.dim.equals(dim)
                    && mc.player.distanceToSqr(w.x + 0.5, w.y + 0.5, w.z + 0.5) < 9);
            if (removed) save();
        }
    }

    // ===================================================================== bloc en surbrillance (monde)

    private static RenderType fillType, wallType;

    public static void renderWorld(PoseStack pose, MultiBufferSource consumers, Vec3 cam) {
        Minecraft mc = Minecraft.getInstance();
        if (!Settings.wpEnabled || hidden || consumers == null || mc.level == null || (LIST.isEmpty() && !zonePicking && !blockPicking)) return;
        if (fillType == null) {
            fillType = RenderTypes.debugQuads();
            wallType = RenderTypes.textBackgroundSeeThrough();
        }
        String dim = mc.level.dimension().identifier().toString();
        double max = Settings.wpMaxDistance > 0 ? Settings.wpMaxDistance : 512;
        Matrix4f mat = pose.last().pose();
        if (zonePicking && mc.player != null) {
            BlockPos aim = target(mc);
            boolean confirming = zoneEnd != null;
            BlockPos a = zoneStart != null ? zoneStart : aim, b = confirming ? zoneEnd : aim;
            float pulse = 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 180.0);
            VertexConsumer pv = consumers.getBuffer(wallType);
            // zone : bleue en cours de visée, verte (plus franche) en attente de confirmation
            int tint = confirming ? 0x34C759 : 0x4DA3FF;
            box(pv, mat, (float) (Math.min(a.getX(), b.getX()) - cam.x) - 0.01f, (float) (Math.min(a.getY(), b.getY()) - cam.y) - 0.01f,
                    (float) (Math.min(a.getZ(), b.getZ()) - cam.z) - 0.01f, (float) (Math.max(a.getX(), b.getX()) + 1 - cam.x) + 0.01f,
                    (float) (Math.max(a.getY(), b.getY()) + 1 - cam.y) + 0.01f, (float) (Math.max(a.getZ(), b.getZ()) + 1 - cam.z) + 0.01f,
                    argbA(tint, (confirming ? 0.12f : 0.08f) + 0.06f * pulse), argbA(confirming ? tint : 0xFFFFFF, 0.9f));
            // coins posés : cube plein de couleur pour bien voir les deux blocs choisis
            if (zoneStart != null) cornerBox(pv, mat, cam, zoneStart, 0xFFD43A);
            if (confirming) cornerBox(pv, mat, cam, zoneEnd, 0xFFD43A);
            // bloc visé : contour qui épouse sa forme (dalle, escalier…), tant qu'on choisit un coin
            else blockOutline(pv, mat, cam, mc, aim, argbA(0xFFFFFF, 0.10f + 0.08f * pulse), 0xFFFFFFFF);
        }
        if (blockPicking && mc.player != null) {
            BlockPos aim = target(mc);
            float pulse = 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 180.0);
            VertexConsumer pv = consumers.getBuffer(wallType);
            if (!PICKED.isEmpty()) {
                if (pickMesh == null) pickMesh = buildMesh(PICKED);
                drawMesh(pv, mat, cam, pickMesh, argbA(0x4DA3FF, 0.16f + 0.06f * pulse), argbA(0xFFFFFF, 0.9f));
            }
            // bloc visé : vert = sera ajouté, orange = sera retiré, rouge = ne touche pas la sélection
            long ap = aim.asLong();
            int tint = PICKED.contains(ap) ? 0xFF9A2E : PICKED.isEmpty() || touches(PICKED, ap) ? 0x34C759 : 0xE8473E;
            blockOutline(pv, mat, cam, mc, aim, argbA(tint, 0.14f + 0.08f * pulse), argbA(tint, 1f));
        }
        for (int pass = 0; pass < 2; pass++) {
            VertexConsumer vc = null;
            for (Waypoint w : LIST) {
                if (!w.block || !shown(w) || !w.dim.equals(dim) || w.walls != (pass == 1)) continue;
                double dx = w.x + 0.5 - cam.x, dy = w.y + 0.5 - cam.y, dz = w.z + 0.5 - cam.z;
                if (!w.area && dx * dx + dy * dy + dz * dz > max * max) continue;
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

    // ===================================================================== étiquettes (HUD)

    private record Label(Waypoint w, float sx, float sy, double dist, boolean edge, float angle) {}

    private static final List<Label> LABELS = new ArrayList<>();
    /** Drawn label → number of labels hidden under it (identity keys: records with equal fields stay distinct). */
    private static final Map<Label, Integer> MERGED = new java.util.IdentityHashMap<>();
    private static final Map<String, ItemStack> ICONS = new HashMap<>();
    private static final java.util.Set<String> AIMED = new java.util.HashSet<>();

    public static void renderHud(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (!Settings.wpEnabled || hidden || mc.level == null || mc.player == null || (LIST.isEmpty() && !zonePicking && !blockPicking) || mc.options.hideGui) return;
        int gw = g.guiWidth(), gh = g.guiHeight();
        if (!Projector.begin(delta, gw, gh)) return;
        String dim = mc.level.dimension().identifier().toString();
        double max = Settings.wpMaxDistance > 0 ? Settings.wpMaxDistance : Double.MAX_VALUE;
        LABELS.clear();
        float[] s = new float[3];
        for (Waypoint w : LIST) {
            if (!shown(w) || !w.dim.equals(dim) || w.preset == Waypoint.NONE) continue;
            double x = (w.minX() + w.maxX() + 1) / 2.0, y = w.maxY() + 1.15, z = (w.minZ() + w.maxZ() + 1) / 2.0;
            double dx = x - Projector.camX(), dy = y - Projector.camY(), dz = z - Projector.camZ();
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > max) continue;
            if (Settings.wpHideNear && dist < 3) continue;
            boolean front = Projector.project(x, y, z, s);
            if (front && Projector.onScreen(s, 40)) {
                LABELS.add(new Label(w, s[0], s[1], dist, false, 0));
            } else if (Settings.wpEdge) {
                float ang = Projector.clampToEdge(s, front, 18);
                LABELS.add(new Label(w, s[0], s[1], dist, true, ang));
            }
        }
        // far first, the nearest on top; stable order for equal distances (no flicker)
        LABELS.sort((a, b) -> {
            int c = Double.compare(b.dist(), a.dist());
            return c != 0 ? c : a.w().id.compareTo(b.w().id);
        });
        // labels stacked on screen: only the nearest is drawn, with the count of the hidden ones
        MERGED.clear();
        for (int i = LABELS.size() - 1; i >= 0; i--) {
            Label l = LABELS.get(i);
            Label into = null;
            for (Label k : MERGED.keySet()) {
                if (k.edge() == l.edge() && Math.abs(k.sx() - l.sx()) < 36 && Math.abs(k.sy() - l.sy()) < 16) {
                    into = k;
                    break;
                }
            }
            if (into != null) MERGED.merge(into, 1, Integer::sum);
            else MERGED.put(l, 0);
        }
        LABELS.removeIf(l -> !MERGED.containsKey(l));
        float cxs = gw / 2f, cys = gh / 2f;
        for (Label l : LABELS) {
            int more = MERGED.get(l);
            if (more > 0) shadowText(g, "+" + more, l.sx() + 7, l.sy() - 3, 0.7f, 0xF0FFFFFF);
            if (l.edge()) {
                drawEdge(g, l.w(), l.sx(), l.sy(), l.angle(), l.dist());
                continue;
            }
            // aim with hysteresis: in under 14 px, out past 26 px
            double off = Math.hypot(l.sx() - cxs, l.sy() - cys);
            boolean was = AIMED.contains(l.w().id);
            boolean aimed = off < 14 || was && off < 26;
            if (aimed) AIMED.add(l.w().id);
            else AIMED.remove(l.w().id);
            // fades in when walking away from it instead of popping
            float alpha = Settings.wpHideNear ? Draw.clamp01((float) (l.dist() - 3) / 3f) : 1;
            drawAt(g, mc.font, l.w(), l.sx(), l.sy(), l.dist(), aimed, alpha);
        }
        if (zonePicking) {
            BlockPos aim = target(mc);
            boolean confirming = zoneEnd != null;
            BlockPos a = zoneStart != null ? zoneStart : aim, b = confirming ? zoneEnd : aim;
            String size = (Math.abs(a.getX() - b.getX()) + 1) + " × " + (Math.abs(a.getY() - b.getY()) + 1) + " × " + (Math.abs(a.getZ() - b.getZ()) + 1);
            String key = zoneKeyName();
            String msg;
            String hint;
            if (confirming) {
                msg = "Create zone " + size + "?";
                hint = key + " / Enter: confirm · Backspace: redo 2nd corner · Esc: cancel";
            } else {
                msg = (zoneStart == null ? "Zone: aim at the 1st corner · " : "Zone " + size + " · aim at the 2nd corner · ") + key;
                hint = (zoneStart == null ? "" : "Backspace: redo 1st corner · ") + "Esc or sneak + left click: cancel";
            }
            float tw = Draw.width(msg, 1f);
            float x = gw / 2f - tw / 2, y = gh / 2f + 16;
            Draw.rrect(g, x - 7, y - 4, tw + 14, 16, 8, confirming ? 0xE0123A1E : 0xD0101014);
            Draw.text(g, msg, x, y, 1f, 0xFFFFFFFF);
            if (!confirming) {
                // bloc visé : nom + coordonnées, pour savoir exactement quel bloc sera le coin
                String blk = mc.level.getBlockState(aim).getBlock().getName().getString()
                        + "  " + aim.getX() + " " + aim.getY() + " " + aim.getZ();
                Draw.centered(g, blk, gw / 2f, y + 17, 0.8f, 0xFFFFFFFF);
                y += 11;
            }
            Draw.centered(g, hint, gw / 2f, y + 17, 0.8f, 0xFFA0A4AC);
        }
        if (blockPicking) {
            BlockPos aim = target(mc);
            long ap = aim.asLong();
            String key = blockKeyName();
            int n = PICKED.size();
            String msg = n == 0 ? "Zone: aim at a block · " + key + " to add it"
                    : "Zone · " + n + (n == 1 ? " block" : " blocks") + " · " + key + (PICKED.contains(ap) ? " to remove" : " to add") + " (hold to paint)";
            String warn = !PICKED.isEmpty() && !PICKED.contains(ap) && !touches(PICKED, ap) ? "Must touch the selection" : null;
            String hint = (n > 0 ? "Enter: confirm · Backspace: undo · " : "") + "Esc or sneak + left click: cancel";
            float tw = Draw.width(msg, 1f);
            float x = gw / 2f - tw / 2, y = gh / 2f + 16;
            Draw.rrect(g, x - 7, y - 4, tw + 14, 16, 8, 0xD0101014);
            Draw.text(g, msg, x, y, 1f, 0xFFFFFFFF);
            String blk = mc.level.getBlockState(aim).getBlock().getName().getString() + "  " + aim.getX() + " " + aim.getY() + " " + aim.getZ();
            Draw.centered(g, blk, gw / 2f, y + 17, 0.8f, 0xFFFFFFFF);
            y += 11;
            if (warn != null) {
                Draw.centered(g, warn, gw / 2f, y + 17, 0.8f, 0xFFE8473E);
                y += 11;
            }
            Draw.centered(g, hint, gw / 2f, y + 17, 0.8f, 0xFFA0A4AC);
        }
    }

    /** A label with the in-world rules (size by distance, dot when far, names). Also drives the settings preview. */
    public static void drawAt(GuiGraphics g, Font font, Waypoint w, float x, float y, double dist, boolean aimed, float alpha) {
        // smaller with distance (full size up to 16 blocks, down to 50 %), in steps so text never shimmers
        float k = 1;
        if (Settings.wpDistScale) {
            k = (float) (0.5 + 0.5 * Math.min(1, 16 / Math.max(16, dist)));
            k = Math.round(k * 20) / 20f;
        }
        boolean far = Settings.wpDotDistance > 0 && dist > Settings.wpDotDistance;
        boolean name = Settings.wpNames == 0 || Settings.wpNames == 1 && aimed;
        if (w.preset == Waypoint.NONE) return;
        if (far && !aimed) drawDot(g, w, x, y, alpha);
        else drawLabel(g, font, w, x, y, dist, Settings.wpLabelScale * (aimed ? Math.max(k, 0.9f) : k), name, alpha);
    }

    /** Distant waypoint: a colored dot with a dark rim. */
    private static void drawDot(GuiGraphics g, Waypoint w, float cx, float cy, float a) {
        Draw.rect(g, cx - 3.5f, cy - 3.5f, 7, 7, Draw.withAlpha(0x000000, 0.7f * a));
        Draw.rect(g, cx - 2.5f, cy - 2.5f, 5, 5, Draw.withAlpha(w.color, a));
    }

    /** Off-screen waypoint: dot pinned to the screen edge with an arrow toward it. */
    private static void drawEdge(GuiGraphics g, Waypoint w, float cx, float cy, float angle, double dist) {
        edgeArrow(g, cx, cy, angle, w.color, 0.9f);
        if (Settings.wpShowDistance) {
            String d = distText(dist);
            float tw = Draw.width(d, 0.7f);
            float tx = Math.max(4, Math.min(cx - tw / 2, Minecraft.getInstance().getWindow().getGuiScaledWidth() - tw - 4));
            float ty = cy + (Math.sin(angle) > 0.5 ? -17 : 10);
            shadowText(g, d, tx, ty, 0.7f, 0xE0FFFFFF);
        }
    }

    /** Small round marker with a chevron pointing at angle (radians, 0 = right). Shared with pings. */
    public static void edgeArrow(GuiGraphics g, float cx, float cy, float angle, int rgb, float a) {
        Draw.squareOn();
        try {
            edgeArrow0(g, cx, cy, angle, rgb, a);
        } finally {
            Draw.squareOff();
        }
    }

    private static void edgeArrow0(GuiGraphics g, float cx, float cy, float angle, int rgb, float a) {
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().rotate(angle - (float) (Math.PI / 2));
        Draw.icon(g, gg.aurora.ui.Icons.CARET_DOWN, 0.5f, 10.5f, 13, Draw.withAlpha(0x000000, 0.5f * a));
        Draw.icon(g, gg.aurora.ui.Icons.CARET_DOWN, 0, 10, 13, Draw.withAlpha(rgb, a));
        g.pose().popMatrix();
        Draw.rrect(g, cx - 6, cy - 6, 12, 12, 6, Draw.withAlpha(0x000000, 0.65f * a));
        Draw.rrect(g, cx - 4, cy - 4, 8, 8, 4, Draw.withAlpha(rgb, a));
    }

    public static String distText(double dist) {
        return dist < 1000 ? Math.round(dist) + "m" : String.format(java.util.Locale.ROOT, "%.1fkm", dist / 1000);
    }

    /** Waypoint label anchored at (cx, cy), content above the anchor. Also used by the previews in the menus. */
    public static void drawLabel(GuiGraphics g, Font font, Waypoint w, float cx, float cy, double dist, float scale) {
        drawLabel(g, font, w, cx, cy, dist, scale, true, 1);
    }

    public static void drawLabel(GuiGraphics g, Font font, Waypoint w, float cx, float cy, double dist, float scale, boolean name) {
        drawLabel(g, font, w, cx, cy, dist, scale, name, 1);
    }

    private static final int GLASS = 0x121419;

    /** name = false: no name (dot + distance), whatever the style. */
    public static void drawLabel(GuiGraphics g, Font font, Waypoint w, float cx, float cy, double dist, float scale, boolean name, float a) {
        if (a < 0.02f) return;
        // square, Minecraft-like boxes (like name tags)
        Draw.squareOn();
        try {
            drawLabel0(g, font, w, cx, cy, dist, scale, name, a);
        } finally {
            Draw.squareOff();
        }
    }

    private static void drawLabel0(GuiGraphics g, Font font, Waypoint w, float cx, float cy, double dist, float scale, boolean name, float a) {
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(scale, scale);
        String d = distText(dist);
        boolean showD = Settings.wpShowDistance;
        int preset = !name && (w.preset == 0 || w.preset == 3) ? 4 : w.preset;
        float ts = 0.9f, ds = 0.75f;
        switch (preset) {
            case 1, 2 -> { // icon in a rounded square, distance under it
                boolean filled = preset == 2;
                float s = 20, y0 = showD ? -31 : -22;
                Draw.rrect(g, -s / 2, y0, s, s, 5, Draw.withAlpha(filled ? w.color : GLASS, (filled ? 0.95f : 0.85f) * a));
                Draw.ring(g, -s / 2, y0, s, s, 5, Draw.withAlpha(filled ? 0xFFFFFF : w.color, (filled ? 0.25f : 0.9f) * a));
                drawIcon(g, font, w, 0, y0 + s / 2, filled ? contrast(w.color) : 0xFFFFFF, a);
                if (showD) shadowText(g, d, -Draw.width(d, ds) / 2, y0 + s + 3, ds, Draw.withAlpha(0xFFFFFF, a));
                anchor(g, w.color, a * 0.9f);
            }
            case 3 -> { // colored pill
                float tw = Draw.width(w.name, ts), dw = showD ? Draw.width(d, ds) + 6 : 0;
                float pw = tw + dw + 12, h = 13, y0 = -h - 5;
                int fg = contrast(w.color);
                Draw.rrect(g, -pw / 2, y0, pw, h, h / 2, Draw.withAlpha(w.color, 0.95f * a));
                Draw.text(g, w.name, -pw / 2 + 6, y0 + 3, ts, Draw.withAlpha(fg, a));
                if (showD) Draw.text(g, d, -pw / 2 + 6 + tw + 6, y0 + 3.8f, ds, Draw.withAlpha(fg, 0.7f * a));
                anchor(g, w.color, a);
            }
            case Waypoint.NONE -> { // nothing on screen
            }
            case 4 -> { // simple: dot + distance
                Draw.rrect(g, -4, -8, 8, 8, 4, Draw.withAlpha(0x000000, 0.7f * a));
                Draw.rrect(g, -2.75f, -6.75f, 5.5f, 5.5f, 2.75f, Draw.withAlpha(w.color, a));
                if (showD) shadowText(g, d, -Draw.width(d, ds) / 2, 2, ds, Draw.withAlpha(0xFFFFFF, a));
            }
            default -> { // glass pill: [icon or dot] name · distance
                ItemStack icon = w.iconType == 1 && a > 0.6f ? icon(w) : ItemStack.EMPTY;
                float tw = Draw.width(w.name, ts), dw = showD ? Draw.width(d, ds) + 6 : 0;
                float lead = icon.isEmpty() ? 9 : 13;
                float pw = 6 + lead + tw + dw + 6, h = 14, y0 = -h - 5;
                float x0 = -pw / 2;
                Draw.rrect(g, x0, y0, pw, h, h / 2, Draw.withAlpha(GLASS, 0.82f * a));
                Draw.ring(g, x0, y0, pw, h, h / 2, Draw.withAlpha(0xFFFFFF, 0.08f * a));
                if (icon.isEmpty()) {
                    Draw.rrect(g, x0 + 6, y0 + h / 2 - 2.5f, 5, 5, 2.5f, Draw.withAlpha(w.color, a));
                } else {
                    g.pose().pushMatrix();
                    g.pose().translate(x0 + 5, y0 + 2);
                    g.pose().scale(0.625f, 0.625f);
                    g.renderItem(icon, 0, 0);
                    g.pose().popMatrix();
                }
                float tx = x0 + 6 + lead;
                Draw.text(g, w.name, tx, y0 + 3.5f, ts, Draw.withAlpha(0xFFFFFF, a));
                if (showD) Draw.text(g, d, tx + tw + 6, y0 + 4.3f, ds, Draw.withAlpha(0xFFFFFF, 0.6f * a));
                anchor(g, w.color, a);
            }
        }
        g.pose().popMatrix();
    }

    /** Little dot that marks the exact spot under a label. */
    private static void anchor(GuiGraphics g, int rgb, float a) {
        Draw.rrect(g, -2.5f, -2.5f, 5, 5, 2.5f, Draw.withAlpha(0x000000, 0.6f * a));
        Draw.rrect(g, -1.5f, -1.5f, 3, 3, 1.5f, Draw.withAlpha(rgb, a));
    }

    /** Black or white, whichever reads best on rgb. */
    public static int contrast(int rgb) {
        int r = rgb >> 16 & 255, gr = rgb >> 8 & 255, b = rgb & 255;
        return 0.299 * r + 0.587 * gr + 0.114 * b > 170 ? 0x15161A : 0xFFFFFF;
    }

    /** Text without background: soft shadow for legibility over the world. */
    public static void shadowText(GuiGraphics g, String s, float x, float y, float scale, int argb) {
        Draw.text(g, s, x + 0.6f, y + 0.6f, scale, Draw.withAlpha(0x000000, (argb >>> 24) / 255f * 0.75f));
        Draw.text(g, s, x, y, scale, argb);
    }

    private static void drawIcon(GuiGraphics g, Font font, Waypoint w, float cx, float cy, int fg, float a) {
        if (w.iconType == 1 && a > 0.6f) {
            ItemStack s = icon(w);
            if (!s.isEmpty()) {
                g.renderItem(s, Math.round(cx - 8), Math.round(cy - 8));
                return;
            }
        }
        if (w.iconType == 0) {
            Draw.rrect(g, cx - 3, cy - 3, 6, 6, 3, Draw.withAlpha(fg, a));
            return;
        }
        String letter = w.name.isEmpty() ? "?" : w.name.substring(0, 1).toUpperCase();
        Draw.centered(g, letter, cx, cy - 4, 1.05f, Draw.withAlpha(fg, a));
    }

    private static ItemStack icon(Waypoint w) {
        return ICONS.computeIfAbsent(w.icon, k -> iconStack(w));
    }
}
