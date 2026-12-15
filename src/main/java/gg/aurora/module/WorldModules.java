package gg.aurora.module;

import gg.aurora.ui.ColorPicker;
import gg.aurora.ui.Draw;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Rows;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Locale;

/**
 * Modules visuels / monde : taille des objets, Item Physic, contour de bloc, ciel, météo,
 * vitesse de vol et Optimizer +++. Les mixins appellent les méthodes statiques d'ici.
 */
public final class WorldModules {
    private WorldModules() {}

    private static String pct(double v) {
        return Math.round(v * 100) + " %";
    }

    private static Rows.Slider scaleRow(Module m, String label, String key) {
        return new Rows.Slider(label, null, 0.5, 3, 0.05, () -> m.opt(key, 1), v -> m.set(key, v), WorldModules::pct);
    }

    public static final Module ITEM_SIZE = Modules.register(new Module("item_size", "Item Size", Category.VISUALS, Icons.TOTEM, false))
            .withSettings(WorldModules::itemSizeRows);

    private static final String CUSTOM = "item:";

    /** Réglages rangés comme ceux des waypoints : forme, position, mouvement, taille par type, objets ajoutés. */
    private static List<gg.aurora.ui.Rows.Row> itemSizeRows() {
        var m = WorldModules.ITEM_SIZE;
        List<gg.aurora.ui.Rows.Row> rows = new java.util.ArrayList<>(List.of(
                new gg.aurora.ui.WaypointRows.Header("Shape", null),
                scaleRow(m, "Width (X)", "sx"),
                scaleRow(m, "Height (Y)", "sy"),
                scaleRow(m, "Depth (Z)", "sz"),
                new gg.aurora.ui.WaypointRows.Header("Position", null),
                new Rows.Slider("Lift", "Height above the ground", -0.5, 1, 0.05, () -> m.opt("lift", 0), v -> m.set("lift", v),
                        v -> String.format(Locale.ROOT, "%+.2f", v)),
                new Rows.Slider("Rotation", "Fixed turn added to every item", 0, 360, 5, () -> m.opt("yaw", 0), v -> m.set("yaw", v),
                        v -> Math.round(v) + "°"),
                new Rows.Slider("Tilt", "Leans items forward", -90, 90, 5, () -> m.opt("tilt", 0), v -> m.set("tilt", v),
                        v -> Math.round(v) + "°"),
                new gg.aurora.ui.WaypointRows.Header("Motion", null),
                new Rows.Toggle("Bobbing", "Items float up and down", () -> m.flag("bob", true), v -> m.set("bob", v)),
                new Rows.Slider("Spin speed", "0 = items stand still", 0, 3, 0.05, () -> m.opt("spin", 1), v -> m.set("spin", v), WorldModules::pct),
                new gg.aurora.ui.WaypointRows.Header("Size by type", null),
                scaleRow(m, "All items", "all"),
                scaleRow(m, "Swords", "sword"),
                scaleRow(m, "Golden apples", "gapple"),
                scaleRow(m, "Potions", "potion"),
                scaleRow(m, "Totems", "totem"),
                scaleRow(m, "Ender pearls", "pearl"),
                new gg.aurora.ui.WaypointRows.Header("Your items", null)));
        for (String key : new java.util.ArrayList<>(m.opts.keySet())) {
            if (!key.startsWith(CUSTOM)) continue;
            String id = key.substring(CUSTOM.length());
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(net.minecraft.resources.Identifier.tryParse(id));
            String name = item.map(i -> new ItemStack(i).getHoverName().getString()).orElse(id);
            rows.add(scaleRow(m, name, key));
            rows.add(new gg.aurora.ui.Rows.Button("Remove " + name, null, gg.aurora.ui.Icons.TRASH, () -> {
                m.opts.remove(key);
                gg.aurora.Config.save();
            }));
        }
        rows.add(new gg.aurora.ui.Rows.Button("Add an item…", "Pick any block or item", gg.aurora.ui.Icons.SEARCH, () -> {
            var mc = net.minecraft.client.Minecraft.getInstance();
            mc.setScreen(new gg.aurora.ui.ItemPickerScreen(mc.screen, "", id -> {
                if (id != null && !id.isEmpty() && !m.opts.containsKey(CUSTOM + id)) m.set(CUSTOM + id, 1.5);
            }));
        }));
        rows.add(new gg.aurora.ui.WaypointRows.Header("Reset", null));
        rows.add(new gg.aurora.ui.Rows.Button("Reset Item Size", "Back to vanilla size and motion (keeps your items)", gg.aurora.ui.Icons.TRASH, () -> {
            for (String k : new String[]{"sx", "sy", "sz", "lift", "yaw", "tilt", "bob", "spin", "all", "sword", "gapple", "potion", "totem", "pearl"}) m.opts.remove(k);
            gg.aurora.Config.save();
        }));
        return rows;
    }

    /** Échelle d'un objet posé au sol. */
    public static float groundScale(ItemStack st) {
        if (!WorldModules.ITEM_SIZE.enabled || st.isEmpty()) return 1f;
        double s = WorldModules.ITEM_SIZE.opt("all", 1);
        Double custom = WorldModules.ITEM_SIZE.opts.get(CUSTOM + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()));
        if (custom != null) return (float) (s * custom);
        if (st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE)) s *= WorldModules.ITEM_SIZE.opt("gapple", 1);
        else if (st.is(Items.TOTEM_OF_UNDYING)) s *= WorldModules.ITEM_SIZE.opt("totem", 1);
        else if (st.is(Items.POTION) || st.is(Items.SPLASH_POTION) || st.is(Items.LINGERING_POTION)) s *= WorldModules.ITEM_SIZE.opt("potion", 1);
        else if (st.is(Items.ENDER_PEARL)) s *= WorldModules.ITEM_SIZE.opt("pearl", 1);
        else if (net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).getPath().endsWith("_sword")) s *= WorldModules.ITEM_SIZE.opt("sword", 1);
        return (float) s;
    }

    /** Per-axis stretch {x, y, z} of ground items (1 when the module is off). */
    public static float[] groundAxes() {
        var m = WorldModules.ITEM_SIZE;
        if (!m.enabled) return new float[]{1, 1, 1};
        return new float[]{(float) m.opt("sx", 1), (float) m.opt("sy", 1), (float) m.opt("sz", 1)};
    }

    /** Extra height of ground items, in blocks. */
    public static float groundLift() {
        return WorldModules.ITEM_SIZE.enabled ? (float) WorldModules.ITEM_SIZE.opt("lift", 0) : 0f;
    }

    /** Spin, rotation, tilt or bobbing changed from vanilla? */
    public static boolean groundMotion() {
        var m = WorldModules.ITEM_SIZE;
        return m.enabled && (m.opt("spin", 1) != 1 || m.opt("yaw", 0) != 0 || m.opt("tilt", 0) != 0 || !m.flag("bob", true));
    }

    public static final Module ITEM_PHYSIC = Modules.register(new Module("item_physic", "Item Physic", Category.VISUALS, Icons.ARROW_DOWN, false));

    public static final Module BLOCK_OUTLINE = Modules.register(new Module("block_outline", "Block Outline", Category.VISUALS, Icons.HUD, false))
            .withSettings(() -> List.of(
                    new Rows.ColorRow("Color", () -> (int) WorldModules.BLOCK_OUTLINE.opt("color", 0x9D7CFF), v -> WorldModules.BLOCK_OUTLINE.set("color", v)),
                    new Rows.Slider("Opacity", null, 0.1, 1, 0.05, () -> WorldModules.BLOCK_OUTLINE.opt("alpha", 0.9), v -> WorldModules.BLOCK_OUTLINE.set("alpha", v), WorldModules::pct),
                    new Rows.Slider("Thickness", null, 1, 8, 0.5, () -> WorldModules.BLOCK_OUTLINE.opt("width", 3),
                            v -> WorldModules.BLOCK_OUTLINE.set("width", v), v -> String.format(Locale.ROOT, "%.1f px", v)),
                    new Rows.Toggle("Animated rainbow", null, () -> WorldModules.BLOCK_OUTLINE.flag("rainbow", false), v -> WorldModules.BLOCK_OUTLINE.set("rainbow", v))));

    public static int outlineColor(int vanilla) {
        if (!WorldModules.BLOCK_OUTLINE.enabled) return vanilla;
        int rgb = WorldModules.BLOCK_OUTLINE.flag("rainbow", false)
                ? ColorPicker.hsv((System.currentTimeMillis() % 4000) / 4000f, 0.75f, 1f)
                : (int) WorldModules.BLOCK_OUTLINE.opt("color", 0x9D7CFF);
        int a = (int) Math.round(255 * WorldModules.BLOCK_OUTLINE.opt("alpha", 0.9));
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    public static float outlineWidth(float vanilla) {
        return WorldModules.BLOCK_OUTLINE.enabled ? (float) WorldModules.BLOCK_OUTLINE.opt("width", 3) : vanilla;
    }

    public static final Module CUSTOM_SKY = Modules.register(new Module("custom_sky", "Custom Sky", Category.VISUALS, Icons.SUN, false))
            .withSettings(WorldModules::skyRows);

    private static gg.aurora.ui.Rows.Row head(String title) {
        return new gg.aurora.ui.WaypointRows.Header(title, null);
    }

    private static String deg(double v) {
        return Math.round(v) + "°";
    }

    /** Index = saved "ambience" value: new skies go at the end so existing configs keep their sky. */
    public static final String[] AMBIENCES = {"None", "Storm", "Inferno", "Cosmic aurora", "Lightning", "Nebula", "Thunderstorm", "Cursed night",
            "My image", "Clear blue sky", "Sunny", "Light clouds", "Luminous"};

    /** Réglages du ciel rangés par sections, comme ceux des waypoints. */
    private static List<Rows.Row> skyRows() {
        var m = WorldModules.CUSTOM_SKY;
        return List.of(
                head("Ambience"),
                new Rows.Choice("Ambience", AMBIENCES, () -> (int) m.opt("ambience", 0), i -> m.set("ambience", i)),
                new Rows.Button("Next sky image", "PNG panoramas (2:1) from config/aurora/skies", Icons.SUN, gg.aurora.render.SkyFx::nextImage),
                new Rows.Info("Current image", gg.aurora.render.SkyFx::imageName),
                new Rows.Button("Open skies folder", null, Icons.ARROW_DOWN, gg.aurora.render.SkyFx::openFolder),
                new Rows.Slider("Ambience intensity", null, 0.2, 1, 0.05, () -> m.opt("ambienceAlpha", 0.9), v -> m.set("ambienceAlpha", v), WorldModules::pct),
                new Rows.Toggle("Fast sky", "Computed 20 times per second: far fewer GPU costs", () -> m.flag("cached", true), v -> m.set("cached", v)),
                head("Color"),
                new Rows.Toggle("Custom color", null, () -> m.flag("tint", true), v -> m.set("tint", v)),
                new Rows.ColorRow("Sky color", () -> (int) m.opt("color", 0x6A4FD8), v -> m.set("color", v)),
                new Rows.Toggle("Animated rainbow", null, () -> m.flag("rainbow", false), v -> m.set("rainbow", v)),
                new Rows.Toggle("Follow day and night", "Darkens the color at night", () -> m.flag("cycle", true), v -> m.set("cycle", v)),
                new Rows.Slider("Brightness", null, 0.2, 2, 0.05, () -> m.opt("bright", 1), v -> m.set("bright", v), WorldModules::pct),
                new Rows.Slider("Saturation", null, 0, 2, 0.05, () -> m.opt("sat", 1), v -> m.set("sat", v), WorldModules::pct),
                new Rows.Slider("Hue shift", null, -180, 180, 5, () -> m.opt("hue", 0), v -> m.set("hue", v), WorldModules::deg),
                head("Horizon"),
                new Rows.Toggle("Horizon color", "Own color near the horizon, fading into the sky", () -> m.flag("hz", false), v -> m.set("hz", v)),
                new Rows.ColorRow("Horizon", () -> (int) m.opt("hzColor", 0xF27BD1), v -> m.set("hzColor", v)),
                new Rows.Slider("Horizon strength", null, 0, 1, 0.05, () -> m.opt("hzMix", 1), v -> m.set("hzMix", v), WorldModules::pct),
                head("Motion"),
                new Rows.Slider("Sky rotation", "Turns the stars and the ambience, degrees per second", -30, 30, 0.5, () -> m.opt("spin", 0), v -> m.set("spin", v),
                        v -> String.format(Locale.ROOT, "%+.1f°/s", v)),
                new Rows.Toggle("Fixed time", "Only changes what you see", () -> m.flag("fixed", false), v -> m.set("fixed", v)),
                new Rows.Slider("Time", null, 0, 23.75, 0.25, () -> m.opt("hour", 22),
                        v -> m.set("hour", v), v -> String.format(Locale.ROOT, "%02d:%02d", (int) v, (int) Math.round((v % 1) * 60))),
                head("Sun and moon"),
                new Rows.Toggle("Sun", null, () -> m.flag("sun", true), v -> m.set("sun", v)),
                new Rows.Toggle("Moon", null, () -> m.flag("moon", true), v -> m.set("moon", v)),
                new Rows.Toggle("Sunrise glow", "Orange glow at dawn and dusk", () -> m.flag("sunrise", true), v -> m.set("sunrise", v)),
                head("Stars"),
                new Rows.Toggle("Stars always visible", null, () -> m.flag("stars", false), v -> m.set("stars", v)),
                new Rows.Slider("Star brightness", null, 0, 2, 0.05, () -> m.opt("starMul", 1), v -> m.set("starMul", v), WorldModules::pct),
                new Rows.Toggle("Twinkle", "Stars pulse softly", () -> m.flag("twinkle", false), v -> m.set("twinkle", v)),
                head("Clouds"),
                new Rows.Toggle("Clouds", null, () -> m.flag("clouds", true), v -> m.set("clouds", v)),
                new Rows.Toggle("Cloud color", null, () -> m.flag("cloudTint", false), v -> m.set("cloudTint", v)),
                new Rows.ColorRow("Clouds", () -> (int) m.opt("cloudColor", 0xFFFFFF), v -> m.set("cloudColor", v)),
                new Rows.Slider("Cloud opacity", null, 0, 1, 0.05, () -> m.opt("cloudAlpha", 0.8), v -> m.set("cloudAlpha", v), WorldModules::pct),
                head("Fog"),
                new Rows.Slider("Fog distance", "Distance of the haze before the horizon", 0.25, 4, 0.05, () -> m.opt("fogDist", 1), v -> m.set("fogDist", v),
                        WorldModules::pct));
    }

    /** Brightness, saturation and hue shift of Custom Sky applied to a color (RGB, alpha kept). */
    public static int skyAdjust(int argb) {
        var m = WorldModules.CUSTOM_SKY;
        double br = m.opt("bright", 1), sat = m.opt("sat", 1), hue = m.opt("hue", 0);
        if (br == 1 && sat == 1 && hue == 0) return argb;
        float r = (argb >> 16 & 255) / 255f, g = (argb >> 8 & 255) / 255f, b = (argb & 255) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min;
        float h = 0;
        if (d > 0) {
            if (max == r) h = ((g - b) / d) % 6;
            else if (max == g) h = (b - r) / d + 2;
            else h = (r - g) / d + 4;
            h /= 6;
            if (h < 0) h += 1;
        }
        float s = max == 0 ? 0 : d / max;
        h = (float) ((h + hue / 360.0) % 1 + 1) % 1;
        s = (float) Math.min(1, s * sat);
        float v = (float) Math.min(1, max * br);
        return (argb & 0xFF000000) | (ColorPicker.hsv(h, s, v) & 0xFFFFFF);
    }

    /** Fog / horizon color: the sky color, with the Horizon color blended in. */
    public static int horizonColor(int vanilla) {
        var m = WorldModules.CUSTOM_SKY;
        int base = skyColor(vanilla);
        if (!m.enabled || !m.flag("hz", false)) return base;
        int hz = (int) m.opt("hzColor", 0xF27BD1);
        if (m.flag("cycle", true)) hz = dayDim(hz, vanilla);
        hz = skyAdjust(hz);
        return (base & 0xFF000000) | (Draw.lerpColor(base & 0xFFFFFF, hz & 0xFFFFFF, (float) m.opt("hzMix", 1)) & 0xFFFFFF);
    }

    /** Chosen color darkened like the vanilla sky at night (vanilla luminance ~0.7 by day, ~0 at night). */
    private static int dayDim(int rgb, int vanilla) {
        float lum = ((vanilla >> 16 & 255) * 0.3f + (vanilla >> 8 & 255) * 0.59f + (vanilla & 255) * 0.11f) / 255f;
        float k = Math.min(1f, Math.max(0.06f, lum / 0.62f));
        return (Math.round((rgb >> 16 & 255) * k) << 16) | (Math.round((rgb >> 8 & 255) * k) << 8) | Math.round((rgb & 255) * k);
    }

    /** Sky rotation in radians at this moment (0 when off). */
    public static float skySpin() {
        var m = WorldModules.CUSTOM_SKY;
        double speed = m.enabled ? m.opt("spin", 0) : 0;
        if (speed == 0) return 0;
        return (float) Math.toRadians((System.currentTimeMillis() % 3_600_000L) / 1000.0 * speed % 360);
    }

    public static boolean skyHides(String key) {
        return WorldModules.CUSTOM_SKY.enabled && !WorldModules.CUSTOM_SKY.flag(key, true);
    }

    /** Star brightness after the multiplier and the twinkle. */
    public static float starBrightness(float b) {
        var m = WorldModules.CUSTOM_SKY;
        if (!m.enabled) return b;
        b *= (float) m.opt("starMul", 1);
        if (m.flag("twinkle", false)) b *= 0.7f + 0.3f * (float) Math.sin((System.currentTimeMillis() % 100_000L) / 1000.0 * 2.4);
        return b;
    }

    /** Cloud color (ARGB) with the chosen color and opacity. */
    public static int cloudColor(int argb) {
        var m = WorldModules.CUSTOM_SKY;
        if (!m.enabled) return argb;
        int rgb = argb & 0xFFFFFF;
        if (m.flag("cloudTint", false)) rgb = (int) m.opt("cloudColor", 0xFFFFFF) & 0xFFFFFF;
        int a = (int) Math.round(255 * m.opt("cloudAlpha", 0.8));
        return (a << 24) | rgb;
    }

    public static float fogDistance() {
        return WorldModules.CUSTOM_SKY.enabled ? (float) WorldModules.CUSTOM_SKY.opt("fogDist", 1) : 1f;
    }

    /** Couleur du ciel (ARGB) ou la valeur vanilla. */
    public static int skyColor(int vanilla) {
        if (!WorldModules.CUSTOM_SKY.enabled) return vanilla;
        if (!WorldModules.CUSTOM_SKY.flag("tint", true)) return skyAdjust(vanilla);
        int rgb = WorldModules.CUSTOM_SKY.flag("rainbow", false)
                ? ColorPicker.hsv((System.currentTimeMillis() % 20000) / 20000f, 0.55f, 0.85f)
                : (int) WorldModules.CUSTOM_SKY.opt("color", 0x6A4FD8);
        if (WorldModules.CUSTOM_SKY.flag("cycle", true)) {
            float lum = ((vanilla >> 16 & 255) * 0.3f + (vanilla >> 8 & 255) * 0.59f + (vanilla & 255) * 0.11f) / 255f;
            float k = Math.min(1f, Math.max(0.06f, lum / 0.62f));
            rgb = (Math.round((rgb >> 16 & 255) * k) << 16) | (Math.round((rgb >> 8 & 255) * k) << 8) | Math.round((rgb & 255) * k);
        }
        return skyAdjust((vanilla & 0xFF000000) | (rgb & 0xFFFFFF));
    }

    /** Ambiance de ciel : index dans AMBIENCES (0 = aucune, 8 = image de l'utilisateur). */
    public static int ambience() {
        return WorldModules.CUSTOM_SKY.enabled ? (int) WorldModules.CUSTOM_SKY.opt("ambience", 0) : 0;
    }

    public static float ambienceAlpha() {
        return (float) WorldModules.CUSTOM_SKY.opt("ambienceAlpha", 0.9);
    }

    public static boolean starsAlways() {
        return WorldModules.CUSTOM_SKY.enabled && WorldModules.CUSTOM_SKY.flag("stars", false);
    }

    /** Heure du jour imposée en ticks (0 = 6h00), ou -1. */
    public static long fixedTime() {
        long changer = NewModules.fixedTime();
        if (changer >= 0) return changer;
        if (!WorldModules.CUSTOM_SKY.enabled || !WorldModules.CUSTOM_SKY.flag("fixed", false)) return -1;
        double hour = WorldModules.CUSTOM_SKY.opt("hour", 22);
        return (long) (((hour - 6 + 24) % 24) * 1000);
    }

    public static final Module WEATHER = Modules.register(new Module("weather", "Weather Control", Category.VISUALS, Icons.WIFI, false))
            .withSettings(() -> List.of(
                    new Rows.Choice("Weather", new String[]{"Light", "Rain", "Thunderstorm"},
                            () -> (int) WorldModules.WEATHER.opt("mode", 0), i -> WorldModules.WEATHER.set("mode", i))));

    /** -1 = vanilla, sinon niveau de pluie imposé. */
    public static float rainLevel() {
        if (!WorldModules.WEATHER.enabled) return -1;
        return WorldModules.WEATHER.opt("mode", 0) == 0 ? 0f : 1f;
    }

    public static float thunderLevel() {
        if (!WorldModules.WEATHER.enabled) return -1;
        return WorldModules.WEATHER.opt("mode", 0) == 2 ? 1f : 0f;
    }

    public static final Module CLEAR_WATER = Modules.register(new Module("clear_water", "Clear Water", Category.VISUALS, Icons.EYE, false))
            .withSettings(() -> List.of(
                    new Rows.Slider("Clarity", null, 0.2, 1, 0.05, () -> WorldModules.CLEAR_WATER.opt("clarity", 1), v -> WorldModules.CLEAR_WATER.set("clarity", v), WorldModules::pct),
                    new Rows.Toggle("Hide the underwater filter", null, () -> WorldModules.CLEAR_WATER.flag("overlay", true), v -> WorldModules.CLEAR_WATER.set("overlay", v))));

    /** Part de brouillard aquatique retirée (0 = vanilla, 1 = aucun brouillard). */
    public static float waterClarity() {
        return CLEAR_WATER.enabled ? (float) CLEAR_WATER.opt("clarity", 1) : 0f;
    }

    public static boolean hideWaterOverlay() {
        return CLEAR_WATER.enabled && CLEAR_WATER.flag("overlay", true);
    }

    public static final Module FLY_SPEED = Modules.register(new Module("fly_speed", "Fly Speed", Category.PLAYER, Icons.WAND, false) {
        @Override
        protected void onToggle() {
            LocalPlayer p = Minecraft.getInstance().player;
            if (!enabled && p != null) p.getAbilities().setFlyingSpeed(0.05f);
        }
    }).withSettings(() -> List.of(
            new Rows.Slider("Speed (creative)", null, 1, 10, 0.25, () -> WorldModules.FLY_SPEED.opt("mult", 2.5),
                    v -> WorldModules.FLY_SPEED.set("mult", v), v -> String.format(Locale.ROOT, "x%.2f", v))));

    public static final Module OPTIMIZER = Modules.register(new Module("optimizer", "Optimizer +++", Category.MISC, Icons.GAUGE, false))
            .withSettings(() -> List.of(
                    new Rows.Info("Principle", "Cuts what's expensive without touching textures"),
                    new Rows.Choice("Particles", new String[]{"None", "Reduced", "All"},
                            () -> (int) WorldModules.OPTIMIZER.opt("particles", 1), i -> WorldModules.OPTIMIZER.set("particles", i)),
                    new Rows.Slider("Max particles per tick", "Avoids FPS drops in combat (explosions, potions…)", 10, 300, 10,
                            () -> WorldModules.OPTIMIZER.opt("particleCap", 80), v -> WorldModules.OPTIMIZER.set("particleCap", v), v -> Math.round(v) + ""),
                    new Rows.Toggle("Hide potion particles", "Effect swirls around players",
                            () -> WorldModules.OPTIMIZER.flag("potionParticles", true), v -> WorldModules.OPTIMIZER.set("potionParticles", v)),
                    new Rows.Slider("Entity distance", null, 16, 160, 8, () -> WorldModules.OPTIMIZER.opt("entityDist", 64),
                            v -> WorldModules.OPTIMIZER.set("entityDist", v), v -> Math.round(v) + " blocs"),
                    new Rows.Slider("Ground item distance", null, 8, 64, 4, () -> WorldModules.OPTIMIZER.opt("itemDist", 24),
                            v -> WorldModules.OPTIMIZER.set("itemDist", v), v -> Math.round(v) + " blocs"),
                    new Rows.Slider("Block entity distance", "Chests, signs, banners, heads…", 16, 128, 8,
                            () -> WorldModules.OPTIMIZER.opt("blockEntityDist", 48), v -> WorldModules.OPTIMIZER.set("blockEntityDist", v),
                            v -> Math.round(v) + " blocs"),
                    new Rows.Toggle("Dynamic distances", "Shortens distances when FPS drops, restores them after",
                            () -> WorldModules.OPTIMIZER.flag("dynamic", true), v -> WorldModules.OPTIMIZER.set("dynamic", v)),
                    new Rows.Slider("Target FPS", "For dynamic distances", 30, 240, 10, () -> WorldModules.OPTIMIZER.opt("target", 90),
                            v -> WorldModules.OPTIMIZER.set("target", v), v -> Math.round(v) + " FPS"),
                    new Rows.Slider("Unfocused FPS", "When the window isn't active (0 = no limit)", 0, 60, 5,
                            () -> WorldModules.OPTIMIZER.opt("bgFps", 15), v -> WorldModules.OPTIMIZER.set("bgFps", v),
                            v -> v < 1 ? "None" : Math.round(v) + " FPS"),
                    new Rows.Toggle("Hide armor stands", null, () -> WorldModules.OPTIMIZER.flag("hideStands", false), v -> WorldModules.OPTIMIZER.set("hideStands", v)),
                    new Rows.Info("Status", WorldModules::optimizerStatus)));

    /** Culling intelligent (inspiré d'Entity Culling) : ce qui est caché derrière des murs n'est pas dessiné. */
    public static final Module CULLING = Modules.register(new Module("smart_culling", "Smart culling", Category.MISC, Icons.EYE, true))
            .withSettings(() -> List.of(
                    new Rows.Info("Principle", "Skips what's hidden behind opaque blocks"),
                    new Rows.Toggle("Entities", "Mobs, items, frames… behind walls", () -> WorldModules.CULLING.flag("entities", true),
                            v -> WorldModules.CULLING.set("entities", v)),
                    new Rows.Toggle("Block entities", "Chests, signs, banners inside buildings", () -> WorldModules.CULLING.flag("blockEntities", true),
                            v -> WorldModules.CULLING.set("blockEntities", v)),
                    new Rows.Toggle("Players too", "Also hides their name through walls", () -> WorldModules.CULLING.flag("players", false),
                            v -> WorldModules.CULLING.set("players", v)),
                    new Rows.Toggle("Off-screen particles", "Ignores the ones behind you", () -> WorldModules.CULLING.flag("particles", true),
                            v -> WorldModules.CULLING.set("particles", v))));

    /** Entité cachée derrière des blocs (culling intelligent). */
    public static boolean occluded(Entity e) {
        if (!CULLING.enabled || !CULLING.flag("entities", true) || e == Minecraft.getInstance().player || e.isCurrentlyGlowing()) return false;
        if (e instanceof net.minecraft.world.entity.player.Player && !CULLING.flag("players", false)) return false;
        var b = e.getBoundingBox();
        if (b.getXsize() > 4 || b.getYsize() > 4 || b.getZsize() > 4) return false;
        return !gg.aurora.render.Occlusion.visible(((long) e.getId() << 1) | 1, b, 0.25);
    }

    /** Bloc-entité caché derrière des blocs (culling intelligent). */
    public static boolean occluded(net.minecraft.world.level.block.entity.BlockEntity be) {
        if (!CULLING.enabled || !CULLING.flag("blockEntities", true)) return false;
        if (be instanceof net.minecraft.world.level.block.entity.BeaconBlockEntity
                || be instanceof net.minecraft.world.level.block.entity.TheEndGatewayBlockEntity) return false;
        var p = be.getBlockPos();
        int x = p.getX(), y = p.getY(), z = p.getZ();
        return !gg.aurora.render.Occlusion.visible(p.asLong() << 1, x - 0.1, y - 0.1, z - 0.1, x + 1.1, y + 1.1, z + 1.1);
    }

    private static final org.joml.Vector3f FWD = new org.joml.Vector3f();

    /** Particule qui apparaît hors du champ de vision, loin de la caméra. */
    public static boolean offscreenParticle(net.minecraft.client.particle.Particle particle) {
        if (!CULLING.enabled || !CULLING.flag("particles", true)) return false;
        var mc = Minecraft.getInstance();
        var b = particle.getBoundingBox();
        var cam = mc.gameRenderer.getMainCamera();
        var pos = cam.position();
        double dx = (b.minX + b.maxX) / 2 - pos.x, dy = (b.minY + b.maxY) / 2 - pos.y, dz = (b.minZ + b.maxZ) / 2 - pos.z;
        double d2 = dx * dx + dy * dy + dz * dz;
        if (d2 < 8 * 8) return false;
        org.joml.Vector3f f = cam.rotation().transform(FWD.set(0, 0, -1));
        double cos = (dx * f.x + dy * f.y + dz * f.z) / Math.sqrt(d2);
        double half = Math.toRadians(mc.options.fov().get() * 1.6) * 0.5 + 0.3;
        return cos < Math.cos(Math.min(Math.PI, half));
    }

    /** Optimizer actif : le module, ou le Boost en niveau Extrême. */
    public static boolean optimizing() {
        return OPTIMIZER.enabled || gg.aurora.Boost.extreme();
    }

    /** Facteur des distances dynamiques (1 = normal, 0,4 = réduit au maximum). */
    private static float dynFactor = 1;
    private static long lastDyn;
    private static int particlesThisTick;

    private static String optimizerStatus() {
        if (!optimizing()) return "Off";
        String d = OPTIMIZER.flag("dynamic", true) ? " · distances " + Math.round(dynFactor * 100) + " %" : "";
        return Minecraft.getInstance().getFps() + " FPS" + d;
    }

    private static void optimizerTick(Minecraft mc) {
        particlesThisTick = 0;
        long now = System.currentTimeMillis();
        if (!optimizing() || !OPTIMIZER.flag("dynamic", true)) {
            dynFactor = 1;
            return;
        }
        if (now - lastDyn < 1000) return;
        lastDyn = now;
        int fps = mc.getFps(), target = (int) OPTIMIZER.opt("target", 90);
        if (fps < target * 0.9f) dynFactor = Math.max(0.4f, dynFactor - 0.1f);
        else if (fps > target * 1.25f) dynFactor = Math.min(1f, dynFactor + 0.05f);
    }

    /** Facteur appliqué aux distances (dynamique, et réduit en Boost Extrême). */
    private static double distScale() {
        return dynFactor * (gg.aurora.Boost.extreme() && !OPTIMIZER.enabled ? 0.75 : 1);
    }

    /** Distance max des blocs-entités, ou -1 si pas de limite. */
    public static double blockEntityDistance() {
        return optimizing() ? OPTIMIZER.opt("blockEntityDist", 48) * distScale() : -1;
    }

    /** FPS max quand la fenêtre n'a pas le focus (0 = pas de limite). */
    public static int backgroundFps() {
        if (!optimizing() || ModConflicts.dynamicFps) return 0;
        return (int) OPTIMIZER.opt("bgFps", 15);
    }

    private static int particleCounter;

    /** false = la particule est ignorée. */
    public static boolean allowParticle(net.minecraft.client.particle.Particle particle) {
        if (!optimizing()) return true;
        int mode = gg.aurora.Boost.extreme() && !OPTIMIZER.enabled ? 1 : (int) WorldModules.OPTIMIZER.opt("particles", 1);
        if (mode == 0) return false;
        if (particle instanceof net.minecraft.client.particle.SpellParticle && OPTIMIZER.flag("potionParticles", true)) return false;
        if (++particlesThisTick > OPTIMIZER.opt("particleCap", 80)) return false;
        return mode == 2 || (particleCounter++ & 1) == 0;
    }

    /** false = l'entité n'est pas dessinée. */
    public static boolean allowEntity(Entity e, double camX, double camY, double camZ) {
        if (CombatModules.DETAIL.enabled && !(e instanceof net.minecraft.world.entity.player.Player)
                && !CombatModules.allowDetail(e.distanceToSqr(camX, camY, camZ))) return false;
        if (!optimizing() || e == Minecraft.getInstance().player) return true;
        if (e instanceof ArmorStand && WorldModules.OPTIMIZER.flag("hideStands", false) && !e.hasCustomName()) return false;
        double max = e instanceof ItemEntity ? WorldModules.OPTIMIZER.opt("itemDist", 24)
                : WorldModules.OPTIMIZER.opt("entityDist", 64) * (e instanceof net.minecraft.world.entity.player.Player ? 1.5 : 1);
        max *= distScale();
        return e.distanceToSqr(camX, camY, camZ) <= max * max;
    }

    private static Object lastLevel;

    public static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p != null && WorldModules.FLY_SPEED.enabled && p.getAbilities().mayfly) {
            p.getAbilities().setFlyingSpeed((float) (0.05 * WorldModules.FLY_SPEED.opt("mult", 2.5)));
        }
        optimizerTick(mc);
        if (mc.level != lastLevel) {
            lastLevel = mc.level;
        }
    }

    /** Force le chargement de la classe (et donc l'enregistrement des modules). */
    public static void init() {}
}
