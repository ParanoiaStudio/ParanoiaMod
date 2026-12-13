package gg.aurora.waypoint;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import gg.aurora.Aurora;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Waypoint templates: a group saved relative to where the player stood and which way they faced, pasted back
 * later from the player's new spot, turned to the direction they face now (build the same trap anywhere).
 */
public final class Templates {
    private Templates() {}

    public static class Template {
        public String name = "Template";
        /** Direction.get2DDataValue() when saved: 0 south, 1 west, 2 north, 3 east (clockwise). */
        public int facing;
        /** Positions relative to the origin block. */
        public List<Waypoint> waypoints = new ArrayList<>();
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("aurora").resolve("waypoint_templates.json");
    private static final List<Template> ALL = new ArrayList<>();
    private static boolean loaded;

    public static List<Template> all() {
        if (!loaded) {
            loaded = true;
            try (Reader r = Files.newBufferedReader(FILE)) {
                List<Template> l = GSON.fromJson(r, new TypeToken<List<Template>>() {}.getType());
                if (l != null) for (Template t : l) if (t != null && t.waypoints != null) ALL.add(t);
            } catch (java.nio.file.NoSuchFileException ignored) {
                // none saved yet
            } catch (Exception e) {
                Aurora.LOGGER.warn("Waypoint templates unreadable: {}", e.toString());
            }
        }
        return ALL;
    }

    public static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Path tmp = FILE.resolveSibling("waypoint_templates.json.tmp");
            try (Writer w = Files.newBufferedWriter(tmp)) {
                GSON.toJson(ALL, w);
            }
            Files.move(tmp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            Aurora.LOGGER.warn("Waypoint templates not saved: {}", e.toString());
        }
    }

    private static BlockPos origin(Minecraft mc) {
        return mc.player.blockPosition().below();
    }

    /** Saves the group's waypoints from where the player stands now. */
    public static Template create(Minecraft mc, Waypoint.Group g) {
        return create(mc, g.name, WaypointStore.LIST.stream().filter(w -> w.group.equals(g.id)).toList());
    }

    /** Saves ws (those of the current dimension) relative to the player. Null if none is in this dimension. */
    public static Template create(Minecraft mc, String name, java.util.List<Waypoint> ws) {
        Template t = new Template();
        t.name = name;
        t.facing = mc.player.getDirection().get2DDataValue();
        BlockPos o = origin(mc);
        String dim = mc.level.dimension().identifier().toString();
        for (Waypoint w : ws) {
            if (!w.dim.equals(dim)) continue;
            Waypoint c = w.copy();
            c.group = "";
            c.folder = "";
            c.locked = false;
            move(c, -o.getX(), -o.getY(), -o.getZ(), 0);
            t.waypoints.add(c);
        }
        if (t.waypoints.isEmpty()) return null;
        all().add(t);
        save();
        return t;
    }

    /** Pastes t around the player, turned to the way they face: new waypoints in a new group. Returns how many. */
    public static int apply(Minecraft mc, Template t) {
        assert selfCheck() : "template rotation";
        BlockPos o = origin(mc);
        int turns = Math.floorMod(mc.player.getDirection().get2DDataValue() - t.facing, 4);
        Waypoint.Group g = new Waypoint.Group();
        g.name = t.name;
        if (!t.waypoints.isEmpty()) g.color = t.waypoints.get(0).color;
        WaypointStore.GROUPS.add(g);
        String dim = mc.level.dimension().identifier().toString();
        for (Waypoint src : t.waypoints) {
            Waypoint c = src.copy();
            c.dim = dim;
            c.group = g.id;
            move(c, 0, 0, 0, turns);
            move(c, o.getX(), o.getY(), o.getZ(), 0);
            WaypointStore.LIST.add(c);
        }
        WaypointStore.save();
        return t.waypoints.size();
    }

    /** Quarter turns clockwise around the origin block's center ((x, z) → (-z, x)), then a shift. */
    static void move(Waypoint w, int dx, int dy, int dz, int turns) {
        int[] a = {w.x, w.z}, b = {w.x2, w.z2};
        for (int i = 0; i < turns; i++) {
            a = new int[]{-a[1], a[0]};
            b = new int[]{-b[1], b[0]};
        }
        w.x = a[0] + dx;
        w.y += dy;
        w.z = a[1] + dz;
        w.x2 = b[0] + dx;
        w.y2 += dy;
        w.z2 = b[1] + dz;
        if (w.blocks != null) {
            List<Long> cells = new ArrayList<>();
            for (int[] c : w.blocks) {
                int x = c[0], z = c[2];
                for (int i = 0; i < turns; i++) {
                    int t = x;
                    x = -z;
                    z = t;
                }
                cells.add(BlockPos.asLong(x + dx, c[1] + dy, z + dz));
            }
            ZoneEditor.setBlocks(w, cells);
        }
    }

    /** Self-check of the rotation: facing south, a block 2 ahead (+z) is 2 ahead again once turned west (-x). */
    static boolean selfCheck() {
        Waypoint w = new Waypoint();
        w.z = 2;
        move(w, 0, 0, 0, 1);
        return w.x == -2 && w.z == 0;
    }
}
