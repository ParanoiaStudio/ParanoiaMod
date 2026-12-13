package gg.aurora.waypoint;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import gg.aurora.Aurora;
import gg.aurora.Settings;
import gg.aurora.ui.Toasts;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Waypoint storage: one file per world or server (config/aurora/waypoints), folders, deferred saving. */
public final class WaypointStore {
    private WaypointStore() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("aurora").resolve("waypoints");

    public static final List<Waypoint> LIST = new ArrayList<>();
    public static final List<Waypoint.Folder> FOLDERS = new ArrayList<>();
    public static final List<Waypoint.Group> GROUPS = new ArrayList<>();
    static String key;

    private static class Data {
        int version = 2;
        List<Waypoint.Folder> folders = new ArrayList<>();
        List<Waypoint.Group> groups = new ArrayList<>();
        List<Waypoint> waypoints = new ArrayList<>();
    }

    // ===================================================================== stockage

    /** Identifiant du monde courant : adresse du serveur ou nom de la sauvegarde solo. */
    private static Object keyLevel;
    private static String keyCached;

    /** Clé du monde/serveur : recalculée seulement au changement de monde (plus de regex à chaque tick). */
    static String currentKey(Minecraft mc) {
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

    static void load(Minecraft mc, String k) {
        LIST.clear();
        FOLDERS.clear();
        GROUPS.clear();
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
                if (d.groups != null) for (Waypoint.Group g : d.groups) if (g != null) GROUPS.add(g);
                if (d.waypoints != null) for (Waypoint w : d.waypoints) if (w != null) LIST.add(w);
            }
        } catch (Exception e) {
            // fichier abîmé : mis de côté au lieu d'être écrasé par une liste vide
            Aurora.LOGGER.warn("Waypoints illisibles ({}): {}", f, e.toString());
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
            GROUPS.clear();
            dirty = false;
        }
    }

    /** Sauvegarde différée : regroupe les modifications rapprochées (frappe au clavier, curseurs) en une écriture. */
    static boolean dirty;
    static long dirtyAt;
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
            d.groups = GROUPS;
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
            Aurora.LOGGER.warn("Sauvegarde des waypoints impossible: {}", e.toString());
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

    public static Waypoint.Group group(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Waypoint.Group g : GROUPS) if (g.id.equals(id)) return g;
        return null;
    }

    /** Locked itself or through its folder: no delete, no clear. */
    public static boolean locked(Waypoint w) {
        Waypoint.Folder f = folder(w.folder);
        return w.locked || f != null && f.locked;
    }

    /** Groups left without any waypoint are removed. */
    public static void pruneGroups() {
        GROUPS.removeIf(g -> LIST.stream().noneMatch(w -> w.group.equals(g.id)));
    }

    /** Removes every waypoint that is not locked. Returns how many. */
    public static int clearUnlocked() {
        int n = LIST.size();
        LIST.removeIf(w -> !locked(w));
        n -= LIST.size();
        pruneGroups();
        save();
        return n;
    }
}
