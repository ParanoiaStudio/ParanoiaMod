package gg.aurora.ui;

import com.mojang.blaze3d.platform.NativeImage;
import gg.aurora.Aurora;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Viseur dessiné à la main : image carrée sauvegardée dans config/aurora/. Grilles impaires (15, 31, 63) :
 * une case centrale existe, un trait d'une case tombe pile au centre de l'écran.
 * Les anciens dessins pairs (16, 32, 64) sont convertis au chargement.
 * MAIN = viseur normal, TARGET = forme affichée en visant une cible (vide = on garde MAIN).
 */
public final class CrosshairArt {
    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("aurora");

    public static final CrosshairArt MAIN = new CrosshairArt("custom_crosshair", "crosshair.png", 0);
    public static final CrosshairArt TARGET = new CrosshairArt("custom_crosshair_target", "crosshair_target.png", -1);

    public final Identifier tex;
    private final Path file;
    private final int defaultPreset;

    public static final int[] SIZES = {15, 31, 63};

    public int size = 15;
    public int[] pixels = new int[15 * 15];
    /** Aucun pixel dessiné (mis à jour à chaque envoi au GPU). */
    public boolean blank = true;
    private boolean loaded, uploaded;

    private CrosshairArt(String texName, String fileName, int defaultPreset) {
        this.tex = Identifier.fromNamespaceAndPath("aurora", texName);
        this.file = DIR.resolve(fileName);
        this.defaultPreset = defaultPreset;
    }

    public void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        int[] read = read(file);
        if (read != null) {
            size = (int) Math.sqrt(read.length);
            pixels = read;
            return;
        }
        reset();
    }

    /** Dessin par défaut : premier modèle pour MAIN, vide pour TARGET. */
    public void reset() {
        size = 15;
        pixels = defaultPreset < 0 ? new int[15 * 15] : Presets.pixel(defaultPreset, 15);
    }

    /** Envoie l'image au GPU (à chaque modification). */
    public void upload() {
        ensureLoaded();
        NativeImage img = new NativeImage(size, size, true);
        boolean empty = true;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int c = pixels[y * size + x];
                img.setPixel(x, y, c);
                empty &= (c >>> 24) == 0;
            }
        }
        blank = empty;
        Minecraft.getInstance().getTextureManager().register(tex, new DynamicTexture(() -> "aurora_" + tex.getPath(), img));
        uploaded = true;
    }

    public boolean ready() {
        if (!uploaded) upload();
        return uploaded;
    }

    public void save() {
        write(file, size, pixels);
        upload();
    }

    /**
     * Change la taille de la grille en gardant le dessin. Chaque case lit la case source sous son centre :
     * la case centrale reste au centre et le dessin reste symétrique, même après plusieurs allers-retours.
     */
    public void resize(int n) {
        int[] out = new int[n * n];
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++) out[y * n + x] = pixels[((2 * y + 1) * size / (2 * n)) * size + (2 * x + 1) * size / (2 * n)];
        size = n;
        pixels = out;
    }

    /** Lit un viseur enregistré (carré de 8 à 64 px), null s'il manque ou est illisible. */
    public static int[] read(Path f) {
        if (!Files.isRegularFile(f)) return null;
        try (InputStream in = Files.newInputStream(f); NativeImage img = NativeImage.read(in)) {
            int n = img.getWidth();
            if (n != img.getHeight() || n < 8 || n > 64) return null;
            // ancien dessin pair : on retire la 1re ligne et la 1re colonne, l'ancien repère (case n/2) devient le centre
            int o = n % 2 == 0 ? 1 : 0, m = n - o;
            int[] p = new int[m * m];
            for (int y = 0; y < m; y++) for (int x = 0; x < m; x++) p[y * m + x] = img.getPixel(x + o, y + o);
            return p;
        } catch (Exception e) {
            Aurora.LOGGER.warn("Viseur dessiné illisible : {}", e.toString());
            return null;
        }
    }

    public static void write(Path f, int n, int[] p) {
        try {
            Files.createDirectories(f.getParent());
            try (NativeImage img = new NativeImage(n, n, true)) {
                for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) img.setPixel(x, y, p[y * n + x]);
                img.writeToFile(f);
            }
        } catch (Exception e) {
            Aurora.LOGGER.warn("Impossible d'enregistrer le viseur : {}", e.toString());
        }
    }

    /** Emplacement d'un preset enregistré par le joueur. */
    public static Path presetFile(int slot) {
        return DIR.resolve("crosshairs").resolve("preset_" + slot + ".png");
    }

    /** Dessins prédéfinis (pixel art), générés à n'importe quelle taille. */
    public static final class Presets {
        private Presets() {}

        public static final String[] NAMES = {"Thin cross", "Cross + dot", "Dot", "Circle", "Target", "X", "Chevron", "Brackets",
                "Bold cross", "Wide gap", "Diamond", "Square", "Triangle", "Tri-dot", "Ring + cross", "Plus"};

        public static int[] pixel(int id, int n) {
            int[] p = new int[n * n];
            int w = 0xFFFFFFFF;
            float c = (n - 1) / 2f;
            int t = Math.max(1, n / 16);
            int gap = Math.max(1, n / 8), len = n / 2 - gap - 1;
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    float dx = x - c, dy = y - c;
                    float r = (float) Math.sqrt(dx * dx + dy * dy);
                    boolean on = switch (id) {
                        case 0 -> (Math.abs(dx) < t * 0.5f + 0.01f && Math.abs(dy) > gap && Math.abs(dy) <= gap + len)
                                || (Math.abs(dy) < t * 0.5f + 0.01f && Math.abs(dx) > gap && Math.abs(dx) <= gap + len);
                        case 1 -> (Math.abs(dx) < t * 0.5f + 0.01f && Math.abs(dy) > gap && Math.abs(dy) <= gap + len)
                                || (Math.abs(dy) < t * 0.5f + 0.01f && Math.abs(dx) > gap && Math.abs(dx) <= gap + len) || r <= t * 0.75f;
                        case 2 -> r <= Math.max(1, n / 10f);
                        case 3 -> Math.abs(r - n * 0.35f) <= t * 0.6f;
                        case 4 -> Math.abs(r - n * 0.4f) <= t * 0.6f || r <= Math.max(1, n / 14f);
                        case 5 -> (Math.abs(dx - dy) <= t * 0.7f || Math.abs(dx + dy) <= t * 0.7f) && r > gap && r < n * 0.45f;
                        case 6 -> dy > 0 && Math.abs(Math.abs(dx) - dy) <= t * 0.7f && dy < n * 0.35f;
                        case 8 -> (Math.abs(dx) <= t * 1.5f && Math.abs(dy) > gap && Math.abs(dy) <= gap + len)
                                || (Math.abs(dy) <= t * 1.5f && Math.abs(dx) > gap && Math.abs(dx) <= gap + len);
                        case 9 -> (Math.abs(dx) < t * 0.5f + 0.01f && Math.abs(dy) > n * 0.28f && Math.abs(dy) < n * 0.47f)
                                || (Math.abs(dy) < t * 0.5f + 0.01f && Math.abs(dx) > n * 0.28f && Math.abs(dx) < n * 0.47f);
                        case 10 -> Math.abs(Math.abs(dx) + Math.abs(dy) - n * 0.34f) <= t * 0.75f;
                        case 11 -> Math.max(Math.abs(dx), Math.abs(dy)) <= n * 0.3f && Math.max(Math.abs(dx), Math.abs(dy)) > n * 0.3f - t;
                        case 12 -> {
                            float e = n * 0.34f;
                            yield (Math.abs(dy - e * 0.6f) <= t * 0.6f && Math.abs(dx) <= e) || (dy <= e * 0.6f && dy >= -e
                                    && Math.abs(Math.abs(dx) - (dy + e) * 0.62f) <= t * 0.7f);
                        }
                        case 13 -> {
                            boolean d0 = Math.hypot(dx, dy + n * 0.3f) <= Math.max(1, n / 12f);
                            boolean d1 = Math.hypot(dx - n * 0.26f, dy - n * 0.15f) <= Math.max(1, n / 12f);
                            boolean d2 = Math.hypot(dx + n * 0.26f, dy - n * 0.15f) <= Math.max(1, n / 12f);
                            yield d0 || d1 || d2;
                        }
                        case 14 -> Math.abs(r - n * 0.42f) <= t * 0.6f || (Math.abs(dx) < t * 0.5f + 0.01f && Math.abs(dy) < n * 0.3f && Math.abs(dy) > gap)
                                || (Math.abs(dy) < t * 0.5f + 0.01f && Math.abs(dx) < n * 0.3f && Math.abs(dx) > gap);
                        case 15 -> (Math.abs(dx) < t * 0.5f + 0.01f && Math.abs(dy) <= n * 0.4f) || (Math.abs(dy) < t * 0.5f + 0.01f && Math.abs(dx) <= n * 0.4f);
                        default -> {
                            float a = n * 0.38f, b = n * 0.18f;
                            boolean edgeX = Math.abs(Math.abs(dx) - a) <= t * 0.5f && Math.abs(dy) <= a && Math.abs(dy) >= a - b;
                            boolean edgeY = Math.abs(Math.abs(dy) - a) <= t * 0.5f && Math.abs(dx) <= a && Math.abs(dx) >= a - b;
                            yield edgeX || edgeY;
                        }
                    };
                    if (on) p[y * n + x] = w;
                }
            }
            return p;
        }
    }
}
