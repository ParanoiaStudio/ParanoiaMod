package gg.aurora.waypoint;

import gg.aurora.Aurora;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Reads Xaero's Minimap waypoint files (xaero/minimap/&lt;world&gt;/dim%…/mw*.txt, or the older XaeroWaypoints folder).
 * Xaero does not need to be installed: only its files are read.
 */
public final class XaeroImport {
    private XaeroImport() {}

    /** Minecraft chat colors, Xaero's color index 0..15. */
    private static final int[] COLORS = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};

    private static List<Path> roots() {
        Path game = Minecraft.getInstance().gameDirectory.toPath();
        return List.of(game.resolve("xaero").resolve("minimap"), game.resolve("XaeroWaypoints"));
    }

    /** World and server folders that hold Xaero waypoints. */
    public static List<Path> worlds() {
        List<Path> r = new ArrayList<>();
        for (Path root : roots()) {
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> s = Files.list(root)) {
                s.filter(Files::isDirectory).sorted().forEach(r::add);
            } catch (Exception e) {
                Aurora.LOGGER.warn("Xaero folder unreadable ({}): {}", root, e.toString());
            }
        }
        return r;
    }

    /** dim%0 → overworld, dim%-1 → nether, dim%1 → end, dim%ns$path → ns:path. */
    static String dimension(String folder) {
        String d = folder.startsWith("dim%") ? folder.substring(4) : folder;
        return switch (d) {
            case "0" -> "minecraft:overworld";
            case "-1" -> "minecraft:the_nether";
            case "1" -> "minecraft:the_end";
            default -> d.replace('$', ':');
        };
    }

    /** One « waypoint:name:initials:x:y:z:color:… » line, or null. Xaero writes « : » inside names as « §§ ». */
    static Waypoint parse(String line, String dim) {
        if (!line.startsWith("waypoint:")) return null;
        String[] f = line.split(":");
        if (f.length < 7) return null;
        try {
            Waypoint w = new Waypoint();
            w.name = f[1].replace("§§", ":");
            w.x = Integer.parseInt(f[3]);
            w.y = f[4].equals("~") ? 64 : Integer.parseInt(f[4]);
            w.z = Integer.parseInt(f[5]);
            int c = Integer.parseInt(f[6]);
            w.color = COLORS[Math.floorMod(c, COLORS.length)];
            w.dim = dim;
            w.iconType = 2;
            w.locked = true;
            return w;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Imports every waypoint of a world folder into a new locked folder. Returns how many. */
    public static int importWorld(Path world) {
        List<Waypoint> found = new ArrayList<>();
        try (Stream<Path> dims = Files.list(world)) {
            for (Path dir : dims.filter(Files::isDirectory).toList()) {
                String dim = dimension(dir.getFileName().toString());
                try (Stream<Path> files = Files.list(dir)) {
                    for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".txt")).toList())
                        for (String line : Files.readAllLines(f)) {
                            Waypoint w = parse(line.trim(), dim);
                            if (w != null) found.add(w);
                        }
                }
            }
        } catch (Exception e) {
            Aurora.LOGGER.warn("Xaero import failed ({}): {}", world, e.toString());
        }
        if (found.isEmpty()) return 0;
        Waypoint.Folder folder = new Waypoint.Folder();
        folder.name = "Xaero · " + world.getFileName();
        folder.locked = true;
        int added = 0;
        for (Waypoint w : found) {
            w.folder = folder.id;
            if (WaypointStore.duplicateOf(w) != null) continue; // already here (imported before)
            WaypointStore.LIST.add(w);
            added++;
        }
        if (added > 0) WaypointStore.FOLDERS.add(folder);
        WaypointStore.save();
        return added;
    }
}
