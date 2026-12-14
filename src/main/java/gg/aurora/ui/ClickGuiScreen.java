package gg.aurora.ui;

import gg.aurora.Boost;
import gg.aurora.Config;
import gg.aurora.Settings;
import gg.aurora.module.HudModule;
import gg.aurora.module.Module;
import gg.aurora.module.Modules;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Menu Paranoia (RShift). Une seule coque : barre latérale à gauche (catégories de modules, puis
 * Wardrobe / Friends / Settings), contenu au centre. Vue Modules : filtres, recherche, cartes compactes
 * sur trois colonnes ; un module ouvert fait glisser un tiroir de réglages depuis la droite (la grille
 * passe à deux colonnes). Vue Settings : les sections dans la barre latérale, les réglages au centre.
 * Il arrive en 3D (voir {@link gg.aurora.render.Panel3D}).
 */
public class ClickGuiScreen extends Screen {
    enum Tab {
        COMBAT("Combat", Icons.SWORD), COSMETIQUES("Visuals", Icons.SPARKLES), HUD("HUD", Icons.HUD), OPTIMISATION("Performance", Icons.BOLT), CONFORT("Utility", Icons.SLIDERS),
        GARDE_ROBE("Wardrobe", Icons.CAPE), AMIS("Friends", Icons.FRIENDS), PICTURES("Pictures", Icons.IMAGE), MODS("Mods", Icons.LAYERS), PROFIL("Profile", Icons.PERSON), REGLAGES("Settings", Icons.GEAR);

        final String label, icon;

        Tab(String label, String icon) {
            this.label = label;
            this.icon = icon;
        }

        boolean modules() {
            return ordinal() <= 4;
        }
    }

    private static final net.minecraft.resources.Identifier EMBLEM = Draw.tex("ui/title_logo");
    static final String[] FILTERS = {"All", "Enabled", "Favorites", "Heavy"};
    private static final String[] PRESETS = {"Quality", "Balanced", "High FPS"};
    static final String[] QUALITY = {"high", "balanced", "performance"};

    /** Modules d'optimisation (le reste des catégories se répartit entre cosmétique et confort). */
    private static final Set<String> OPTIM = Set.of("optimizer", "smooth_scroll", "hud_cache", "smart_culling", "adaptive_detail", "menu_fps", "adaptive_mode",
            "screen_limit", "scoreboard_cache");
    private static final Set<String> COSMETIC = Set.of("shockwaves", "custom_sky", "weather", "block_outline", "draw_crosshair", "item_size",
            "item_physic", "hit_color", "custom_glint", "totem_anim", "no_totem_anim",
            "hand_pose", "hand_aura", "old_animations", "swing_animation", "low_fire");
    /** Coût de rendu indicatif (badge « Heavy » / « Medium ») ; le diagnostic mesure le réel. */
    private static final Set<String> HEAVY = Set.of("ground_mirror", "motion_blur", "custom_sky", "filters", "hologram", "friend_glow");
    private static final Set<String> MEDIUM = Set.of("hand_aura", "ambient_particles", "trail", "jump_circles", "target_esp", "item_flames",
            "bats", "hitboxes", "chat_plus", "now_playing");

    static Tab lastTab = Tab.COMBAT;
    private static String lastModule;
    private static int lastSection;

    Tab tab = lastTab.modules() ? lastTab : Tab.COMBAT;
    /** Vrai : la barre latérale montre les sections de réglages et le contenu la section ouverte. */
    private boolean settingsView;
    /** Page intégrée (Wardrobe, Friends) affichée à la place des modules. */
    SubScreen page;
    private Tab pageTab;
    private int section = lastSection;
    private List<SettingsSections.Section> sections;
    int filter;
    String query = "";
    boolean searchFocus, presetOpen, closing;
    Module selected;
    private final long openedAt = System.nanoTime();
    long closeAt, contentShownAt = System.nanoTime();
    private long lastFrame = System.nanoTime();
    float frameDt;
    boolean pointer;

    private final Map<Object, Spring> hover = new HashMap<>();
    final Map<Module, Spring> knobs = new HashMap<>();
    private final Spring sideY = Motion.slide(0);
    final Spring drawer = Motion.panel(0);
    final Segmented filters = new Segmented();
    private final RowPanel.Callbacks callbacks = new RowPanel.Callbacks() {
        public void pointer() {
            pointer = true;
        }

        public void sound(float pitch) {
            click(pitch);
        }

        public void changed() {
            Config.save();
        }
    };
    final RowPanel detail = new RowPanel(() -> frameDt, callbacks);
    private final RowPanel settingsPanel = new RowPanel(() -> frameDt, callbacks);
    /** Modules view: filters and search, the card grid, the settings drawer, the live panel. */
    final ModulesView modulesView = new ModulesView(this);

    // géométrie (unités GUI), recalculée à chaque image
    float px, py, pw, ph, sideX, sideW, cx, cw, gridY, gridH, drawerX, drawerW = 178;
    static final float HEADER = 28, SIDE_ROW_MAX = 17, CARD_H = 21, CARD_GAP = 4, FOOTER = 15;

    /** Écran rendu à la fermeture (écran titre) ; null en jeu. */
    private final Screen back;

    public ClickGuiScreen() {
        this(null);
    }

    public ClickGuiScreen(Screen back) {
        super(Component.literal("Paranoia"));
        this.back = back;
        settingsPanel.groups = detail.groups = true;
    }

    /** Ouvre directement les réglages (bouton « Client » de l'écran titre). */
    public static ClickGuiScreen settings(Screen back) {
        ClickGuiScreen s = new ClickGuiScreen(back);
        s.startInSettings = true;
        return s;
    }

    private boolean startInSettings;

    /** HUD masqué tant que le menu est ouvert (rendu propre, et la 3D n'a pas de bord visible). */
    private Boolean savedHideGui;
    /** Live preview: the menu shrinks to a side panel and the game (hand, HUD, sky) shows the changes as they are made. */
    boolean live, liveDrag;
    static final float LIVE_W = 196;

    /**
     * Zoom du panneau. Sa mise en page tient en 600 × 340 unités GUI : sur un grand écran en petite échelle GUI
     * il resterait petit, avec un texte minuscule. On l'agrandit d'un bloc (au plus ×1,5) ; width et height
     * deviennent les dimensions de cet espace zoomé, et les entrées souris y sont ramenées.
     */
    private float zoom = 1;

    /** Dimensions GUI réelles, et zoomées : init() peut être rappelé sans redimensionnement (rebuildWidgets). */
    private int realW = -1, realH = -1, zoomedW = -1, zoomedH = -1;

    /** Vrai si le menu est déjà mis en page pour ces dimensions GUI réelles (avant zoom). */
    public boolean hasRealSize(int w, int h) {
        return realW == w && realH == h && width == zoomedW && height == zoomedH;
    }

    private void applyZoom() {
        if (width != zoomedW || height != zoomedH) {
            realW = width;
            realH = height;
        }
        // mise en page calculée sur le canevas de référence, puis ramenée à l'échelle GUI réelle
        float k = Draw.menuScale(realW, realH), vw = realW / k, vh = realH / k;
        zoom = k * Math.max(1, Math.min(1.5f, Math.min((vw - 24) / 600f, (vh - 24) / 340f) * 0.94f));
        width = zoomedW = Math.round(realW / zoom);
        height = zoomedH = Math.round(realH / zoom);
    }

    private MouseButtonEvent unzoom(MouseButtonEvent e) {
        return zoom == 1 ? e : new MouseButtonEvent(e.x() / zoom, e.y() / zoom, e.buttonInfo());
    }

    @Override
    protected void init() {
        applyZoom();
        if (page != null) page.embed(this, minecraft, width, height);
        if (savedHideGui == null && !WorldPanel.inHostedCall) {
            savedHideGui = minecraft.options.hideGui;
            minecraft.options.hideGui = true;
        }
        if (sections == null) {
            sections = SettingsSections.build(this);
            settingsPanel.setRows(sections.get(section).rows());
        }
        if (startInSettings) {
            startInSettings = false;
            settingsView = true;
            contentShownAt = System.nanoTime();
        }
        if (selected == null && lastModule != null) {
            Module m = Modules.byId(lastModule);
            if (m != null && pillar(m) == tab) select(m, false);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ===================================================================== modules affichés

    /** Where a module lives: by what it does for the player, one obvious place each. */
    static Tab pillar(Module m) {
        if (m.category == gg.aurora.module.Category.HUD) return Tab.HUD;
        if (m.category == gg.aurora.module.Category.PVP) return Tab.COMBAT;
        if (OPTIM.contains(m.id)) return Tab.OPTIMISATION;
        if (m.category == gg.aurora.module.Category.VISUALS || COSMETIC.contains(m.id)) return Tab.COSMETIQUES;
        return Tab.CONFORT;
    }

    private static String favKey;
    private static Set<String> favSet = Set.of();

    /** Read several times a frame: re-parsed only when the setting string changes. */
    static Set<String> favorites() {
        if (!Settings.favorites.equals(favKey)) {
            Set<String> s = new LinkedHashSet<>();
            for (String id : Settings.favorites.split(",")) if (!id.isBlank()) s.add(id);
            favSet = s;
            favKey = Settings.favorites;
        }
        return favSet;
    }

    private static void setFavorite(String id, boolean on) {
        Set<String> s = new LinkedHashSet<>(favorites());
        if (on) s.add(id);
        else s.remove(id);
        Settings.favorites = String.join(",", s);
        Config.save();
    }

    List<Module> visible() {
        List<Module> out = new ArrayList<>();
        Set<String> fav = favorites();
        String q = query.toLowerCase(Locale.ROOT);
        for (Module m : Modules.ALL) {
            // la recherche parcourt toutes les catégories
            if (q.isEmpty() ? pillar(m) != tab : !m.name.toLowerCase(Locale.ROOT).contains(q) && !m.id.contains(q)) continue;
            if (filter == 1 && !m.enabled || filter == 2 && !fav.contains(m.id) || filter == 3 && !HEAVY.contains(m.id) && !MEDIUM.contains(m.id))
                continue;
            out.add(m);
        }
        // regroupés par ce qu'ils font, A-Z dans un groupe
        out.sort(java.util.Comparator.<Module>comparingInt(m -> m.groupOrder).thenComparing(m -> m.name.toLowerCase(Locale.ROOT)));
        return out;
    }

    static String cost(Module m) {
        return HEAVY.contains(m.id) ? "Heavy" : MEDIUM.contains(m.id) ? "Medium" : "Light";
    }

    static int costColor(Module m) {
        return HEAVY.contains(m.id) ? 0xF2545B : MEDIUM.contains(m.id) ? 0xF2B84A : 0x5EE6A8;
    }

    void select(Module m, boolean sound) {
        if (m == null && live) setLive(false);
        selected = m;
        lastModule = m == null ? null : m.id;
        List<Rows.Row> rows = new ArrayList<>();
        if (m != null) {
            if (m instanceof HudModule h) rows.add(new HudPreviewRow(h));
            else if (canLive(m)) {
                rows.add(new Rows.Button(live ? "Back to the menu" : "Live preview", live ? "Esc does the same"
                        : "See it on your own view while you change it", Icons.EYE, () -> minecraft.execute(() -> {
                    setLive(!live);
                    select(m, false);
                })));
                String play = live ? gg.aurora.LiveDemo.playLabel(m) : null;
                if (play != null) rows.add(new Rows.Button(play, gg.aurora.LiveDemo.playHint(m), Icons.EYE, () -> gg.aurora.LiveDemo.play(m)));
            } else {
                // hors partie : aperçu capturé de l'effet (modules Visuals), s'il est dans le jar
                var pid = net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora", "textures/preview/" + m.id + ".png");
                if (minecraft.getResourceManager().getResource(pid).isPresent()) rows.add(new Rows.Picture(pid, 384, 216, 6));
            }
            rows.addAll(m.settings());
            rows.add(new Rows.KeyBind("Shortcut", "Press once: on · again: off · Delete: none", () -> m.key, v -> {
                m.key = v;
                Config.save();
                String clash = Modules.keyConflict(v, m);
                if (clash != null) Toasts.push(Icons.INFO, "Key also used", Rows.KeyBind.keyName(v) + " also triggers " + clash, false);
            }));
            rows.add(new Rows.Button("Reset", "Back to its default settings", Icons.ARROW_LEFT, () -> {
                m.opts.clear();
                if (m instanceof HudModule h) h.resetStyle();
                Config.save();
                minecraft.execute(() -> {
                    if (selected == m) select(m, false);
                });
            }));
        }
        detail.setRows(rows);
        if (sound) click(1.1f);
    }

    /** Opens the menu straight on a module's live preview (dev scenario, and any future shortcut). */
    public void openLive(Module m) {
        selected = m;
        if (canLive(m)) setLive(true);
        select(m, false);
    }

    /** Module in live preview right now, or null (read by the hand renderer for demo items). */
    public Module liveModule() {
        return live ? selected : null;
    }

    /** Visual modules seen in a world, when the menu is a screen (the in-world panel already shows the game). */
    private boolean canLive(Module m) {
        return inWorld() && !Settings.worldMenu && m.category == gg.aurora.module.Category.VISUALS;
    }

    void setLive(boolean on) {
        setLive(on, true);
    }

    /** wake: turn the module on if it is off (the explicit button); opening a module just shows it as it is. */
    void setLive(boolean on, boolean wake) {
        if (on == live) return;
        live = on;
        liveDrag = false;
        if (on && wake && selected != null && !selected.enabled) {
            selected.toggle(); // nothing to look at while it is off
            Config.save();
        }
        // the menu hides the HUD and hand; live preview needs them as the player has them
        if (savedHideGui != null) minecraft.options.hideGui = on ? savedHideGui : true;
    }

    private void showSection(int i) {
        section = lastSection = i;
        settingsPanel.setRows(sections.get(i).rows());
        contentShownAt = System.nanoTime();
    }

    private void showTab(Tab t) {
        tab = lastTab = t;
        query = "";
        modulesView.gridScroll = modulesView.gridTarget = 0;
        contentShownAt = System.nanoTime();
        if (selected != null && pillar(selected) != t) select(null, false);
    }

    // ===================================================================== animation

    /** Outil de dev : progression figée pour les captures (-1 = normal). */
    public static float devProgress = -1;

    /** 0 → 1 à l'ouverture, 1 → 0 à la fermeture. */
    private float progress() {
        if (devProgress >= 0) return devProgress;
        if (WorldPanel.hosted == this) return closing ? 0 : 1; // dans le monde : pas d'arrivée à l'écran
        if (!Settings.anim()) return closing ? 0 : 1;
        float f = Settings.animFactor();
        if (closing) return Math.max(0, 1 - (System.nanoTime() - closeAt) / (0.15e9f / f));
        return Math.min(1, (System.nanoTime() - openedAt) / ((cinema() ? 0.42e9f : 0.26e9f) / f));
    }

    /** Arrivée 3D en perspective seulement en style « Cinema » ; sinon fondu, légère montée et mise à l'échelle. */
    private static boolean cinema() {
        return Settings.menuAnim == 3;
    }

    /** Sens de l'entrée du contenu : 1 = il monte (élément plus bas choisi), -1 = il descend. */
    float contentDir = 1;

    /** Entrée du contenu après un changement de vue : fondu + 6 unités de montée, 180 ms. */
    float contentIn() {
        if (!Settings.anim()) return 1;
        return Draw.easeOutCubic((System.nanoTime() - contentShownAt) / (0.18e9f / Settings.animFactor()));
    }

    // ===================================================================== rendu

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // pas de flou : le monde reste visible derrière le panneau, légèrement assombri
        if (WorldPanel.rendering || live) return; // panneau dans le monde, aperçu en direct : fond transparent
        // hors monde rien n'est dessiné derrière : sans aplat, le framebuffer non vidé transparaît (fond rouge vif)
        if (!inWorld()) g.fill(0, 0, Math.round(width * zoom) + 1, Math.round(height * zoom) + 1, 0xFF000000 | Theme.BG);
        float p = progress();
        // pendant l'arrivée en 3D, c'est le shader qui assombrit (sinon le fond serait inégal)
        if (cinema() && p < 1 && gg.aurora.render.Panel3D.available()) return;
        // en jeu, voile léger : la vue du joueur reste lisible derrière le panneau
        g.fill(0, 0, Math.round(width * zoom) + 1, Math.round(height * zoom) + 1, Draw.withAlpha(0x0A0A0A, (inWorld() ? 0.12f : 0.45f) * Draw.easeOutCubic(p)));
    }

    /** Ouvert en partie : panneau translucide, on voit le monde à travers. */
    private boolean inWorld() {
        return minecraft != null && minecraft.level != null;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        g.pose().pushMatrix();
        g.pose().scale(zoom, zoom);
        renderZoomed(g, Math.round(mx / zoom), Math.round(my / zoom), partialTick);
        g.pose().popMatrix();
    }

    private void renderZoomed(GuiGraphics g, int mx, int my, float partialTick) {
        long nowNs = System.nanoTime();
        frameDt = Math.min(0.1f, (nowNs - lastFrame) / 1e9f);
        lastFrame = nowNs;
        float p = progress();
        if (closing && p <= 0) {
            gg.aurora.render.Panel3D.clear();
            minecraft.setScreen(back);
            return;
        }
        pointer = false;
        if (live && selected != null) {
            modulesView.drawLive(g, mx, my);
            return;
        }
        pw = Math.min(600, width - 24);
        ph = Math.min(340, height - 24);
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        sideX = px + 8;
        sideW = 104;
        cx = sideX + sideW + 10;
        cw = px + pw - 8 - cx;

        // 3D : tant que l'animation tourne, le panneau dessiné à plat est reprojeté en perspective
        float scale = (float) minecraft.getWindow().getGuiScale() * zoom;
        boolean flat = !cinema() || !gg.aurora.render.Panel3D.available();
        if (!flat && p < 1 && !WorldPanel.rendering) gg.aurora.render.Panel3D.set(px * scale, py * scale, pw * scale, ph * scale, 10 * scale, p, closing);
        else if (!WorldPanel.rendering) gg.aurora.render.Panel3D.clear();

        // arrivée à plat : fondu, montée de 10 unités, échelle 0,965 → 1 (ease-out) ; fermeture plus courte, sans montée
        float e = closing ? Draw.easeInOut(p) : 1 - (float) Math.pow(1 - p, 4);
        float a = flat && !WorldPanel.rendering ? Draw.clamp01(e * 1.15f) : 1;
        boolean posed = flat && !WorldPanel.rendering && p < 1;
        if (posed) {
            float sc = (closing ? 0.98f : 0.965f) + (1 - (closing ? 0.98f : 0.965f)) * e;
            float lift = closing ? 0 : (1 - e) * 10;
            g.pose().pushMatrix();
            g.pose().translate(width / 2f, height / 2f + lift);
            g.pose().scale(sc, sc);
            g.pose().translate(-width / 2f, -height / 2f);
        }
        menuAlpha = a;
        // dans le monde, la dalle 3D sert de fond : on ne dessine que le contenu (il garde son relief)
        if (!WorldPanel.rendering) {
            boolean see = inWorld();
            if (p >= 1 || flat) Draw.glow(g, px, py + 10, pw, ph, 24, Draw.withAlpha(0x000000, (see ? 0.3f : 0.6f) * a));
            // surface pleine (DA Paranoia) : en jeu, à peine translucide, le texte garde son contraste sur un monde clair
            Draw.rrect(g, px, py, pw, ph, 10, Draw.withAlpha(Theme.PANEL, (see ? 0.92f : 0.98f) * a));
        }
        Draw.ring(g, px, py, pw, ph, 10, Draw.withAlpha(0xFFFFFF, (inWorld() ? 0.16f : 0.10f) * a));
        drawHeader(g, mx, my, a);
        drawSidebar(g, mx, my, a);
        if (page != null) drawPage(g, mx, my, a);
        else if (settingsView) drawSettings(g, mx, my, a);
        else modulesView.drawModules(g, mx, my, a);
        drawFooter(g, a);
        if (presetOpen) drawPresets(g, mx, my, a);
        if (posed) g.pose().popMatrix();
    }

    /** Opacité globale du panneau pendant l'arrivée (les pages intégrées s'en servent). */
    private float menuAlpha = 1;

    Spring hv(Object key, boolean on) {
        Spring s = hover.computeIfAbsent(key, k -> Motion.hover(0));
        s.update(frameDt, on ? 1 : 0);
        return s;
    }

    private float presetX, presetY, presetW = 72;

    private void drawHeader(GuiGraphics g, int mx, int my, float a) {
        float hx = px + 14, hy = py + 8;
        // marque de la DA Paranoia : emblème fantôme + mot-symbole en Space Grotesk
        Draw.image(g, EMBLEM, hx, hy, 14, 14, 256, 256, 0, 0, 256, 256, Draw.withAlpha(0xFFFFFF, a));
        Draw.text(g, Draw.title("PARANOIA"), hx + 18, hy + 3.5f + 15.5f * 0.32f, 0.32f, Draw.withAlpha(Theme.TEXT, a));
        // fermer
        float bx = px + pw - 23, by = py + 7;
        boolean ch = inside(mx, my, bx, by, 15, 14);
        pointer |= ch;
        float e = hv("close", ch).value;
        Draw.rrect(g, bx, by, 15, 14, 7, Draw.withAlpha(Draw.lerpColor(0x272727, 0xFFFFFF, e), a));
        Draw.centered(g, "×", bx + 7.5f, by + 2.6f, 1.05f, Draw.withAlpha(Draw.lerpColor(0xFFFFFF, 0x000000, e), a));
        // préréglage de performance : étiquette + bouton secondaire
        presetX = bx - presetW - 8;
        presetY = by;
        boolean ph1 = inside(mx, my, presetX, presetY, presetW, 14);
        pointer |= ph1;
        float pe = hv("preset", ph1 || presetOpen).value;
        Draw.text(g, "Preset", presetX - 5 - Draw.width("Preset", 0.72f), presetY + 3.6f, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        Draw.rrect(g, presetX, presetY, presetW, 14, 7, Draw.withAlpha(Draw.lerpColor(0x272727, 0x333333, pe), a));
        Draw.ring(g, presetX, presetY, presetW, 14, 7, Draw.withAlpha(0xFFFFFF, (0.14f + 0.16f * pe) * a));
        Draw.icon(g, Icons.BOLT, presetX + 8, presetY + 7, 7, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, PRESETS[currentPreset()], presetX + 14, presetY + 3.5f, 0.8f, Draw.withAlpha(Theme.TEXT, a));
        Draw.icon(g, Icons.CARET_DOWN, presetX + presetW - 7, presetY + 7.3f, 6, Draw.withAlpha(Theme.TEXT_DIM, a));
    }

    private static int currentPreset() {
        if (Boost.active) return 2;
        return Settings.cosmeticQuality == 0 ? 0 : 1;
    }

    private void applyPreset(int i) {
        if (i == 2) {
            if (!Boost.active) Boost.toggle();
            Settings.cosmeticQuality = 2;
        } else {
            if (Boost.active) Boost.toggle();
            Settings.cosmeticQuality = i == 0 ? 0 : 1;
        }
        Config.save();
        Toasts.push(Icons.BOLT, "Preset " + PRESETS[i], i == 2 ? "Boost + light cosmetics" : i == 0 ? "Maximum quality" : "Quality / FPS balance", false);
    }

    private void drawPresets(GuiGraphics g, int mx, int my, float a) {
        float x = presetX - 30, y = presetY + 17, w = presetW + 30, h = 3 * 18 + 6;
        Draw.glow(g, x, y + 3, w, h, 10, Draw.withAlpha(0x000000, 0.5f * a));
        Draw.rrect(g, x, y, w, h, 6, Draw.withAlpha(Theme.ROW, 0.98f * a));
        String[] sub = {"All maxed", "Default", "Boost + light"};
        for (int i = 0; i < 3; i++) {
            float ry = y + 3 + i * 18;
            boolean h1 = inside(mx, my, x + 3, ry, w - 6, 17);
            pointer |= h1;
            boolean cur = currentPreset() == i;
            if (h1 || cur) Draw.rrect(g, x + 3, ry, w - 6, 17, 4, Draw.withAlpha(Theme.ROW_HOVER, (cur ? 1f : 0.7f) * a));
            if (cur) Draw.icon(g, Icons.CHECK, x + w - 10, ry + 8.5f, 7, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, PRESETS[i], x + 11, ry + 2.5f, 0.85f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, sub[i], x + 11, ry + 10.3f, 0.62f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
    }

    // ---------------------------------------------------------------- barre latérale

    /** Entrées de la barre latérale : l'étiquette, l'icône, et ce qu'un clic fait. */
    private record SideItem(String label, String icon, boolean active, Runnable action) {}

    private List<SideItem> sideItems() {
        List<SideItem> out = new ArrayList<>();
        if (settingsView) {
            out.add(new SideItem("Modules", Icons.ARROW_LEFT, false, () -> {
                settingsView = false;
                SettingsSections.closed();
                contentShownAt = System.nanoTime();
            }));
            out.add(null); // séparateur
            for (int i = 0; i < sections.size(); i++) {
                int idx = i;
                SettingsSections.Section s = sections.get(i);
                out.add(new SideItem(s.name(), s.icon(), section == i, () -> showSection(idx)));
            }
            return out;
        }
        for (Tab t : Tab.values()) {
            if (t == Tab.GARDE_ROBE) out.add(null);
            Runnable r = switch (t) {
                case GARDE_ROBE, AMIS, PICTURES, MODS, PROFIL -> () -> openFull(t);
                case REGLAGES -> () -> {
                    closePage();
                    settingsView = true;
                    contentShownAt = System.nanoTime();
                    settingsPanel.setRows(sections.get(section).rows());
                };
                default -> () -> {
                    closePage();
                    showTab(t);
                };
            };
            boolean active = page != null ? pageTab == t : t.modules() && t == tab && query.isEmpty();
            out.add(new SideItem(t.label, t.icon, active, r));
        }
        return out;
    }

    /** Pas de la barre latérale : taille normale, resserrée quand la fenêtre est basse (Settings reste visible). */
    private float sideRow = SIDE_ROW_MAX, sideGap = 2, sideSep = 7;

    private void fitSidebar(List<SideItem> items) {
        int n = 0, seps = 0;
        for (SideItem it : items) if (it == null) seps++; else n++;
        float avail = ph - HEADER - 6 - FOOTER - 4;
        sideRow = SIDE_ROW_MAX;
        sideGap = 2;
        sideSep = 7;
        if (n * (sideRow + sideGap) + seps * sideSep <= avail || n == 0) return;
        sideSep = 5;
        sideGap = 1;
        sideRow = Math.max(12, (avail - seps * sideSep) / n - sideGap);
    }

    private float sideItemY(int index, List<SideItem> items) {
        float y = py + HEADER + 6;
        for (int i = 0; i < index; i++) y += items.get(i) == null ? sideSep : sideRow + sideGap;
        return y;
    }

    private void drawSidebar(GuiGraphics g, int mx, int my, float a) {
        List<SideItem> items = sideItems();
        fitSidebar(items);
        int active = -1;
        for (int i = 0; i < items.size(); i++) if (items.get(i) != null && items.get(i).active()) active = i;
        if (active >= 0) {
            float ty = sideItemY(active, items);
            if (sideY.value == 0 && sideY.target == 0) sideY.set(ty);
            sideY.update(frameDt, ty);
            // sélection : une surface montée qui glisse vers le nouvel élément (pas de liseré)
            Draw.rrect(g, sideX, sideY.value, sideW, sideRow, 6, Draw.withAlpha(Theme.ROW_HOVER, 0.95f * a));
        }
        for (int i = 0; i < items.size(); i++) {
            SideItem it = items.get(i);
            float y = sideItemY(i, items);
            if (it == null) {
                Draw.rrect(g, sideX + 8, y + sideSep / 2 - 0.5f, sideW - 16, 0.8f, 0.4f, Draw.withAlpha(0xFFFFFF, 0.07f * a));
                continue;
            }
            boolean h1 = inside(mx, my, sideX, y, sideW, sideRow);
            pointer |= h1 && !it.active();
            float e = hv("side" + it.label(), h1 && !it.active()).value;
            if (e > 0.01f) Draw.rrect(g, sideX, y, sideW, sideRow, 5, Draw.withAlpha(Theme.ROW, 0.9f * e * a));
            int col = it.active() ? Theme.TEXT : Draw.lerpColor(Theme.TEXT_DIM, Theme.TEXT, 0.6f * e);
            Draw.icon(g, it.icon(), sideX + 13, y + sideRow / 2, 8, Draw.withAlpha(col, a));
            Draw.text(g, it.label(), sideX + 23, y + (sideRow - 7.4f) / 2, 0.85f, Draw.withAlpha(col, a));
        }
    }

    // ---------------------------------------------------------------- vue réglages

    /** Category from the sidebar: its own full-size window, Back returns to this menu (setScreen also goes through the in-world panel). */
    private void openFull(Tab t) {
        minecraft.setScreen(switch (t) {
            case GARDE_ROBE -> new WardrobeScreen(this);
            case AMIS -> new FriendsScreen(this);
            case MODS -> new ModsScreen(this);
            case PROFIL -> new ProfileScreen(this);
            default -> new PicturesScreen(this);
        });
    }

    private void openPage(Tab t) {
        if (page != null && pageTab == t) return;
        closePage();
        settingsView = false;
        select(null, false);
        page = switch (t) {
            case GARDE_ROBE -> new WardrobeScreen(this);
            case AMIS -> new FriendsScreen(this);
            case MODS -> new ModsScreen(this);
            case PROFIL -> new ProfileScreen(this);
            default -> new PicturesScreen(this);
        };
        page.embed(this, minecraft, width, height);
        pageTab = t;
        contentShownAt = System.nanoTime();
    }

    private void closePage() {
        if (page == null) return;
        page.leaveEmbedded();
        page = null;
        pageTab = null;
        contentShownAt = System.nanoTime();
    }

    /** Page intégrée : elle occupe la zone de contenu, sans en-tête ni fond propres. */
    private void drawPage(GuiGraphics g, int mx, int my, float a) {
        float y = modulesView.toolbarY() - 4;
        gridY = y;
        gridH = py + ph - FOOTER - 2 - y;
        float in = contentIn();
        page.layout(cx - 6, y + (1 - in) * 8 * contentDir, cw + 12, gridH);
        page.renderEmbedded(g, mx, my, frameDt, a * in);
        pointer |= page.pointerWanted();
    }

    private void drawSettings(GuiGraphics g, int mx, int my, float a) {
        float y = modulesView.toolbarY();
        SettingsSections.Section s = sections.get(section);
        float in = contentIn();
        float ca = a * in, lift = (1 - in) * 8 * contentDir;
        // titre de page en Space Grotesk, comme les cartes du profil
        Draw.text(g, Draw.title(s.name()), cx + 1, y + 1 + 15.5f * 0.42f + lift, 0.42f, Draw.withAlpha(Theme.TEXT, ca));
        gridY = y + 20;
        gridH = py + ph - FOOTER - 4 - gridY;
        settingsPanel.render(g, cx - 6, gridY, cw + 12, gridH, mx, my, a);
    }

    private void drawFooter(GuiGraphics g, float a) {
        float fy = py + ph - FOOTER + 2;
        String left = page != null ? pageTab.label : settingsView ? "Settings  ·  " + sections.get(section).name() : modulesView.gridCount + " modules  ·  " + modulesView.gridOn + " enabled";
        Draw.text(g, left, cx, fy, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        String right = "RShift closes";
        Draw.text(g, right, px + pw - 10 - Draw.width(right, 0.68f), fy, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    /** Rectangle du panneau (unités GUI), pour le menu dans le monde. */
    public float[] panelRect() {
        float w = Math.min(600, width - 24), h = Math.min(340, height - 24);
        return new float[]{((width - w) / 2 - 2) * zoom, ((height - h) / 2 - 2) * zoom, (w + 4) * zoom, (h + 4) * zoom};
    }

    /** Le panneau attend du texte (recherche, champ de réglage) : le menu dans le monde ouvre la saisie. */
    public boolean wantsKeyboard() {
        return searchFocus || detail.focused() != null || settingsPanel.focused() != null || (page != null && page.typing());
    }

    public void endTyping() {
        searchFocus = false;
    }

    /** Outils de dev (captures automatiques). */
    public void debugSelect(String id) {
        Module m = Modules.byId(id);
        if (m != null) {
            settingsView = false;
            tab = lastTab = pillar(m);
            select(m, false);
        }
    }

    public void debugTab(int i) {
        Tab t = Tab.values()[i];
        if (t == Tab.GARDE_ROBE || t == Tab.AMIS || t == Tab.PICTURES || t == Tab.MODS || t == Tab.PROFIL) {
            openPage(t);
            return;
        }
        closePage();
        settingsView = false;
        tab = lastTab = t;
        select(null, false);
    }

    /** Page intégrée courante (outils de dev). */
    public SubScreen page() {
        return page;
    }

    public void debugSettings(int sectionIndex) {
        if (sections == null) sections = SettingsSections.build(this);
        settingsView = true;
        showSection(sectionIndex);
    }

    public void debugFilter(int i) {
        filter = i;
    }

    // ===================================================================== entrées

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (closing) return true;
        event = unzoom(event);
        double mx = event.x(), my = event.y();
        if (event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick);
        if (live && selected != null) return modulesView.liveClick(mx, my);
        if (presetOpen) {
            float x = presetX - 30, y = presetY + 17, w = presetW + 30;
            for (int i = 0; i < 3; i++) {
                if (inside(mx, my, x + 3, y + 3 + i * 18, w - 6, 17)) {
                    click(1.2f);
                    applyPreset(i);
                }
            }
            presetOpen = false;
            return true;
        }
        if (!inside(mx, my, px, py, pw, ph)) {
            onClose();
            return true;
        }
        if (inside(mx, my, px + pw - 23, py + 7, 15, 14)) {
            click(0.9f);
            onClose();
            return true;
        }
        if (inside(mx, my, presetX, presetY, presetW, 14)) {
            click(1f);
            presetOpen = true;
            return true;
        }
        // barre latérale
        List<SideItem> items = sideItems();
        int was = -1;
        for (int i = 0; i < items.size(); i++) if (items.get(i) != null && items.get(i).active()) was = i;
        for (int i = 0; i < items.size(); i++) {
            SideItem it = items.get(i);
            if (it == null || !inside(mx, my, sideX, sideItemY(i, items), sideW, sideRow)) continue;
            if (!it.active()) {
                click(1.05f);
                contentDir = was < 0 || i > was ? 1 : -1;
                it.action().run();
            }
            return true;
        }
        if (page != null) {
            page.clickEmbedded(mx, my);
            return true;
        }
        if (settingsView) {
            settingsPanel.click(mx, my);
            return true;
        }
        float y = modulesView.toolbarY();
        int fi = filters.hit(mx, my);
        if (fi >= 0) {
            if (fi != filter) {
                click(1f);
                filter = fi;
                modulesView.gridTarget = 0;
                contentShownAt = System.nanoTime();
            }
            return true;
        }
        float actionW = tab == Tab.HUD && query.isEmpty() ? 64 : 0;
        if (actionW > 0 && inside(mx, my, cx + cw - 58, y, 58, 14)) {
            click(1.1f);
            minecraft.setScreen(new HudEditScreen(this));
            return true;
        }
        float fx = cx + filters.width(FILTERS, 0.75f) + 6, sw = Math.max(60, cx + cw - actionW - fx);
        if (inside(mx, my, fx, y, sw, 14)) {
            if (!query.isEmpty() && mx >= fx + sw - 13) {
                query = "";
                searchFocus = false;
                contentShownAt = System.nanoTime();
            } else {
                searchFocus = true;
                if (selected != null) select(null, false); // la page cache la grille : chercher la referme
            }
            return true;
        }
        searchFocus = false;
        // tiroir
        float d = Draw.clamp01(drawer.value);
        if (selected != null && d > 0.5f && inside(mx, my, drawerX, gridY - 1, drawerW, gridH + 1)) {
            float x = drawerX, w = drawerW, dy = gridY - 1;
            if (inside(mx, my, x + w - 17, dy + 4, 13, 13)) {
                click(0.9f);
                select(null, false);
                return true;
            }
            if (inside(mx, my, x + w - 45, dy + 3, 26, 16)) {
                selected.toggle();
                click(selected.enabled ? 1.25f : 0.85f);
                Config.save();
                return true;
            }
            if (inside(mx, my, x + w - 60, dy + 3, 14, 16)) {
                boolean on = !favorites().contains(selected.id);
                setFavorite(selected.id, on);
                click(on ? 1.4f : 0.8f);
                return true;
            }
            detail.click(mx, my);
            return true;
        }
        // grille
        if (inside(mx, my, cx, gridY, modulesView.gridW, gridH)) {
            if (modulesView.perfY >= 0 && !gg.aurora.Bench.running() && inside(mx, my, modulesView.benchX, modulesView.benchY, modulesView.benchW, 16)) {
                click(1.1f);
                onClose();
                gg.aurora.Bench.start(20);
                return true;
            }
            for (ModulesView.Cell c : modulesView.cells) {
                if (c.m == null || !inside(mx, my, c.x, c.y - modulesView.gridScroll, c.w, CARD_H)) continue;
                Module m = c.m;
                if (mx >= c.x + c.w - 27) {
                    m.toggle();
                    click(m.enabled ? 1.25f : 0.85f);
                    Config.save();
                } else if (mx >= c.x + c.w - 38) {
                    boolean on = !favorites().contains(m.id);
                    setFavorite(m.id, on);
                    click(on ? 1.4f : 0.8f);
                } else if (m == gg.aurora.module.VisualModules.CROSSHAIR) {
                    // the crosshair has its own full editor instead of the settings drawer
                    click(1.1f);
                    minecraft.setScreen(new CrosshairScreen(minecraft.screen));
                } else {
                    select(m == selected ? null : m, true);
                    // visual modules open on their live preview; the module stays as it was (on or off)
                    if (selected == m && canLive(m)) {
                        setLive(true, false);
                        select(m, false);
                    }
                }
                break;
            }
            return true;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        mx /= zoom;
        my /= zoom;
        if (live) return detail.scroll(mx, my, sy) || true;
        if (page != null) return page.mouseScrolled(mx, my, sx, sy);
        if (settingsView) {
            settingsPanel.scroll(mx, my, sy);
            return true;
        }
        if (selected != null && detail.scroll(mx, my, sy)) return true;
        if (inside(mx, my, cx, gridY, modulesView.gridW, gridH)) {
            modulesView.gridTarget -= (float) sy * 30;
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        event = unzoom(event);
        dx /= zoom;
        dy /= zoom;
        if (live && liveDrag) {
            if (minecraft.player != null) {
                double px = zoom * minecraft.getWindow().getGuiScale();
                minecraft.player.turn(dx * px, dy * px);
            }
            return true;
        }
        if (page != null) return page.mouseDragged(event, dx, dy);
        if (settingsPanel.drag(event.x(), event.y()) || detail.drag(event.x(), event.y())) return true;
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        event = unzoom(event);
        liveDrag = false;
        if (page != null) return page.mouseReleased(event);
        if (settingsPanel.release() | detail.release()) return true;
        return super.mouseReleased(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (page != null) return page.charTyped(event);
        if (settingsView) {
            if (event.isAllowedChatCharacter() && settingsPanel.charTyped(event.codepointAsString())) return true;
            return super.charTyped(event);
        }
        if (detail.charTyped(event.codepointAsString())) return true;
        if (live) return true;
        if (event.isAllowedChatCharacter() && query.length() < 32 && (searchFocus || !Character.isWhitespace(event.codepoint()))) {
            // taper n'importe où lance la recherche
            searchFocus = true;
            query += event.codepointAsString();
            modulesView.gridTarget = 0;
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (page != null) {
            boolean esc = key == GLFW.GLFW_KEY_ESCAPE;
            if (esc && page.consumesEscape()) {
                page.keyPressed(event);
                return true;
            }
            // RShift ferme toujours le menu ; Échap sans champ actif revient aux modules
            if (!esc && key != GLFW.GLFW_KEY_RIGHT_SHIFT && page.keyPressed(event)) return true;
        }
        if (settingsView && (settingsPanel.focused() != null || Rows.KeyBind.listening != null) && settingsPanel.keyPressed(key, event.modifiers())) return true;
        if (!settingsView && detail.keyPressed(key, event.modifiers())) return true;
        if (key == GLFW.GLFW_KEY_ESCAPE && live) {
            Module m = selected;
            setLive(false);
            select(m, false);
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            // Échap remonte d'un niveau : menu de preset, recherche, tiroir, vue réglages, puis ferme
            if (presetOpen) presetOpen = false;
            else if (!query.isEmpty() || searchFocus) {
                query = "";
                searchFocus = false;
                contentShownAt = System.nanoTime();
            } else if (page != null) closePage();
            else if (selected != null && !settingsView) select(null, false);
            else if (settingsView) {
                settingsView = false;
                SettingsSections.closed();
                contentShownAt = System.nanoTime();
            } else onClose();
            return true;
        }
        if (!settingsView && key == GLFW.GLFW_KEY_BACKSPACE && !query.isEmpty()) {
            boolean ctrl = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
            query = ctrl ? "" : query.substring(0, query.length() - 1);
            modulesView.gridTarget = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT_SHIFT) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        if (closing) return;
        Config.save();
        SettingsSections.closed();
        if (live) { // straight back to the game: the panel animation would flash the full menu
            live = false;
            gg.aurora.render.Panel3D.clear();
            minecraft.setScreen(back);
            return;
        }
        if (!Settings.anim()) {
            gg.aurora.render.Panel3D.clear();
            minecraft.setScreen(back);
            return;
        }
        closing = true;
        closeAt = System.nanoTime();
    }

    @Override
    public void removed() {
        if (page != null) page.leaveEmbedded(); // la page reste pour le retour depuis un sous-écran (Mini skin)
        gg.aurora.render.Panel3D.clear();
        // on remet le HUD en quittant (jeu, sous-pages, éditeur de HUD) ; il repart masqué au retour
        if (savedHideGui != null) {
            minecraft.options.hideGui = savedHideGui;
            savedHideGui = null;
        }
        Config.save();
    }

    void click(float pitch) {
        Sfx.click(pitch);
    }

    static boolean inside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
