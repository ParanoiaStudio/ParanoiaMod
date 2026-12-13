package gg.aurora.waypoint;

import com.mojang.blaze3d.platform.InputConstants;
import gg.aurora.Settings;
import gg.aurora.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.lwjgl.glfw.GLFW;
import java.util.ArrayList;
import java.util.List;

/** Zone selection in the world: two corners, or block by block (paint, undo), merging zones, zone tops. */
public final class ZoneEditor {
    private ZoneEditor() {}

    /** Sélection de zone en cours : premier coin choisi (null = pas de sélection). */
    public static BlockPos zoneStart;
    /** Second coin figé : la zone attend une confirmation (null = on vise encore). */
    public static BlockPos zoneEnd;
    static boolean zonePicking;
    static boolean enterWas, backWas;
    /** Zone existante (ou brouillon non créé) dont on refait les coins : gardée intacte si on annule. */
    private static Waypoint zoneEdit;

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

    static String zoneKeyName() {
        return Waypoints.zoneKey.getTranslatedKeyMessage().getString();
    }

    /** Touche zone ou Entrée : pose le coin courant, puis valide la zone en attente de confirmation. */
    static void zoneKeyPressed(Minecraft mc) {
        if (!zonePicking) {
            startZone();
            zoneStart = Waypoints.target(mc);
            Toasts.push(gg.aurora.ui.Icons.PIN, "Zone", "1st corner set · aim at the 2nd corner then " + zoneKeyName(), false);
            return;
        }
        if (zoneStart == null) {
            zoneStart = Waypoints.target(mc);
            return;
        }
        if (zoneEnd == null) {
            // 2e coin figé : la boîte reste affichée jusqu'à la confirmation
            zoneEnd = Waypoints.target(mc);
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
    static void zoneUndo() {
        if (zoneEnd != null) zoneEnd = null;
        else if (zoneStart != null) zoneStart = null;
        else cancelZone();
    }

    private static void confirmZone(Minecraft mc) {
        BlockPos b = zoneEnd;
        Waypoint edit = zoneEdit;
        if (edit != null) {
            setCorners(edit, zoneStart, b);
            boolean saved = WaypointStore.LIST.contains(edit);
            cancelZone();
            if (saved) {
                WaypointStore.save();
                mc.setScreen(WaypointsScreen.editing(edit));
            } else mc.setScreen(new WaypointsScreen(null, edit));
            return;
        }
        Waypoint w = Waypoints.create(mc);
        setCorners(w, zoneStart, b);
        w.name = "Zone " + (WaypointStore.LIST.size() + 1);
        w.fill = Math.min(w.fill, 0.12f);
        cancelZone();
        mc.setScreen(new WaypointsScreen(null, w));
    }

    // ===================================================================== zone bloc par bloc

    /** Sélection bloc par bloc en cours : blocs choisis, dans l'ordre (Retour arrière retire le dernier). */
    static boolean blockPicking;
    static final java.util.LinkedHashSet<Long> PICKED = new java.util.LinkedHashSet<>();
    private static Waypoint blockEdit;
    /** Touche maintenue : on « peint » en ajoutant (true) ou en retirant (false) ; null = pas de geste en cours. */
    static Boolean paintAdd;
    static BlockPos lastPaint;
    static WaypointWorldRenderer.Mesh pickMesh;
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

    /** Reselecting a block-by-block zone uses the quick key (the old block key is gone). */
    static String blockKeyName() {
        return Waypoints.quickKey.getTranslatedKeyMessage().getString();
    }

    static boolean touches(java.util.Set<Long> set, long p) {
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
    static boolean addBlock(long p, boolean loud) {
        if (PICKED.contains(p)) return false;
        if (PICKED.size() >= MAX_BLOCKS) {
            if (loud) Toasts.push(gg.aurora.ui.Icons.INFO, "Zone", "Limit reached (" + MAX_BLOCKS + " blocks)", false);
            return false;
        }
        if (Settings.wpBlocksLinked && !PICKED.isEmpty() && !touches(PICKED, p)) {
            if (loud) Toasts.push(gg.aurora.ui.Icons.INFO, "Zone", "The block must touch the selection (« Blocks must touch » in settings)", false);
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
        if (Settings.wpBlocksLinked && !connected(rest)) {
            if (loud) Toasts.push(gg.aurora.ui.Icons.INFO, "Zone", "Removing this block would split the zone", false);
            return false;
        }
        PICKED.remove(p);
        pickMesh = null;
        return true;
    }

    static void blockKeyPressed(Minecraft mc) {
        if (!blockPicking) startBlocks(null);
        BlockPos aim = Waypoints.target(mc);
        long p = aim.asLong();
        paintAdd = !PICKED.contains(p);
        lastPaint = aim;
        if (paintAdd) addBlock(p, true);
        else removeBlock(p, true);
    }

    /** Touche maintenue : chaque nouveau bloc visé est ajouté (ou retiré) comme au premier appui. */
    static void paint(Minecraft mc) {
        BlockPos aim = Waypoints.target(mc);
        if (aim.equals(lastPaint)) return;
        lastPaint = aim;
        if (paintAdd) addBlock(aim.asLong(), false);
        else removeBlock(aim.asLong(), false);
    }

    static void blocksUndo() {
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

    static void confirmBlocks(Minecraft mc) {
        if (PICKED.isEmpty()) {
            cancelBlocks();
            return;
        }
        java.util.List<Long> cells = new ArrayList<>(PICKED);
        Waypoint edit = blockEdit;
        if (edit != null) {
            setBlocks(edit, cells);
            boolean saved = WaypointStore.LIST.contains(edit);
            cancelBlocks();
            if (saved) {
                WaypointStore.save();
                mc.setScreen(WaypointsScreen.editing(edit));
            } else mc.setScreen(new WaypointsScreen(null, edit));
            return;
        }
        Waypoint w = Waypoints.create(mc);
        setBlocks(w, cells);
        w.name = "Zone " + (WaypointStore.LIST.size() + 1);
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
        if (ws.size() < 2) return "Select at least 2 waypoints";
        Waypoint first = ws.get(0);
        long volume = 0;
        for (Waypoint w : ws) {
            if (!w.dim.equals(first.dim)) return "The zones are in different dimensions";
            Waypoint.Folder f = WaypointStore.folder(w.folder);
            if (w != first && f != null && f.locked) return "« " + w.name + " » is in a locked folder";
            volume += !w.area ? 1 : w.blocks != null ? w.blocks.size() : (long) (w.maxX() - w.minX() + 1) * (w.maxY() - w.minY() + 1) * (w.maxZ() - w.minZ() + 1);
        }
        if (volume > 1_000_000) return "These zones are too big to merge";
        java.util.LinkedHashSet<Long> cells = new java.util.LinkedHashSet<>();
        for (Waypoint w : ws) {
            if (!w.area) cells.add(BlockPos.asLong(w.x, w.y, w.z)); // a plain waypoint is its block
            else if (w.blocks != null) for (int[] b : w.blocks) cells.add(BlockPos.asLong(b[0], b[1], b[2]));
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
            first.area = true;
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
            if (Settings.wpBlocksLinked && !connected(cells)) return "They do not touch (turn off « Blocks must touch » to allow gaps)";
            setBlocks(first, cells);
        }
        for (Waypoint w : ws) if (w != first) WaypointStore.LIST.remove(w);
        WaypointStore.save();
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
}
