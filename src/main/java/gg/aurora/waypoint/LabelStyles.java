package gg.aurora.waypoint;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.blaze3d.platform.NativeImage;
import gg.aurora.Aurora;
import gg.aurora.ui.Draw;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Label styles made by the player (shared by every world): which parts show (icon, name, distance), their size,
 * color and visibility rules, the layout and the background. Plus image icons from config/aurora/waypoint_icons.
 */
public final class LabelStyles {
    private LabelStyles() {}

    public static final String[] LAYOUTS = {"Row", "Stacked"};
    public static final String[] SHOW = {"Always", "When aimed at", "Never"};
    public static final String[] COLORS = {"Waypoint color", "White", "Custom"};

    /** One part of the label. */
    public static class Part {
        public int show = 0;
        public boolean hideNear;
        public float scale = 1;
        public int colorMode;
        public int color = 0xFFFFFF;
        public boolean shadow = true;

        Part(int colorMode) {
            this.colorMode = colorMode;
        }

        Part copy() {
            Part p = new Part(colorMode);
            p.show = show;
            p.hideNear = hideNear;
            p.scale = scale;
            p.color = color;
            p.shadow = shadow;
            return p;
        }
    }

    public static class Style {
        public String id = UUID.randomUUID().toString().substring(0, 8);
        public String name = "My style";
        public int layout = 0;
        public boolean background = true;
        public float bgOpacity = 0.8f;
        public int padding = 4;
        /** Highlight the waypoint's block (off: label only, like a base marker). */
        public boolean block = true;
        public Part icon = new Part(0), title = new Part(1), distance = new Part(1);

        public Style copy() {
            Style s = new Style();
            s.name = name;
            s.layout = layout;
            s.background = background;
            s.bgOpacity = bgOpacity;
            s.padding = padding;
            s.block = block;
            s.icon = icon.copy();
            s.title = title.copy();
            s.distance = distance.copy();
            return s;
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("aurora").resolve("label_styles.json");
    public static final Path ICONS = FabricLoader.getInstance().getConfigDir().resolve("aurora").resolve("waypoint_icons");
    public static final List<Style> ALL = new ArrayList<>();
    private static boolean loaded;

    public static List<Style> all() {
        if (!loaded) {
            loaded = true;
            try (Reader r = Files.newBufferedReader(FILE)) {
                List<Style> l = GSON.fromJson(r, new TypeToken<List<Style>>() {}.getType());
                if (l != null) for (Style s : l) if (s != null && s.icon != null && s.title != null && s.distance != null) ALL.add(s);
            } catch (java.nio.file.NoSuchFileException ignored) {
                // no style made yet
            } catch (Exception e) {
                Aurora.LOGGER.warn("Label styles unreadable: {}", e.toString());
            }
        }
        return ALL;
    }

    public static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Path tmp = FILE.resolveSibling("label_styles.json.tmp");
            try (Writer w = Files.newBufferedWriter(tmp)) {
                GSON.toJson(ALL, w);
            }
            Files.move(tmp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            Aurora.LOGGER.warn("Label styles not saved: {}", e.toString());
        }
    }

    public static Style get(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Style s : all()) if (s.id.equals(id)) return s;
        return null;
    }

    /** False when the waypoint's style turns the block highlight off. */
    public static boolean block(Waypoint w) {
        Style s = get(w.style);
        return s == null || s.block;
    }

    // ===================================================================== image icons

    private record Img(Identifier id, int w, int h) {}

    private static final Map<String, Img> IMAGES = new HashMap<>();
    private static int seq;

    /** PNG files of the icons folder, sorted. */
    public static List<String> images() {
        try (Stream<Path> s = Files.list(ICONS)) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.toLowerCase(Locale.ROOT).endsWith(".png")).sorted().toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    public static void openFolder() {
        try {
            Files.createDirectories(ICONS);
        } catch (Exception ignored) {
            // openPath shows the error itself
        }
        net.minecraft.util.Util.getPlatform().openPath(ICONS);
    }

    /** Loaded once, shrunk to 64 px at most; null when the file is missing or unreadable. */
    private static Img image(String file) {
        if (file == null || file.isEmpty()) return null;
        if (IMAGES.containsKey(file)) return IMAGES.get(file);
        Img img = null;
        Path p = ICONS.resolve(file).normalize();
        if (p.startsWith(ICONS) && Files.isRegularFile(p)) {
            try (var in = Files.newInputStream(p)) {
                NativeImage n = NativeImage.read(in);
                if (Math.max(n.getWidth(), n.getHeight()) > 64) {
                    double k = 64.0 / Math.max(n.getWidth(), n.getHeight());
                    NativeImage small = new NativeImage(Math.max(1, (int) (n.getWidth() * k)), Math.max(1, (int) (n.getHeight() * k)), false);
                    n.resizeSubRectTo(0, 0, n.getWidth(), n.getHeight(), small);
                    n.close();
                    n = small;
                }
                Identifier id = Identifier.fromNamespaceAndPath("aurora", "dynamic/wp_icon_" + (seq++));
                Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "Waypoint icon", n));
                img = new Img(id, n.getWidth(), n.getHeight());
            } catch (Exception e) {
                Aurora.LOGGER.warn("Waypoint icon unreadable ({}): {}", file, e.toString());
            }
        }
        IMAGES.put(file, img);
        return img;
    }

    /** Image icon fitted in a size × size square centered on (cx, cy). False when there is no image to draw. */
    public static boolean drawImage(GuiGraphics g, String file, float cx, float cy, float size, float a) {
        Img img = image(file);
        if (img == null) return false;
        float k = size / Math.max(img.w(), img.h()), w = img.w() * k, h = img.h() * k;
        Draw.image(g, img.id(), cx - w / 2, cy - h / 2, w, h, img.w(), img.h(), 0, 0, img.w(), img.h(), Draw.withAlpha(0xFFFFFF, a));
        return true;
    }

    /** Forgets the loaded images (files changed in the folder). */
    public static void reloadImages() {
        for (Img i : IMAGES.values()) if (i != null) Minecraft.getInstance().getTextureManager().release(i.id());
        IMAGES.clear();
    }

    // ===================================================================== drawing

    private static final int GLASS = 0x121419;

    private static boolean visible(Part p, double dist, boolean aimed) {
        return (p.show == 0 || p.show == 1 && aimed) && !(p.hideNear && dist < 10);
    }

    private static int color(Part p, Waypoint w) {
        return p.colorMode == 0 ? w.color : p.colorMode == 1 ? 0xFFFFFF : p.color;
    }

    /** Label in style s, content above (cx, cy) like the built-in presets; the pose is already scaled. */
    static void draw(GuiGraphics g, Font font, Waypoint w, Style s, double dist, boolean name, boolean aimed, float a) {
        boolean ic = visible(s.icon, dist, aimed) && w.iconType != 0;
        boolean ti = name && visible(s.title, dist, aimed) && !w.name.isEmpty();
        boolean di = visible(s.distance, dist, aimed);
        String d = WaypointHud.distText(dist);
        float is = 12 * s.icon.scale, ts = 0.9f * s.title.scale, ds = 0.75f * s.distance.scale;
        float iw = ic ? is : 0, tw = ti ? Draw.width(w.name, ts) : 0, dw = di ? Draw.width(d, ds) : 0;
        float th = ti ? 8 * ts : 0, dh = di ? 8 * ds : 0;
        float pad = s.padding, gap = 3;
        float bw, bh;
        boolean row = s.layout == 0;
        int parts = (ic ? 1 : 0) + (ti ? 1 : 0) + (di ? 1 : 0);
        if (parts == 0) {
            WaypointHud.anchor(g, w.color, a);
            return;
        }
        if (row) {
            bw = iw + tw + dw + gap * (parts - 1) + 2 * pad;
            bh = Math.max(iw, Math.max(th, dh)) + 2 * pad;
        } else {
            bw = Math.max(iw, Math.max(tw, dw)) + 2 * pad;
            bh = iw + th + dh + gap * (parts - 1) + 2 * pad;
        }
        float x0 = -bw / 2, y0 = -bh - 5;
        if (s.background) {
            Draw.rrect(g, x0, y0, bw, bh, 3, Draw.withAlpha(GLASS, s.bgOpacity * a));
            Draw.ring(g, x0, y0, bw, bh, 3, Draw.withAlpha(0xFFFFFF, 0.08f * s.bgOpacity * a));
        }
        if (row) {
            float x = x0 + pad, mid = y0 + bh / 2;
            if (ic) {
                icon(g, font, w, s.icon, x + iw / 2, mid, is, a);
                x += iw + gap;
            }
            if (ti) {
                text(g, w.name, s.title, w, x, mid - th / 2, ts, a);
                x += tw + gap;
            }
            if (di) text(g, d, s.distance, w, x, mid - dh / 2, ds, a);
        } else {
            float y = y0 + pad;
            if (ic) {
                icon(g, font, w, s.icon, 0, y + iw / 2, is, a);
                y += iw + gap;
            }
            if (ti) {
                text(g, w.name, s.title, w, -tw / 2, y, ts, a);
                y += th + gap;
            }
            if (di) text(g, d, s.distance, w, -dw / 2, y, ds, a);
        }
        WaypointHud.anchor(g, w.color, a);
    }

    private static void text(GuiGraphics g, String str, Part p, Waypoint w, float x, float y, float scale, float a) {
        int c = Draw.withAlpha(color(p, w), a);
        if (p.shadow) WaypointHud.shadowText(g, str, x, y, scale, c);
        else Draw.text(g, str, x, y, scale, c);
    }

    /** Icon of the waypoint (item, letter or image) in a size square; a dot when it has none to show. */
    private static void icon(GuiGraphics g, Font font, Waypoint w, Part p, float cx, float cy, float size, float a) {
        if (w.iconType == 3 && drawImage(g, w.icon, cx, cy, size, a)) return;
        if (w.iconType == 1 && a > 0.6f) {
            ItemStack st = Waypoints.iconStack(w);
            if (!st.isEmpty()) {
                g.pose().pushMatrix();
                g.pose().translate(cx - size / 2, cy - size / 2);
                g.pose().scale(size / 16, size / 16);
                g.renderItem(st, 0, 0);
                g.pose().popMatrix();
                return;
            }
        }
        int c = color(p, w);
        if (w.iconType == 2) {
            String letter = w.name.isEmpty() ? "?" : w.name.substring(0, 1).toUpperCase(Locale.ROOT);
            float sc = size / 9;
            Draw.centered(g, letter, cx, cy - 3.5f * sc, sc, Draw.withAlpha(c, a));
            return;
        }
        Draw.rrect(g, cx - size / 4, cy - size / 4, size / 2, size / 2, size / 4, Draw.withAlpha(c, a));
    }
}
