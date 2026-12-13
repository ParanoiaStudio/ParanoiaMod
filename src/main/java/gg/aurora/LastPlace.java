package gg.aurora;

import com.mojang.blaze3d.platform.NativeImage;
import gg.aurora.render.SmoothTexture;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * Souvenirs de partie pour le menu principal : pendant que le joueur joue, une vue du monde (sans HUD ni main)
 * est enregistrée chaque minute, les {@value #SLOTS} plus récentes par monde ou serveur. Une fois déconnecté,
 * la carte « Jouer » du menu les fait défiler. Fichiers dans config/aurora/places.
 */
public final class LastPlace {
    private LastPlace() {}

    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("aurora/places");
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Paranoia last place");
        t.setDaemon(true);
        return t;
    });
    /** Première vue peu après l'arrivée (le monde a fini de charger), puis une par minute de jeu. */
    private static final long FIRST_MS = 8_000, PERIOD_MS = Long.getLong("aurora.placeperiod", 60_000);
    /** Vues gardées par partie, et parties gardées au total. */
    private static final int SLOTS = 6, KEEP_GAMES = 12;

    // ---- capture (thread de rendu)
    private static boolean wanted;
    private static long playedMs, lastTickAt, nextShotAt = FIRST_MS;
    private static String pendingKey, pendingInfo;

    /** Une vue chargée pour le menu : texture, taille, « Overworld · 12, 64, -30 », date. */
    public record Shot(Identifier tex, int w, int h, String info, long at) {}

    /** Vues chargées par partie, de la plus récente à la plus ancienne, et l'empreinte des fichiers lus. */
    private static final Map<String, List<Shot>> loaded = new HashMap<>();
    private static final Map<String, Long> loadedStamp = new HashMap<>();
    /** En cours de lecture, ou sans vue (jusqu'au prochain refresh) : pas de nouvelle lecture. */
    private static final Set<String> loading = new HashSet<>();
    private static int texCounter;

    /** Clé de la partie en cours : « world:<dossier> » en solo, « server:<ip> » en multijoueur ; null hors jeu. */
    private static String currentKey(Minecraft mc) {
        var sp = mc.getSingleplayerServer();
        if (sp != null) {
            Path root = sp.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
            return root == null ? null : "world:" + root;
        }
        var server = mc.getCurrentServer();
        return server != null ? "server:" + server.ip : null;
    }

    public static void tick(Minecraft mc) {
        long now = System.currentTimeMillis();
        if (mc.level == null || mc.player == null) {
            playedMs = 0;
            nextShotAt = FIRST_MS;
            lastTickAt = 0;
            wanted = false;
            return;
        }
        // seul le temps de jeu compte : menus ouverts, mort ou fenêtre en arrière-plan ne déclenchent rien
        boolean playing = mc.screen == null && mc.player.isAlive() && (mc.isWindowActive() || DevWorld.ENABLED);
        if (playing && lastTickAt > 0) playedMs += Math.min(1000, now - lastTickAt);
        lastTickAt = now;
        if (!playing || playedMs < nextShotAt) return;
        nextShotAt = playedMs + PERIOD_MS;
        String key = currentKey(mc);
        if (key == null) return;
        var pos = mc.player.blockPosition();
        var dim = mc.level.dimension();
        String where = dim == Level.OVERWORLD ? "Overworld" : dim == Level.NETHER ? "Nether" : dim == Level.END ? "The End" : "Somewhere";
        pendingKey = key;
        pendingInfo = where + "  ·  " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
        wanted = true;
    }

    /** Appelé quand le monde est dessiné, avant la main et le HUD (GameRendererMixin). */
    public static void onWorldRendered() {
        if (!wanted) return;
        wanted = false;
        String key = pendingKey, info = pendingInfo;
        var target = Minecraft.getInstance().getMainRenderTarget();
        try {
            // pleine taille : la réduction intégrée plante sous VulkanMod, on réduit nous-mêmes hors du rendu
            Screenshot.takeScreenshot(target, img -> IO.execute(() -> save(img, key, info)));
        } catch (RuntimeException e) {
            Aurora.LOGGER.warn("Souvenirs du menu : capture impossible", e);
        }
    }

    private static String fileName(String key) {
        return key.replaceAll("[^A-Za-z0-9._-]", "_") + "-" + Integer.toHexString(key.hashCode());
    }

    /** Images d'une partie, de la plus récente à la plus ancienne. */
    private static List<Path> files(String key) throws IOException {
        if (!Files.isDirectory(DIR)) return List.of();
        String prefix = fileName(key) + "-";
        try (Stream<Path> s = Files.list(DIR)) {
            return s.filter(f -> {
                String n = f.getFileName().toString();
                return n.startsWith(prefix) && n.endsWith(".png");
            }).sorted(Comparator.comparingLong((Path f) -> f.toFile().lastModified()).reversed()).toList();
        }
    }

    /** Réduit à ~1280 px de large (moyenne de blocs f×f), opaque : net dans la carte, léger à lire et à écrire. */
    private static NativeImage shrink(NativeImage src) {
        int f = Math.max(1, Math.round(src.getWidth() / 1280f));
        int w = src.getWidth() / f, h = src.getHeight() / f;
        NativeImage out = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int r = 0, gr = 0, b = 0;
                for (int dy = 0; dy < f; dy++)
                    for (int dx = 0; dx < f; dx++) {
                        int c = src.getPixel(x * f + dx, y * f + dy);
                        r += (c >> 16) & 0xFF;
                        gr += (c >> 8) & 0xFF;
                        b += c & 0xFF;
                    }
                int n = f * f;
                out.setPixel(x, y, 0xFF000000 | (r / n) << 16 | (gr / n) << 8 | (b / n));
            }
        return out;
    }

    private static void save(NativeImage full, String key, String info) {
        try (full; NativeImage img = shrink(full)) {
            Files.createDirectories(DIR);
            // place libre, sinon celle de la plus ancienne vue de la partie
            List<Path> existing = files(key);
            String base = fileName(key) + "-";
            int slot = 0;
            if (existing.size() >= SLOTS) {
                String oldest = existing.get(existing.size() - 1).getFileName().toString();
                slot = Integer.parseInt(oldest.substring(base.length(), oldest.length() - 4));
            } else {
                while (Files.exists(DIR.resolve(base + slot + ".png"))) slot++;
            }
            String name = base + slot;
            Path tmp = DIR.resolve(name + ".png.tmp");
            img.writeToFile(tmp);
            Properties p = new Properties();
            p.setProperty("key", key);
            p.setProperty("info", info);
            p.setProperty("at", Long.toString(System.currentTimeMillis()));
            try (var out = Files.newOutputStream(DIR.resolve(name + ".properties"))) {
                p.store(out, null);
            }
            Files.move(tmp, DIR.resolve(name + ".png"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            prune();
        } catch (IOException | RuntimeException e) {
            Aurora.LOGGER.warn("Souvenirs du menu : enregistrement impossible", e);
        }
    }

    /** Garde les {@value #KEEP_GAMES} parties jouées le plus récemment. */
    private static void prune() throws IOException {
        List<Path> all;
        try (Stream<Path> s = Files.list(DIR)) {
            all = s.filter(f -> f.getFileName().toString().endsWith(".png")).toList();
        }
        Map<String, Long> games = new HashMap<>();
        for (Path f : all) games.merge(game(f), f.toFile().lastModified(), Math::max);
        if (games.size() <= KEEP_GAMES) return;
        List<String> old = games.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .skip(KEEP_GAMES).map(Map.Entry::getKey).toList();
        for (Path f : all) {
            if (!old.contains(game(f))) continue;
            String n = f.getFileName().toString();
            Files.deleteIfExists(f);
            Files.deleteIfExists(DIR.resolve(n.substring(0, n.length() - 4) + ".properties"));
        }
    }

    /** « world_x-1a2b » pour « world_x-1a2b-3.png ». */
    private static String game(Path f) {
        String n = f.getFileName().toString();
        return n.substring(0, n.lastIndexOf('-'));
    }

    // ---- lecture (menu principal)

    /** Empreinte des vues d'une partie sur le disque : change dès qu'une vue est ajoutée ou remplacée. */
    private static long stamp(String key) {
        try {
            long h = 17;
            for (Path f : files(key)) h = h * 31 + f.toFile().lastModified();
            return h;
        } catch (IOException e) {
            return 0;
        }
    }

    /** À l'ouverture du menu : relit les parties dont les vues ont changé depuis leur chargement. */
    public static void refresh() {
        loading.clear();
        loaded.entrySet().removeIf(e -> {
            if (stamp(e.getKey()) == loadedStamp.getOrDefault(e.getKey(), 0L)) return false;
            for (Shot s : e.getValue()) Minecraft.getInstance().getTextureManager().release(s.tex());
            loadedStamp.remove(e.getKey());
            return true;
        });
    }

    /** Vues de la partie (la plus récente d'abord) ; liste vide tant qu'elles ne sont pas chargées ou s'il n'y en a pas. */
    public static List<Shot> get(String key) {
        if (key == null) return List.of();
        List<Shot> s = loaded.get(key);
        if (s != null || !loading.add(key)) return s != null ? s : List.of();
        IO.execute(() -> {
            record Read(NativeImage img, String info, long at) {}
            List<Read> reads = new ArrayList<>();
            long st = stamp(key);
            try {
                for (Path png : files(key)) {
                    String n = png.getFileName().toString();
                    Path props = DIR.resolve(n.substring(0, n.length() - 4) + ".properties");
                    try (InputStream in = Files.newInputStream(png)) {
                        NativeImage img = NativeImage.read(in);
                        Properties p = new Properties();
                        if (Files.exists(props)) try (var pin = Files.newInputStream(props)) {
                            p.load(pin);
                        }
                        reads.add(new Read(img, p.getProperty("info", ""), png.toFile().lastModified()));
                    } catch (IOException | RuntimeException ignored) {
                        // image abîmée : les autres suffisent
                    }
                }
            } catch (IOException ignored) {
                // dossier illisible : pas de vue
            }
            Minecraft.getInstance().execute(() -> {
                if (reads.isEmpty()) return; // pas encore de vue : on retentera au prochain menu (refresh)
                List<Shot> shots = new ArrayList<>();
                for (Read r : reads) {
                    Identifier id = Identifier.fromNamespaceAndPath("aurora", "place/" + texCounter++);
                    Minecraft.getInstance().getTextureManager().register(id, new SmoothTexture(() -> "Paranoia last place", r.img()));
                    shots.add(new Shot(id, r.img().getWidth(), r.img().getHeight(), r.info(), r.at()));
                }
                loaded.put(key, List.copyOf(shots));
                loadedStamp.put(key, st);
                loading.remove(key);
            });
        });
        return List.of();
    }
}
