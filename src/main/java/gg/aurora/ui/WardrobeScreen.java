package gg.aurora.ui;

import gg.aurora.Capes;
import gg.aurora.Shop;
import gg.aurora.cosmetic.Cosmetics;
import gg.aurora.Config;
import gg.aurora.Settings;
import gg.aurora.nametag.NameStyler;
import gg.aurora.nametag.NametagStyle;
import gg.aurora.nametag.NametagSync;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.EntityType;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Wardrobe, three columns: categories on the left, the item grid in the middle (header with count, search
 * and import, section rule, 4 square cards per row), a large 3D preview on the right with previous / next
 * around the worn item.
 */
public class WardrobeScreen extends SubScreen {
    private static final String[][] CATEGORIES = {
            {"Capes", Icons.CAPE}, {"Nametag", Icons.SPARKLES}, {"Wings", Icons.WAND},
            {"Auras", Icons.GEM}, {"Head", Icons.SUN}, {"Back", Icons.SWORD}, {"Pets", Icons.HEART}, {"Shields", Icons.SHIELD}};
    /** Cosmetic type per category (null = capes / nametag) and its singular label. */
    private static final Cosmetics.Type[] TYPES = {null, null, Cosmetics.Type.WINGS, Cosmetics.Type.AURA, Cosmetics.Type.HALO,
            Cosmetics.Type.BACK, Cosmetics.Type.PET, Cosmetics.Type.SHIELD};
    private static final String[] LABELS = {"Cape", "Cape", "Wings", "Aura", "Head", "Back", "Pet", "Shield"};
    private static final String[] MODE_SHORT = {"Fixed", "Scroll", "Pulse", "Wave"};
    /** Pages below the categories (tab 1 and 2). */
    private static final String[][] EXTRA = {{"Store", Icons.BAG}, {"Rewards", Icons.GIFT}};
    /** Column header height, outer padding, gap between columns. */
    private static final float HH = 22, PAD = 6, GAP = 6;

    private int category;
    private float catTop, catX, catW, catRow = 21;
    private final float[] profileCard = new float[4], backRect = new float[4];
    private final float[][] extraRects = new float[2][4];

    // éditeur de nametag
    private final ColorPicker picker = new ColorPicker();
    private int stop;
    private final RowPanel nameRows;
    private final List<float[]> presetRects = new ArrayList<>();
    private final List<float[]> chipRects = new ArrayList<>();
    private float addX = -1, addY, delX = -1, delY;
    private final Spring stopSlide = Motion.slide(0);

    private int tab;
    private long tabShownAt = System.nanoTime();

    private final Spring yaw = new Spring(152, 90, 0.9f);
    private final Spring zoom = new Spring(1, 160, 0.9f);
    /** Framing: height looked at (blocks), where it sits in the panel (0..1, -1 = feet on the floor line), camera pitch, side shift. */
    private final Spring focusH = new Spring(0, 120, 1f), focusF = new Spring(-1, 120, 1f), pitch = new Spring(8, 120, 1f),
            shift = new Spring(0, 120, 1f);
    private boolean draggingPreview;
    private final Spring scroll = new Spring(0, 260, 1f);
    private float scrollTarget;
    private String query = "";
    private boolean searchFocused;
    /** Hex code being typed for the selected nametag color, or null. */
    private String hexDraft;
    private final float[] hexRect = new float[4];
    private final Spring searchOpen = Motion.slide(0);
    private final Spring catSlide = Motion.slide(0);

    private final Map<String, Spring> cardHover = new HashMap<>();
    private final Map<String, Spring> cardPick = new HashMap<>();
    private final Map<String, Spring> rowHover = new HashMap<>();

    // zones (calculées au rendu)
    private float px, py, pw, ph;       // aperçu (zone du joueur)
    private float gx, gy, gw, gh;       // grille
    private float sbx, sby, sbw;        // recherche
    private final List<float[]> cardRects = new ArrayList<>();
    private static final String[] FILTERS = {"All", "Paranoia", "Official", "Mine"};
    private static final String[] WEAR = {"Cape", "Elytra"};
    /** Preview header: view buttons (Cape, Elytra or reset), previous, next. */
    private final float[][] viewRects = new float[2][4];
    private final float[] prevRect = new float[4], nextRect = new float[4], importRect = new float[4];
    private int filter;
    private final Spring filterSlide = Motion.slide(0);
    private final List<float[]> filterRects = new ArrayList<>();
    private final List<String> cardIds = new ArrayList<>();
    /** Buttons on imported cape cards: {x, y, w, h}, and "crop:" or "del:" + cape id. */
    private final List<float[]> capeActRects = new ArrayList<>();
    private final List<String> capeActIds = new ArrayList<>();
    /** Imported cape whose bin was clicked once: a second click within 3 s deletes it. */
    private String confirmDelete;
    private long confirmAt;
    private float toastAt = -10;
    private String toast;

    public WardrobeScreen(net.minecraft.client.gui.screens.Screen parent) {
        super(parent, "Wardrobe");
        Capes.scanImported();
        gg.aurora.Shields.scan();
        nameRows = new RowPanel(() -> dt, new RowPanel.Callbacks() {
            public void pointer() {
                pointer = true;
            }

            public void sound(float pitch) {
                click(pitch);
            }

            public void changed() {
                styleChanged();
            }
        });
        nameRows.gap = 3;
        nameRows.setRows(List.of(
                new Rows.Choice("", MODE_SHORT, () -> NametagStyle.own().modeIndex(),
                        i -> Settings.nametagMode = NametagStyle.MODES[i]),
                new Rows.Slider("Speed", null, 0.1, 4.0, 0.1, () -> Settings.nametagSpeed, v -> Settings.nametagSpeed = (float) v,
                        v -> String.format(Locale.ROOT, "%.1fx", v)),
                new Rows.Toggle("Logo", null, () -> Settings.nametagLogo, v -> Settings.nametagLogo = v),
                new Rows.Toggle("On", null, () -> Settings.nametagEnabled, v -> Settings.nametagEnabled = v)));
        picker.setColor(colors()[0]);
    }

    @Override
    protected boolean ownChrome() {
        return true;
    }

    @Override
    protected float maxW() {
        return 580;
    }

    @Override
    protected float maxH() {
        return 330;
    }

    /** Type de cosmétique de la catégorie affichée (null = capes). */
    private Cosmetics.Type cosType() {
        return TYPES[category];
    }

    private String selectedId() {
        Cosmetics.Type t = cosType();
        if (t != null) return Cosmetics.selected(t);
        Capes.Cape worn = Capes.selected();
        return worn == null ? "" : worn.id();
    }

    private String itemName(String id) {
        Cosmetics.Type t = cosType();
        if (t == null) {
            Capes.Cape c = Capes.byId(id);
            return c == null ? null : c.name();
        }
        Cosmetics.Item i = Cosmetics.find(t, id);
        return i == null ? null : i.name();
    }

    private Capes.Rarity itemRarity(String id) {
        Cosmetics.Type t = cosType();
        if (t == null) {
            Capes.Cape c = Capes.byId(id);
            return c == null ? null : c.rarity();
        }
        Cosmetics.Item i = Cosmetics.find(t, id);
        return i == null ? null : i.rarity();
    }

    private String categoryLabel() {
        return LABELS[category];
    }

    private int[] colors() {
        return NametagStyle.parseColors(Settings.nametagColors);
    }

    private void setColors(int[] c) {
        Settings.nametagColors = NametagStyle.toCsv(c);
        styleChanged();
    }

    private void styleChanged() {
        Config.save();
        NametagSync.markDirty();
    }

    private void selectStop(int i) {
        int[] c = colors();
        stop = Math.max(0, Math.min(c.length - 1, i));
        picker.setColor(c[stop]);
    }

    /** Changement de catégorie : seule la grille se renouvelle (le reste ne bouge pas). */
    private long catShownAt = System.nanoTime() - 1_000_000_000L;

    public void debugCategory(int c) {
        category = c;
        catShownAt = System.nanoTime();
        scrollTarget = 0;
        yaw.target = restYaw();
        zoom.target = framing()[1];
        if (tab != 0) {
            tab = 0;
            tabShownAt = System.nanoTime();
        }
    }

    /** Items of the shown category after search and filter; "" is the « None » card. */
    private List<String> visibleIds() {
        List<String> ids = new ArrayList<>();
        boolean capes = cosType() == null;
        String q = query.toLowerCase(Locale.ROOT);
        if ((q.isEmpty() || "none".contains(q)) && !(capes && filter == 3)) ids.add("");
        if (capes) {
            for (Capes.Cape c : Capes.ALL) {
                if (filter == 1 && (c.official() || c.imported()) || filter == 2 && !c.official() || filter == 3 && !c.imported()) continue;
                if (c.name().toLowerCase(Locale.ROOT).contains(q)) ids.add(c.id());
            }
        } else {
            for (Cosmetics.Item c : cosType() == Cosmetics.Type.PET ? Cosmetics.petCards() : Cosmetics.of(cosType())) {
                if (c.name().toLowerCase(Locale.ROOT).contains(q)) ids.add(c.id());
            }
        }
        return ids;
    }

    private int totalCount() {
        return category == 0 ? Capes.ALL.size() : cosType() == Cosmetics.Type.PET ? Cosmetics.petCards().size() : Cosmetics.of(cosType()).size();
    }

    @Override
    protected void renderPage(GuiGraphics g, int mx, int my, float a) {
        float top = wy + PAD, bottom = wy + wh - PAD;
        float lx = wx + PAD, cx0 = lx + RAIL + GAP;
        float rw = Math.max(136, Math.min(200, ww * 0.34f));
        float rx = wx + ww - PAD - rw, cw = rx - GAP - cx0;
        // the open sidebar covers the grid: nothing under it reacts to the mouse
        boolean overSide = inside(mx, my, lx - PAD, top - PAD, railW() + PAD, bottom - top + 2 * PAD);
        int cmx = overSide ? -10000 : mx, cmy = overSide ? -10000 : my;
        if (tab == 0) Draw.rect(g, rx - GAP / 2f, top, 0.8f, bottom - top, Draw.withAlpha(0xFFFFFF, 0.08f * a));

        float t = (System.nanoTime() - tabShownAt) / 1e9f;
        float ca = a * (animated() ? Draw.easeOutCubic(t / 0.3f) : 1);
        float slide = animated() ? (1 - Draw.easeOutCubic(t / 0.35f)) * 8 : 0;
        if (tab == 0) {
            if (category == 1) {
                column(g, cx0, top + slide, cw, bottom - top, "Nametag", null, ca);
                column(g, rx, top + slide, rw, bottom - top, "Preview", null, ca);
                px = rx + 6;
                py = top + slide + HH + 4;
                pw = rw - 12;
                ph = bottom - py - 4;
                nametag(g, cmx, cmy, ca, t, top + slide + HH + 4, bottom, cx0, cw);
            } else {
                grid(g, cx0, top + slide, cw, bottom - top, cmx, cmy, ca, t);
                preview(g, rx, top + slide, rw, bottom - top, cmx, cmy, ca);
            }
        } else {
            float x = cx0, w = wx + ww - PAD - cx0;
            placeholder(g, x, top + slide, w, bottom - top, EXTRA[tab - 1][0],
                    tab == 1 ? "Shop capes are coming soon." : "Daily streaks and goals coming soon.", ca);
        }

        sidebar(g, lx, top, bottom - top, mx, my, a);

        if (toast != null && time() - toastAt < 1.8f) {
            float e = Draw.clamp01(Math.min((time() - toastAt) * 6, (1.8f - (time() - toastAt)) * 4));
            float w = Draw.width(toast, 0.95f) + 20;
            float x = wx + (ww - w) / 2, y = wy + wh - 26 + (1 - e) * 6;
            Draw.rect(g, x, y, w, 16, Draw.withAlpha(Theme.ROW_HOVER, 0.97f * e));
            Draw.text(g, toast, x + 10, y + 4.4f, 0.95f, Draw.withAlpha(Theme.TEXT, e));
        }
    }

    /** Column background with its header row (title, optional dim suffix) and the rule under it. */
    private void column(GuiGraphics g, float x, float y, float w, float h, String title, String suffix, float a) {
        if (title != null) {
            Draw.text(g, title, x + 8, y + 7.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
            if (suffix != null) Draw.text(g, suffix, x + 8 + Draw.width(title, 1f) + 4, y + 8, 0.9f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        }
        Draw.rect(g, x, y + HH, w, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
    }

    /** Smoothed hover of a sidebar row. */
    private float rowHv(String key, boolean on) {
        Spring s = rowHover.computeIfAbsent(key, k -> Motion.hover(0));
        s.update(dt, on ? 1 : 0);
        return Draw.clamp01(s.value);
    }

    // ===================================================================== colonne gauche

    /** Sidebar: an icon rail that slides open on hover, over the grid, to show the names. */
    private static final float RAIL = 26, RAIL_OPEN = 122;
    /** Row height and step of the sidebar, shrunk on short windows so everything fits. */
    private float rowH = 18, rowStep = 20;
    private final Spring railOpen = Motion.slide(0);
    private boolean debugRail;

    /** Captures: keeps the sidebar open without a mouse over it. */
    public void debugRail(boolean open) {
        debugRail = open;
    }

    /** Current width of the sidebar (rail, or open). */
    private float railW() {
        return RAIL + (RAIL_OPEN - RAIL) * Draw.clamp01(railOpen.value);
    }

    private void sidebar(GuiGraphics g, float x, float y, float h, int mx, int my, float a) {
        float w0 = railW();
        boolean over = inside(mx, my, x - PAD, y - PAD, w0 + PAD, h + 2 * PAD);
        railOpen.update(dt, debugRail || over && !draggingPreview ? 1 : 0);
        float open = Draw.clamp01(railOpen.value), w = railW();
        int rows = CATEGORIES.length + EXTRA.length + (embedded ? 0 : 1);
        rowStep = Math.max(13, Math.min(20, (h - 22 - 24) / rows));
        rowH = rowStep - 2;
        catX = x;
        catW = w;
        // open: the panel lies over the grid (raised: solid, hairline edge and a short shadow)
        if (open > 0.01f) {
            Draw.glow(g, x + w - 2, y, 8, h, 8, Draw.withAlpha(0x000000, 0.5f * open * a));
            Draw.rect(g, x - 2, y, w + 2, h, Draw.withAlpha(Theme.PANEL, a));
        }
        Draw.rect(g, x + w + GAP / 2f - 0.8f, y, 0.8f, h, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        g.enableScissor((int) x - 2, (int) y, (int) Math.ceil(x + w), (int) (y + h));
        float labelA = Draw.clamp01((open - 0.35f) / 0.65f) * a, ic = x + RAIL / 2;

        // back (when opened on its own) and title
        backRect[2] = 0;
        float listTop = y + 4;
        if (!embedded) {
            boolean hv = inside(mx, my, x, y + 2, w, rowH);
            float e = rowHv("back", hv);
            pointer |= hv;
            if (e > 0.01f) Draw.rrect(g, x + 2, y + 2, w - 4, rowH, 4, Draw.withAlpha(Theme.ROW, e * a));
            Draw.icon(g, Icons.ARROW_LEFT, ic - e, y + 2 + rowH / 2, 8, Draw.withAlpha(hv ? Theme.TEXT : Theme.TEXT_DIM, a));
            if (labelA > 0.01f) Draw.text(g, "Wardrobe", x + RAIL + 2, y + 2 + rowH / 2 - 4, 1f, Draw.withAlpha(Theme.TEXT, labelA));
            backRect[0] = x;
            backRect[1] = y + 2;
            backRect[2] = w;
            backRect[3] = rowH;
            listTop = y + 2 + rowH + 8;
            Draw.rect(g, x + 4, listTop - 5, w - 8, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        }
        catRow = rowStep;
        catTop = listTop;
        int accent = Theme.accent();
        if (tab == 0) {
            // active row: accent tint sliding between rows, the only accent of the sidebar
            catSlide.update(dt, category);
            Draw.rrect(g, x + 2, listTop + catSlide.value * catRow, w - 4, rowH, 4, Draw.withAlpha(accent, 0.22f * a));
        }
        for (int i = 0; i < CATEGORIES.length; i++) {
            float ry = listTop + i * catRow;
            boolean active = tab == 0 && i == category;
            boolean hv = inside(mx, my, x, ry, w, rowH);
            float e = rowHv("cat" + i, hv && !active);
            pointer |= hv && !active;
            sideRow(g, CATEGORIES[i][0], CATEGORIES[i][1], worn(i), active, e, ry, labelA, a);
        }
        float ey = listTop + CATEGORIES.length * catRow + 6;
        Draw.rect(g, x + 4, ey - 3.5f, w - 8, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        for (int i = 0; i < EXTRA.length; i++) {
            float ry = ey + 2 + i * catRow;
            boolean active = tab == i + 1;
            boolean hv = inside(mx, my, x, ry, w, rowH);
            float e = rowHv("extra" + i, hv && !active);
            if (active) Draw.rrect(g, x + 2, ry, w - 4, rowH, 4, Draw.withAlpha(accent, 0.22f * a));
            pointer |= hv && !active;
            sideRow(g, EXTRA[i][0], EXTRA[i][1], null, active, e, ry, labelA, a);
            extraRects[i][0] = x;
            extraRects[i][1] = ry;
            extraRects[i][2] = w;
            extraRects[i][3] = rowH;
        }

        // profile, at the bottom: face in the rail, name once open
        float profH = 20, profY = y + h - profH - 2;
        boolean ph = inside(mx, my, x, profY, w, profH);
        float pe = rowHv("profile", ph);
        pointer |= ph;
        if (pe > 0.01f) Draw.rrect(g, x + 2, profY, w - 4, profH, 4, Draw.withAlpha(Theme.ROW, pe * a));
        if (minecraft.player != null) PlayerFaceRenderer.draw(g, minecraft.player.getSkin(), (int) (ic - 5), (int) (profY + 5), 10);
        else Draw.icon(g, Icons.PERSON, ic, profY + profH / 2, 9, Draw.withAlpha(Theme.TEXT_DIM, a));
        if (labelA > 0.01f) {
            String name = minecraft.getUser().getName();
            float ns = Math.min(0.85f, (RAIL_OPEN - RAIL - 8) / Math.max(1, Draw.width(name, 1f)));
            Draw.text(g, name, x + RAIL + 2, profY + 6.5f, ns, Draw.withAlpha(ph ? Theme.TEXT : Theme.TEXT_DIM, labelA));
        }
        profileCard[0] = x;
        profileCard[1] = profY;
        profileCard[2] = w;
        profileCard[3] = profH;
        g.disableScissor();
    }

    /** Name of the item worn in category i (null = nothing or not a cosmetic slot). */
    private String worn(int i) {
        if (i == 1) return Settings.nametagEnabled ? "On" : null;
        Cosmetics.Type t = TYPES[i];
        if (t == null) {
            Capes.Cape c = Capes.selected();
            return c == null ? null : c.name();
        }
        Cosmetics.Item it = Cosmetics.find(t, Cosmetics.selected(t));
        return it == null ? null : it.name();
    }

    /** Sidebar entry: icon in the rail; once open, the label and, muted on the right, what is worn there. */
    private void sideRow(GuiGraphics g, String label, String icon, String value, boolean active, float hover, float y, float la, float a) {
        float x = catX, cy = y + rowH / 2;
        if (hover > 0.01f) Draw.rrect(g, x + 2, y, catW - 4, rowH, 4, Draw.withAlpha(Theme.ROW, hover * a));
        int col = active ? Theme.aurora() : Draw.lerpColor(Theme.TEXT_DIM, Theme.TEXT, hover);
        Draw.icon(g, icon, x + RAIL / 2, cy, 9, Draw.withAlpha(col, a));
        if (la <= 0.01f) return;
        float s = 0.88f, lx = x + RAIL + 2;
        Draw.text(g, label, lx, cy - 4 * s + 0.5f, s, Draw.withAlpha(active ? Theme.TEXT : Draw.lerpColor(Theme.TEXT_DIM, Theme.TEXT, hover), la));
        if (value != null) {
            float vs = 0.72f, room = RAIL_OPEN - RAIL - 10 - Draw.width(label, s) - 8;
            String v = value;
            if (Draw.width(v, vs) > room) {
                while (v.length() > 1 && Draw.width(v + "…", vs) > room) v = v.substring(0, v.length() - 1);
                v += "…";
            }
            if (room > 12) Draw.text(g, v, x + RAIL_OPEN - 8 - Draw.width(v, vs), cy - 4 * vs + 0.5f, vs, Draw.withAlpha(Theme.TEXT_MUTED, la));
        }
    }

    private void placeholder(GuiGraphics g, float x, float y, float w, float h, String title, String text, float a) {
        Draw.text(g, title, x + 8, y + 7.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.rect(g, x, y + HH, w, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        Draw.text(g, text, x + 8, y + HH + 10, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
    }

    // ===================================================================== grille

    private void grid(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a, float t) {
        boolean capes = cosType() == null;
        List<String> ids = visibleIds();
        int shown = ids.size() - (ids.contains("") ? 1 : 0);
        String title = CATEGORIES[category][0], count = shown + " / " + totalCount();
        if (capes && Shop.balanceText() != null) count += "  ·  " + Shop.balanceText();
        Draw.rect(g, x, y + HH, w, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));

        // header, from the right: Import (capes), search; title and count take what is left
        float right = x + w - 4, hy = y + 4, bh = 14;
        importRect[2] = 0;
        if (capes || cosType() == Cosmetics.Type.SHIELD) {
            float iw = Draw.width("Import", 0.8f) + 22;
            float ix = right - iw;
            boolean ih = inside(mx, my, ix, hy, iw, bh);
            float e = rowHv("import", ih);
            pointer |= ih;
            // DA: the page's main action is the white pill, the only rounded shape here
            Draw.rrect(g, ix, hy, iw, bh, bh / 2, Draw.withAlpha(Draw.lerpColor(0xFFFFFF, 0xDADADA, e), a));
            Draw.text(g, "Import", ix + 7, hy + 3.8f, 0.8f, Draw.withAlpha(0x000000, a));
            Draw.icon(g, Icons.DOWNLOAD, ix + iw - 9, hy + bh / 2, 7, Draw.withAlpha(0x000000, a));
            importRect[0] = ix;
            importRect[1] = hy;
            importRect[2] = iw;
            importRect[3] = bh;
            right = ix - 4;
        }
        float titleW = Draw.width(title, 1f) + 6 + Draw.width(count, 0.8f);
        float open = searchOpen.update(dt, searchFocused || !query.isEmpty() ? 1 : 0);
        float maxSearch = Math.max(50, Math.min(96, right - (x + 8 + titleW + 8)));
        sbw = bh + (maxSearch - bh) * Draw.clamp01(open);
        sbx = right - sbw;
        sby = hy;
        boolean sh = inside(mx, my, sbx, sby, sbw, bh);
        float se = rowHv("search", sh);
        pointer |= sh;
        if (open > 0.01f || se > 0.01f)
            Draw.rect(g, sbx, sby, sbw, bh, Draw.withAlpha(Theme.ROW, Math.max(open, se) * a));
        if (searchFocused) Draw.rect(g, sbx, sby + bh - 0.8f, sbw, 0.8f, Draw.withAlpha(Theme.TEXT, a));
        Draw.icon(g, Icons.SEARCH, sbx + bh / 2, sby + bh / 2, 7, Draw.withAlpha(searchFocused || sh ? Theme.TEXT : Theme.TEXT_DIM, a));
        if (sbw > bh + 12) {
            g.enableScissor((int) sbx, (int) sby, (int) (sbx + sbw - 3), (int) (sby + bh));
            boolean caret = searchFocused && (System.currentTimeMillis() / 530) % 2 == 0;
            float qa = Draw.clamp01((sbw - bh - 12) / 20f) * a;
            if (query.isEmpty()) Draw.text(g, "Search", sbx + bh + 1, sby + 3.8f, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, qa));
            else Draw.text(g, query, sbx + bh + 1, sby + 3.8f, 0.8f, Draw.withAlpha(Theme.TEXT, qa));
            if (caret) Draw.rect(g, sbx + bh + 1.5f + (query.isEmpty() ? 0 : Draw.width(query, 0.8f)), sby + 3, 0.8f, 8, Draw.withAlpha(0xFFFFFF, a));
            g.disableScissor();
        }
        Draw.text(g, title, x + 8, y + 7.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
        if (x + 8 + titleW < sbx - 4)
            Draw.text(g, count, x + 8 + Draw.width(title, 1f) + 6, y + 8.8f, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        if (importRect[2] > 0 && inside(mx, my, importRect[0], importRect[1], importRect[2], importRect[3])) {
            String tip = "Click: file  ·  Ctrl+V: copied link (Tenor, Klipy, .gif, .png, .jpg)";
            float tw = Draw.width(tip, 0.72f) + 10, tx = Math.min(importRect[0] + importRect[2] - tw, wx + ww - tw - 6);
            Draw.rect(g, tx, importRect[1] + bh + 3, tw, 12, Draw.withAlpha(0x0A0A0A, 0.96f * a));
            Draw.text(g, tip, tx + 5, importRect[1] + bh + 6, 0.72f, Draw.withAlpha(Theme.TEXT, a));
        }

        // capes: source filters as text tabs under the header
        filterRects.clear();
        float gridTop = y + HH + 6;
        if (capes) {
            float fy = y + HH + 4, fx = x + 8;
            float[] xs = new float[FILTERS.length], ws = new float[FILTERS.length];
            for (int i = 0; i < FILTERS.length; i++) {
                ws[i] = Draw.width(FILTERS[i], 0.8f);
                xs[i] = fx;
                fx += ws[i] + 12;
            }
            filterSlide.update(dt, filter);
            int f0 = Math.max(0, Math.min(FILTERS.length - 1, (int) Math.floor(filterSlide.value)));
            int f1 = Math.min(FILTERS.length - 1, f0 + 1);
            float k = filterSlide.value - f0;
            float ux = xs[f0] + (xs[f1] - xs[f0]) * k, uw = ws[f0] + (ws[f1] - ws[f0]) * k;
            Draw.rect(g, ux, fy + 13, uw, 1, Draw.withAlpha(Theme.TEXT, a));
            for (int i = 0; i < FILTERS.length; i++) {
                boolean hv = inside(mx, my, xs[i] - 4, fy, ws[i] + 8, 15);
                if (hv && i != filter) pointer = true;
                Draw.text(g, FILTERS[i], xs[i], fy + 3.5f, 0.8f,
                        Draw.withAlpha(i == filter || hv ? Theme.TEXT : Theme.TEXT_MUTED, a));
                filterRects.add(new float[]{xs[i] - 4, fy, ws[i] + 8, 15});
            }
            gridTop = fy + 20;
        }

        // cards: 4 per row, square art, name under the card
        gx = x + 8;
        gy = gridTop;
        gw = w - 16;
        gh = y + h - gy;
        int cols = 4;
        float cg = 5, cw = (gw - (cols - 1) * cg) / cols, art = cw, step = art + 15;
        int rows = (ids.size() + cols - 1) / cols;
        float content = rows * step - 3;
        float maxScroll = Math.max(0, content - gh);
        scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
        scroll.update(dt, scrollTarget);

        cardRects.clear();
        cardIds.clear();
        capeActRects.clear();
        capeActIds.clear();
        if (confirmDelete != null && System.currentTimeMillis() - confirmAt > 3000) confirmDelete = null;
        g.enableScissor((int) gx - 3, (int) gy - 2, (int) Math.ceil(gx + gw + 3), (int) Math.ceil(gy + gh));
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            float cx = gx + (i % cols) * (cw + cg), cyy = gy + (i / cols) * step - scroll.value;
            cardRects.add(new float[]{cx, cyy, cw, step - 3});
            cardIds.add(id);
            if (cyy + step < gy - 4 || cyy > gy + gh + 4) continue;
            float tc = Math.min(t, (System.nanoTime() - catShownAt) / 1e9f);
            float e = animated() ? Draw.easeOutCubic((tc - Math.min(i, 12) * 0.015f) / 0.18f) : 1;
            card(g, id, cx, cyy + (1 - e) * 4, cw, art, mx, my, a * e);
        }
        g.disableScissor();
        if (maxScroll > 0) {
            float tx = x + w - 3;
            float barH = Math.max(14, gh * gh / content);
            Draw.rect(g, tx, gy + (gh - barH) * (scroll.value / maxScroll), 1.5f, barH, Draw.withAlpha(0xFFFFFF, 0.3f * a));
        }
    }

    /** 1px square outline. */
    private static void frame(GuiGraphics g, float x, float y, float w, float h, int argb) {
        Draw.rect(g, x, y, w, 1, argb);
        Draw.rect(g, x, y + h - 1, w, 1, argb);
        Draw.rect(g, x, y + 1, 1, h - 2, argb);
        Draw.rect(g, x + w - 1, y + 1, 1, h - 2, argb);
    }

    private void card(GuiGraphics g, String id, float x, float y, float w, float h, int mx, int my, float a) {
        Cosmetics.Type type = cosType();
        if (type != null) {
            cosmeticCard(g, type, id, x, y, w, h, mx, my, a);
            return;
        }
        Capes.Cape cape = Capes.byId(id);
        boolean selected = id.equals(selectedId());
        float hvv = cardStart(g, id, selected, cape == null, x, y, w, h, mx, my, a);
        if (cape != null) {
            float ah = h * 0.66f, aw = ah * 10 / 16;
            float cy = y + h / 2 - hvv;
            if (cape.ready()) {
                int k = cape.texW() / 64;
                Draw.image(g, cape.texture(), x + w / 2 - aw / 2, cy - ah / 2, aw, ah, cape.texW(), cape.texH(),
                        k, k, 10 * k, 16 * k, Draw.withAlpha(0xFFFFFF, a));
            } else {
                // chargement depuis Mojang : petite roue qui tourne
                float ang = (System.currentTimeMillis() % 1000) / 1000f * 6.283f;
                for (int d = 0; d < 8; d++) {
                    float aa = ang + d * 0.785f;
                    Draw.rect(g, x + w / 2 + (float) Math.cos(aa) * 7 - 1, cy + (float) Math.sin(aa) * 7 - 1, 2, 2,
                            Draw.withAlpha(0xFFFFFF, a * (0.15f + 0.85f * d / 8f)));
                }
            }
        }
        boolean locked = cape != null && cape.shop() && !Shop.owns(id);
        if (locked) {
            Draw.rect(g, x, y, w, h, Draw.withAlpha(0x000000, 0.55f * a));
            Draw.icon(g, Icons.LOCK, x + w / 2, y + h / 2 - hvv, 12, Draw.withAlpha(0xFFFFFF, a));
        }
        cardEnd(g, cape == null ? "None" : locked ? priceText(id) : cape.name(), selected, x, y, w, h, a);
        if (cape != null && cape.imported()) importedButtons(g, "", id, x, y, w, hvv, mx, my, a);
    }

    /** Framing and delete buttons of an imported cape (kind "") or shield (kind "s"), shown on hover. */
    private void importedButtons(GuiGraphics g, String kind, String id, float x, float y, float w, float hvv, int mx, int my, float a) {
        boolean confirming = (kind + "del:" + id).equals(confirmDelete);
        if (hvv <= 0.02f && !confirming) return;
        float ba = a * (confirming ? 1 : hvv), bs = 13;
        capeButton(g, kind + "crop:" + id, Icons.CROP, x + 3, y + 3, bs, false, mx, my, ba);
        capeButton(g, kind + "del:" + id, Icons.TRASH, x + w - 3 - bs, y + 3, bs, confirming, mx, my, ba);
    }

    /** Small round button on an imported cape card (change the framing, delete). */
    private void capeButton(GuiGraphics g, String action, String icon, float x, float y, float s, boolean danger, int mx, int my, float a) {
        boolean hv = inside(mx, my, x, y, s, s) && my >= gy && my < gy + gh;
        pointer |= hv;
        int bg = danger ? 0xE5252A : hv ? 0x3A3D45 : 0x1C1E23;
        Draw.rrect(g, x, y, s, s, s / 2, Draw.withAlpha(bg, (danger ? 0.95f : 0.85f) * a));
        Draw.icon(g, icon, x + s / 2, y + s / 2, s * 0.6f, Draw.withAlpha(0xFFFFFF, a));
        capeActRects.add(new float[]{x, y, s, s});
        capeActIds.add(action);
    }

    /**
     * Card frame shared by capes and cosmetics: flat tile that lightens on hover, pick pop, « None » mark when
     * empty. Pushes a pose that {@link #cardEnd} pops. Returns the hover amount (0..1).
     */
    private float cardStart(GuiGraphics g, String key, boolean selected, boolean none, float x, float y, float w, float h, int mx, int my, float a) {
        boolean hv = inside(mx, my, x, y, w, h + 12) && my >= gy && my < gy + gh;
        pointer |= hv && !selected;
        Spring hs = cardHover.computeIfAbsent(key, k -> Motion.hover(0));
        hs.update(dt, hv ? 1 : 0);
        Spring pick = cardPick.computeIfAbsent(key, k -> Motion.pop(0));
        pick.update(dt, 0);
        float hvv = Draw.clamp01(hs.value);
        float s = 1 + 0.05f * pick.value;
        g.pose().pushMatrix();
        g.pose().translate(x + w / 2, y + h / 2);
        g.pose().scale(s, s);
        g.pose().translate(-(x + w / 2), -(y + h / 2));
        Draw.rect(g, x, y, w, h, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, Math.max(hvv, selected ? 1 : 0)), a));
        if (none) {
            float r = Math.min(w, h) * 0.16f, ccx = x + w / 2, ccy = y + h / 2;
            Draw.ring(g, ccx - r, ccy - r, 2 * r, 2 * r, r, Draw.withAlpha(Theme.TEXT_MUTED, a));
            g.pose().pushMatrix();
            g.pose().translate(ccx, ccy);
            g.pose().rotate((float) Math.toRadians(-45));
            Draw.rect(g, -r, -0.5f, 2 * r, 1, Draw.withAlpha(Theme.TEXT_MUTED, a));
            g.pose().popMatrix();
        }
        return hvv;
    }

    /** Frame when worn, name under the card, then pops the pose of {@link #cardStart}. */
    private void cardEnd(GuiGraphics g, String name, boolean selected, float x, float y, float w, float h, float a) {
        if (selected) frame(g, x, y, w, h, Draw.withAlpha(0xFFFFFF, 0.9f * a));
        if (name != null) {
            float ns = 0.78f;
            String n = name;
            if (Draw.width(n, ns) > w) {
                while (n.length() > 1 && Draw.width(n + "…", ns) > w) n = n.substring(0, n.length() - 1);
                n += "…";
            }
            Draw.text(g, n, x, y + h + 3.5f, ns, Draw.withAlpha(selected ? Theme.TEXT : Theme.TEXT_DIM, a));
        }
        g.pose().popMatrix();
    }

    /** Carte d'un cosmétique (ailes, aura, halo...) : aperçu de sa texture et nom. */
    private void cosmeticCard(GuiGraphics g, Cosmetics.Type type, String id, float x, float y, float w, float h, int mx, int my, float a) {
        Cosmetics.Item item = Cosmetics.find(type, id);
        boolean selected = id.equals(Cosmetics.selected(type));
        float hvv = cardStart(g, type + ":" + id, selected, item == null, x, y, w, h, mx, my, a);
        if (item != null) {
            float art = w * 0.62f, cx = x + w / 2, cy = y + h / 2 - hvv;
            if (type == Cosmetics.Type.WINGS) {
                // les deux ailes, la gauche en miroir
                Draw.image(g, item.texture(), cx, cy - art / 2, art * 0.8f, art, 256, 256, 0, 0, 256, 256, Draw.withAlpha(0xFFFFFF, a));
                Draw.image(g, item.texture(), cx - art * 0.8f, cy - art / 2, art * 0.8f, art, 256, 256, 256, 0, -256, 256, Draw.withAlpha(0xFFFFFF, a));
            } else {
                Draw.image(g, item.texture(), cx - art / 2, cy - art / 2, art, art, 256, 256, 0, 0, 256, 256, Draw.withAlpha(0xFFFFFF, a));
            }
            if (type == Cosmetics.Type.PET && Cosmetics.family(id).size() > 1) {
                // variants: arrows on the card edges, one mark per variant
                var fam = Cosmetics.family(id);
                float ay = y + h / 2 - 6;
                for (int sd = 0; sd < 2; sd++) {
                    float ax = sd == 0 ? x : x + w - 9;
                    boolean hv = inside(mx, my, ax, ay, 9, 12) && my >= gy && my < gy + gh;
                    pointer |= hv;
                    if (hv) Draw.rect(g, ax, ay, 9, 12, Draw.withAlpha(Theme.ROW_HOVER, a));
                    Draw.centered(g, sd == 0 ? "‹" : "›", ax + 4.5f, ay + 2.5f, 0.9f, Draw.withAlpha(hv ? Theme.TEXT : Theme.TEXT_DIM, a));
                }
                float dw = fam.size() * 5 - 2, dx = x + w / 2 - dw / 2;
                for (int i = 0; i < fam.size(); i++) {
                    boolean cur = fam.get(i).equals(id);
                    Draw.rect(g, dx + i * 5, y + h - 5, 3, 1, Draw.withAlpha(0xFFFFFF, (cur ? 0.9f : 0.25f) * a));
                }
            }
        }
        cardEnd(g, item == null ? "None" : item.name(), selected, x, y, w, h, a);
        if (item != null && type == Cosmetics.Type.SHIELD && gg.aurora.Shields.isImported(id)) importedButtons(g, "s", id, x, y, w, hvv, mx, my, a);
    }

    // ===================================================================== aperçu

    /**
     * Camera per category: yaw, zoom, height looked at (blocks), its place in the panel (-1 = feet on the floor
     * line), pitch, side shift (blocks). Back items from behind, head close up, aura from above, the pet beside,
     * the shield held up in profile.
     */
    private float[] framing() {
        return switch (category) {
            case 0 -> new float[]{160, 1.55f, 1.05f, 0.5f, 6, 0};
            case 2 -> new float[]{150, 0.86f, 0, -1, 8, 0};
            case 3 -> new float[]{28, 0.8f, 0, 0.84f, 26, 0};
            case 4 -> new float[]{28, 2.1f, 1.62f, 0.5f, 4, 0};
            case 5 -> new float[]{205, 1, 0, -1, 8, 0};
            case 6 -> new float[]{28, 0.8f, 0, -1, 10, -0.42f};
            case 7 -> new float[]{14, 1.3f, 1.05f, 0.52f, 6, 0};
            default -> new float[]{28, 1, 0, -1, 8, 0};
        };
    }

    private float restYaw() {
        return framing()[0];
    }

    private boolean viewMoved() {
        return Math.abs(yaw.target - restYaw()) > 1 || Math.abs(zoom.target - framing()[1]) > 0.01f;
    }

    private void preview(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a) {
        Draw.rect(g, x, y + HH, w, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        float hy = y + 4, bh = 14;

        // left of the header: Cape / Elytra tabs on the capes page, otherwise « Reset » once the view was moved
        boolean capes = category == 0;
        for (int i = 0; i < 2; i++) viewRects[i][2] = 0;
        float left = x + 8;
        if (capes) {
            float tx = x + 8;
            for (int i = 0; i < 2; i++) {
                float tw = Draw.width(WEAR[i], 0.8f);
                boolean on = (i == 1) == Settings.elytraCape;
                boolean hv = inside(mx, my, tx - 3, hy, tw + 6, bh);
                pointer |= hv && !on;
                Draw.text(g, WEAR[i], tx, hy + 3.8f, 0.8f, Draw.withAlpha(on || hv ? Theme.TEXT : Theme.TEXT_MUTED, a));
                if (on) Draw.rect(g, tx, hy + bh - 1, tw, 1, Draw.withAlpha(Theme.TEXT, a));
                viewRects[i][0] = tx - 3;
                viewRects[i][1] = hy;
                viewRects[i][2] = tw + 6;
                viewRects[i][3] = bh;
                tx += tw + 10;
            }
            left = tx;
        } else if (viewMoved()) {
            float tw = Draw.width("Reset", 0.8f);
            boolean hv = inside(mx, my, x + 5, hy, tw + 6, bh);
            pointer |= hv;
            Draw.text(g, "Reset", x + 8, hy + 3.8f, 0.8f, Draw.withAlpha(hv ? Theme.TEXT : Theme.TEXT_MUTED, a));
            viewRects[0][0] = x + 5;
            viewRects[0][1] = hy;
            viewRects[0][2] = tw + 6;
            viewRects[0][3] = bh;
            left = x + 8 + tw + 6;
        }

        // ‹ name › : previous / next item of the grid, on the right of the header
        float aw = 14, right = x + w - 4;
        String selName = itemName(selectedId());
        String shown = selName == null ? "None" : selName;
        if ("mini_skin".equals(selectedId()) && cosType() == Cosmetics.Type.PET) {
            shown += " · " + (Settings.petSkin.isBlank() ? minecraft.getUser().getName() : Settings.petSkin);
        }
        float nameMax = right - left - 2 * aw - 12;
        if (Draw.width(shown, 0.9f) > nameMax) {
            while (shown.length() > 1 && Draw.width(shown + "…", 0.9f) > nameMax) shown = shown.substring(0, shown.length() - 1);
            shown += "…";
        }
        float nwid = Draw.width(shown, 0.9f);
        float cxm = Math.max(left + aw + 6 + nwid / 2, (x + right) / 2 + (left - x) / 4);
        arrow(g, prevRect, cxm - nwid / 2 - 6 - aw, hy, aw, true, mx, my, a);
        arrow(g, nextRect, cxm + nwid / 2 + 6, hy, aw, false, mx, my, a);
        Draw.centered(g, shown, cxm, hy + 3.5f, 0.9f, Draw.withAlpha(Theme.TEXT, a));

        // player on a floor line, framed for the category (drag to turn it, scroll to zoom)
        px = x;
        py = y + HH + 1;
        pw = w;
        ph = y + h - 16 - py;
        float[] f = framing();
        yaw.update(dt);
        zoom.update(dt);
        float baseY = py + ph - Math.max(14, ph * 0.08f);
        focusH.update(dt, f[2]);
        focusF.update(dt, f[3] < 0 ? (baseY - py) / ph : f[3]);
        pitch.update(dt, f[4]);
        shift.update(dt, f[5]);
        pointer |= inside(mx, my, px, py, pw, ph);
        float base = Math.min(pw * 0.40f, (baseY - py - 30) / 2.05f), scale = base * zoom.value;
        // the model is drawn centred in its box: 0.966 px per block and per unit of scale on screen
        float feetY = py + focusF.value * ph + focusH.value * 0.966f * scale;
        float cx = px + pw / 2 + shift.value * 0.966f * scale;
        if (feetY < py + ph) Draw.rect(g, px + 12, feetY, pw - 24, 0.8f, Draw.withAlpha(0xFFFFFF, 0.10f * a));
        g.enableScissor((int) px, (int) py, (int) (px + pw), (int) (py + ph));
        float mid = feetY - 0.93f * scale, halfH = Math.max(mid - py, py + ph - mid) + 4, halfW = Math.max(cx - px, px + pw - cx) + 4;
        int bx0 = (int) (cx - halfW), by0 = (int) (mid - halfH), bx1 = (int) (cx + halfW), by1 = (int) (mid + halfH);
        // close-ups (cape, head, shield): no aura, pet or wings in the way
        gg.aurora.cosmetic.CosmeticsLayer.wardrobeExtras = category != 0 && category != 4 && category != 7;
        gg.aurora.cosmetic.CosmeticsLayer.wardrobeWings = category != 0;
        LocalPlayer player = minecraft.player;
        if (player != null) renderPlayer(g, player, bx0, by0, bx1, by1, scale, yaw.value, pitch.value);
        else renderAvatar(g, bx0, by0, bx1, by1, scale, yaw.value, pitch.value);
        // mini skin pet: a small player standing beside, turning with you
        Cosmetics.Item pet = shownItem(Cosmetics.Type.PET);
        if (pet != null && pet.id().equals("mini_skin") && minecraft.level != null) {
            gg.aurora.cosmetic.MiniSkinPet.Mini mini = gg.aurora.cosmetic.MiniSkinPet.preview();
            if (mini != null) renderMini(g, mini, cx + 1.0f * scale, feetY, scale);
        }
        g.disableScissor();

        // footer: rarity and kind, rotate hint
        float fy = y + h - 10;
        Capes.Rarity r = itemRarity(selectedId());
        float fx = x + 8;
        if (r != null) {
            Draw.text(g, r.label, fx, fy, 0.72f, Draw.withAlpha(r.color, a));
            fx += Draw.width(r.label, 0.72f) + 5;
        }
        Draw.text(g, categoryLabel(), fx, fy, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        String hint = "Drag to turn";
        float hw = Draw.width(hint, 0.72f);
        if (fx + Draw.width(categoryLabel(), 0.72f) + 8 < x + w - 8 - hw)
            Draw.text(g, hint, x + w - 8 - hw, fy, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    /** Item worn in a slot that the game draws in the world, shown here as a flat image, or null. */
    private static Cosmetics.Item shownItem(Cosmetics.Type t) {
        return Cosmetics.shown(t) ? Cosmetics.find(t, Cosmetics.selected(t)) : null;
    }

    private void arrow(GuiGraphics g, float[] rect, float x, float y, float s, boolean left, int mx, int my, float a) {
        boolean hv = inside(mx, my, x, y, s, s);
        float e = rowHv(left ? "prev" : "next", hv);
        pointer |= hv;
        if (e > 0.01f) Draw.rect(g, x, y, s, s, Draw.withAlpha(Theme.ROW_HOVER, e * a));
        Draw.centered(g, left ? "‹" : "›", x + s / 2, y + 3, 1f, Draw.withAlpha(hv ? Theme.TEXT : Theme.TEXT_DIM, a));
        rect[0] = x;
        rect[1] = y;
        rect[2] = s;
        rect[3] = s;
    }

    private static String priceText(String capeId) {
        int price = Shop.price(capeId);
        return price == 0 ? "Free" : price + " ParaCoins";
    }

    /** Wears an item of the shown category ("" = none), with sound, pop and toast. */
    private void equip(String id) {
        if (id.equals(selectedId())) return;
        Cosmetics.Type type = cosType();
        if (type == null) {
            Capes.Cape c = Capes.byId(id);
            if (c != null && c.shop()) {
                if (!Shop.owns(id)) {
                    click(0.8f);
                    toast = "Get it in the Paranoia launcher: " + priceText(id);
                    toastAt = time();
                    return;
                }
                Shop.wear(id);
            } else {
                Shop.wear(id);
                Settings.cape = id;
            }
        } else Cosmetics.select(type, id);
        NametagSync.markDirty();
        Config.save();
        click(1.2f);
        cardPick.computeIfAbsent(type == null ? id : type + ":" + id, k -> Motion.pop(0)).velocity += 9;
        String n = itemName(id);
        toast = n == null ? categoryLabel() + " removed" : categoryLabel() + " equipped: " + n;
        toastAt = time();
    }

    /** Previous / next item of the grid, wrapping around. */
    private void step(int dir) {
        List<String> ids = cardIds.isEmpty() ? visibleIds() : cardIds;
        if (ids.isEmpty()) return;
        String cur = selectedId();
        int i = ids.indexOf(cur == null ? "" : cur);
        if (i < 0 && cosType() == Cosmetics.Type.PET) {
            // pet variant worn: find its card
            for (int k = 0; k < ids.size(); k++) if (!ids.get(k).isEmpty() && Cosmetics.family(ids.get(k)).contains(cur)) i = k;
        }
        int n = Math.floorMod((i < 0 ? 0 : i) + dir, ids.size());
        // the arrows jump over the shop capes not bought yet, they would get stuck on the first one
        for (int k = 0; k < ids.size() && ids.get(n).startsWith(Capes.SHOP_PREFIX) && !Shop.owns(ids.get(n)); k++)
            n = Math.floorMod(n + dir, ids.size());
        equip(ids.get(n));
    }

    private void nametag(GuiGraphics g, int mx, int my, float a, float t, float top, float bottom, float rx, float rw) {
        NametagStyle style = NametagStyle.own();
        int[] cols = colors();
        if (stop >= cols.length) selectStop(cols.length - 1);
        if (picker.dragging()) {
            int c = picker.color();
            if (c != cols[stop]) {
                cols[stop] = c;
                Settings.nametagColors = NametagStyle.toCsv(cols);
            }
        }

        // ---- droite : aperçu + sélecteur de couleur
        String name = minecraft.getUser().getName();
        var comp = net.minecraft.network.chat.Component.empty();
        if (Settings.nametagLogo) comp.append(NameStyler.logo());
        comp.append(Settings.nametagEnabled
                ? NameStyler.gradient(name, style, net.minecraft.network.chat.Style.EMPTY, NameStyler.time())
                : net.minecraft.network.chat.Component.literal(name));
        float sc = Math.min(2f, (pw - 24) / Math.max(1, Draw.width(comp, 1f)));
        float nw = Draw.width(comp, sc), nh = 9 * sc;
        float ncx = px + pw / 2, ncy = py + 14;
        Draw.glow(g, ncx - nw / 2, ncy - nh / 2, nw, nh, 14, Draw.withAlpha(style.colorAt(0.5f, NameStyler.time()), 0.18f * a));
        Draw.rect(g, ncx - nw / 2 - 5, ncy - nh / 2 - 3, nw + 10, nh + 4, Draw.withAlpha(0x000000, 0.35f * a));
        Draw.text(g, comp, ncx - nw / 2, ncy - nh / 2, sc, Draw.withAlpha(0xFFFFFF, a));

        float pkY = py + 32, pkH = ph - 32 - 24;
        picker.render(g, px + 10, pkY, pw - 20, pkH, a);
        float ib = py + ph - 16;
        Draw.rect(g, px + 10, ib, 14, 14, Draw.withAlpha(cols[stop], a));
        String lead = "Color " + (stop + 1) + "  ";
        Draw.text(g, lead, px + 30, ib + 3.5f, 0.85f, Draw.withAlpha(Theme.TEXT, a));
        // the code can be typed: click it, type #RRGGBB, Enter
        String hx = hexDraft != null ? hexDraft : picker.hex();
        float hxX = px + 30 + Draw.width(lead, 0.85f) - 3, hxW = Math.max(Draw.width("#DDDDDD", 0.85f), Draw.width(hx, 0.85f)) + 6;
        hexRect[0] = hxX; hexRect[1] = ib; hexRect[2] = hxW; hexRect[3] = 14;
        boolean hxHv = inside(mx, my, hxX, ib, hxW, 14);
        if (hxHv) pointer = true;
        if (hexDraft != null || hxHv) {
            Draw.glass(g, hxX, ib, hxW, 14, 4, Draw.withAlpha(0x000000, 0.3f * a), Draw.withAlpha(0xFFFFFF, (hexDraft != null ? 0.7f : 0.25f) * a));
        }
        boolean bad = hexDraft != null && !hexDraft.isEmpty() && Rows.ColorRow.parseHex(hexDraft) == null;
        if (hexDraft != null && hexDraft.isEmpty()) Draw.text(g, "#RRGGBB", hxX + 3, ib + 3.5f, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        else Draw.text(g, hx, hxX + 3, ib + 3.5f, 0.85f, Draw.withAlpha(bad ? 0xFF8A80 : Theme.TEXT, a));
        if (hexDraft != null && (System.currentTimeMillis() / 530) % 2 == 0) {
            Draw.rect(g, hxX + 3.5f + Draw.width(hx, 0.85f), ib + 2.5f, 0.8f, 9, Draw.withAlpha(0xFFFFFF, a));
        }
        if (inside(mx, my, px + 8, pkY - 2, pw - 16, pkH + 4)) pointer = true;

        // ---- centre : préréglages, couleurs, réglages
        Draw.text(g, "Presets", rx + 8, top + 2, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
        presetRects.clear();
        float pwid = (rw - 15) / 2, phei = 15;
        for (int i = 0; i < NametagStyle.PRESETS.length; i++) {
            NametagStyle.Preset pr = NametagStyle.PRESETS[i];
            float x = rx + 5 + (i % 2) * (pwid + 5), y = top + 12 + (i / 2) * (phei + 3);
            boolean hv = inside(mx, my, x, y, pwid, phei);
            boolean cur = pr.colors().equalsIgnoreCase(Settings.nametagColors);
            if (hv) pointer = true;
            int[] pc = NametagStyle.parseColors(pr.colors());
            NametagStyle ps = new NametagStyle(pc, "static", 1, false);
            Draw.rect(g, x, y, pwid, phei, Draw.withAlpha(cur || hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
            // barre de dégradé
            int seg = 14;
            float bx = x + 4, bw = 22, by = y + 4.5f;
            for (int k = 0; k < seg; k++) {
                g.fill(Math.round(bx + bw * k / seg), Math.round(by), Math.round(bx + bw * (k + 1) / seg), Math.round(by + 6),
                        Draw.withAlpha(ps.sample(k / (float) (seg - 1)), a));
            }
            Draw.text(g, pr.name(), x + 30, y + 4.2f, 0.72f, Draw.withAlpha(cur ? Theme.TEXT : Theme.TEXT_DIM, a));
            if (cur) frame(g, x, y, pwid, phei, Draw.withAlpha(0xFFFFFF, 0.85f * a));
            presetRects.add(new float[]{x, y, pwid, phei});
        }

        float cy = top + 12 + 4 * (phei + 3) + 6;
        Draw.text(g, "Colors", rx + 8, cy, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
        cy += 10;
        chipRects.clear();
        float cs = 18;
        stopSlide.update(dt, stop);
        for (int i = 0; i < cols.length; i++) {
            float x = rx + 8 + i * (cs + 6);
            boolean hv = inside(mx, my, x, cy, cs, cs);
            if (hv) pointer = true;
            Draw.rect(g, x, cy, cs, cs, Draw.withAlpha(cols[i], a));
            chipRects.add(new float[]{x, cy, cs, cs});
        }
        float selX = rx + 8 + stopSlide.value * (cs + 6);
        frame(g, selX - 2.5f, cy - 2.5f, cs + 5, cs + 5, Draw.withAlpha(0xFFFFFF, 0.95f * a));
        float bx = rx + 8 + cols.length * (cs + 6);
        addX = delX = -1;
        if (cols.length < 4) {
            addX = bx;
            addY = cy;
            boolean hv = inside(mx, my, bx, cy, cs, cs);
            if (hv) pointer = true;
            Draw.rect(g, bx, cy, cs, cs, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
            Draw.centered(g, "+", bx + cs / 2, cy + 3.5f, 1.1f, Draw.withAlpha(Theme.TEXT, a));
            bx += cs + 6;
        }
        if (cols.length > 1) {
            delX = bx;
            delY = cy;
            boolean hv = inside(mx, my, bx, cy, cs, cs);
            if (hv) pointer = true;
            Draw.rect(g, bx, cy, cs, cs, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
            Draw.centered(g, "\u2212", bx + cs / 2, cy + 3.5f, 1.1f, Draw.withAlpha(Theme.TEXT, a));
        }
        cy += cs + 6;
        nameRows.render(g, rx, cy, rw, bottom - cy, mx, my, a);
    }

    private final AvatarRenderState avatar = new AvatarRenderState();
    private java.util.function.Supplier<net.minecraft.world.entity.player.PlayerSkin> skin;

    private net.minecraft.world.entity.player.PlayerSkin capeBase, capeSkin;
    private Capes.Cape capeFor;

    /** The account skin wearing the cape picked here (in game the player mixin does this). */
    private net.minecraft.world.entity.player.PlayerSkin withCape(net.minecraft.world.entity.player.PlayerSkin s) {
        Capes.Cape c = Capes.selected();
        if (!Settings.showCapes || s == null || c == null || !c.ready()) return s;
        if (s != capeBase || c != capeFor) {
            capeBase = s;
            capeFor = c;
            capeSkin = new net.minecraft.world.entity.player.PlayerSkin(s.body(), c.asset(), s.elytra(), s.model(), s.secure());
        }
        return capeSkin;
    }

    /** Elytra folded on the back, as when standing (the render state leaves them at 0: spread flat). */
    private static void foldElytra(net.minecraft.client.renderer.entity.state.HumanoidRenderState s) {
        s.elytraRotX = 0.2617994f;
        s.elytraRotY = 0;
        s.elytraRotZ = -0.2617994f;
    }

    /** Hors partie : le personnage du compte (skin du profil), même cadrage que le joueur en jeu. */
    private void renderAvatar(GuiGraphics g, int x0, int y0, int x1, int y1, float scale, float yawDeg, float pitchDeg) {
        var gp = minecraft.getGameProfile();
        if (skin == null) skin = minecraft.getSkinManager().createLookup(gp, false);
        AvatarRenderState s = avatar;
        s.skin = withCape(skin.get());
        // Cape / Elytra toggle, as on the in-game player
        s.chestEquipment = category == 0 && Settings.elytraCape
                ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ELYTRA) : net.minecraft.world.item.ItemStack.EMPTY;
        foldElytra(s);
        s.entityType = EntityType.PLAYER;
        s.id = gg.aurora.cosmetic.CosmeticsLayer.WARDROBE_ID;
        holdShield(s, true);
        s.showHat = s.showJacket = s.showLeftPants = s.showRightPants = s.showLeftSleeve = s.showRightSleeve = true;
        s.showCape = true;
        s.capeFlap = 0.15f;
        s.capeLean = 4f;
        s.ageInTicks = time() * 20;
        s.scale = 1;
        s.ageScale = 1;
        s.boundingBoxWidth = 0.6f;
        s.boundingBoxHeight = 1.8f;
        s.eyeHeight = 1.62f;
        s.lightCoords = 15728880;
        s.outlineColor = 0;
        s.nameTag = null;
        s.bodyRot = 180f + yawDeg;
        s.yRot = 0;
        s.xRot = 0;
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf cam = new Quaternionf().rotateX((float) Math.toRadians(pitchDeg));
        rot.mul(cam);
        Draw.entity3d(g, s, scale, new Vector3f(0, 0.9f + 0.0625f, 0), rot, cam, x0, y0, x1, y1);
    }

    /** Shields page: a shield in the off hand, raised to block. Elsewhere the hands stay as they are. */
    private void holdShield(net.minecraft.client.renderer.entity.state.HumanoidRenderState s, boolean clear) {
        boolean on = category == 7 && tab == 0 && shownItem(Cosmetics.Type.SHIELD) != null;
        if (!on && !clear) return;
        var stack = on ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD) : net.minecraft.world.item.ItemStack.EMPTY;
        s.mainArm = net.minecraft.world.entity.HumanoidArm.RIGHT;
        s.leftHandItemStack = stack;
        // raised as when right-clicking: the item model takes its blocking variant
        gg.aurora.module.ShieldModules.previewBlocking = on;
        try {
            minecraft.getItemModelResolver().updateForTopItem(s.leftHandItemState, stack,
                    net.minecraft.world.item.ItemDisplayContext.THIRD_PERSON_LEFT_HAND, minecraft.level, null, 0);
        } finally {
            gg.aurora.module.ShieldModules.previewBlocking = false;
        }
        s.ticksUsingItem = on ? 20 : 0;
        s.leftArmPose = on ? net.minecraft.client.model.HumanoidModel.ArmPose.BLOCK : net.minecraft.client.model.HumanoidModel.ArmPose.EMPTY;
        s.isUsingItem = on;
        s.useItemHand = net.minecraft.world.InteractionHand.OFF_HAND;
    }

    /** Mini skin pet beside the player, feet on the same floor line. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private void renderMini(GuiGraphics g, gg.aurora.cosmetic.MiniSkinPet.Mini mini, float cx, float feetY, float scale) {
        EntityRenderer renderer = minecraft.getEntityRenderDispatcher().getRenderer(mini.entity());
        EntityRenderState state = renderer.createRenderState(mini.entity(), 1f);
        state.lightCoords = 15728880;
        state.shadowPieces.clear();
        state.outlineColor = 0;
        state.nameTag = null;
        state.distanceToCameraSq = 0;
        float tall = 1.8f;
        if (state instanceof AvatarRenderState as) {
            as.bodyRot = 180f + yaw.value;
            as.yRot = 0;
            as.xRot = 0;
            as.scoreText = null;
            as.ageInTicks = time() * 20;
            as.walkAnimationSpeed = 0;
            tall = (1.8f + 0.5f * ((float) Settings.miniHead - 1)) * as.scale;
        }
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf cam = new Quaternionf().rotateX((float) Math.toRadians(pitch.value));
        rot.mul(cam);
        float t = tall / 2f + 0.0625f, mid = feetY - t * 0.966f * scale, hh = (t + 0.6f) * scale, hw = 0.7f * scale;
        Draw.entity3d(g, state, scale, new Vector3f(0, t, 0), rot, cam, cx - hw, mid - hh, cx + hw, mid + hh);
    }

    /** Joueur en 3D avec rotation libre (même principe que l'inventaire, sans suivre la souris). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void renderPlayer(GuiGraphics g, LocalPlayer player, int x0, int y0, int x1, int y1, float scale, float yawDeg, float pitchDeg) {
        EntityRenderer renderer = minecraft.getEntityRenderDispatcher().getRenderer(player);
        EntityRenderState state = renderer.createRenderState(player, 1f);
        state.lightCoords = 15728880;
        state.shadowPieces.clear();
        state.outlineColor = 0;
        if (category == 0 && Settings.elytraCape && state instanceof net.minecraft.client.renderer.entity.state.HumanoidRenderState hs) {
            hs.chestEquipment = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ELYTRA);
            foldElytra(hs);
        }
        if (state instanceof AvatarRenderState as) {
            // cosmetics drawn from the wardrobe's picks, aura and pet included
            as.id = gg.aurora.cosmetic.CosmeticsLayer.WARDROBE_ID;
            as.nameTag = null;
            holdShield(as, false);
        }
        if (state instanceof LivingEntityRenderState ls) {
            ls.bodyRot = 180f + yawDeg;
            ls.yRot = 0;
            ls.xRot = 0;
            ls.boundingBoxWidth /= ls.scale;
            ls.boundingBoxHeight /= ls.scale;
            ls.scale = 1f;
        }
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf cam = new Quaternionf().rotateX((float) Math.toRadians(pitchDeg));
        rot.mul(cam);
        Vector3f translation = new Vector3f(0, state.boundingBoxHeight / 2f + 0.0625f, 0);
        Draw.entity3d(g, state, scale, translation, rot, cam, x0, y0, x1, y1);
    }

    @Override
    protected boolean clickPage(double mx, double my) {
        if (category != 1 || tab != 0) hexDraft = null;
        if (backRect[2] > 0 && inside(mx, my, backRect[0], backRect[1], backRect[2], backRect[3])) {
            leave();
            return true;
        }
        if (inside(mx, my, profileCard[0], profileCard[1], profileCard[2], profileCard[3])) {
            click(1.1f);
            minecraft.setScreen(new ProfileScreen(host()));
            return true;
        }
        for (int i = 0; i < CATEGORIES.length; i++) {
            if (inside(mx, my, catX, catTop + i * catRow, catW, catRow - 2)) {
                if (i != category || tab != 0) {
                    click(1.05f);
                    debugCategory(i);
                }
                return true;
            }
        }
        for (int i = 0; i < EXTRA.length; i++) {
            float[] r = extraRects[i];
            if (inside(mx, my, r[0], r[1], r[2], r[3])) {
                if (tab != i + 1) {
                    click(1.05f);
                    tab = i + 1;
                    tabShownAt = System.nanoTime();
                    searchFocused = false;
                }
                return true;
            }
        }
        // the open sidebar lies over the grid: a click there stays in the sidebar
        if (inside(mx, my, catX - PAD, wy, catW + PAD, wh)) return true;
        if (tab != 0) return false;
        if (category == 1) return clickNametag(mx, my);
        for (int i = 0; i < 2; i++) {
            float[] r = viewRects[i];
            if (r[2] > 0 && inside(mx, my, r[0], r[1], r[2], r[3])) {
                if (category == 0) {
                    boolean elytra = i == 1;
                    if (elytra != Settings.elytraCape) {
                        click(1.05f);
                        Settings.elytraCape = elytra;
                        Config.save();
                    }
                } else {
                    click(1.05f);
                    yaw.target = restYaw();
                    zoom.target = framing()[1];
                }
                return true;
            }
        }
        if (inside(mx, my, prevRect[0], prevRect[1], prevRect[2], prevRect[3])) {
            step(-1);
            return true;
        }
        if (inside(mx, my, nextRect[0], nextRect[1], nextRect[2], nextRect[3])) {
            step(1);
            return true;
        }
        if (cosType() == null && importRect[2] > 0 && inside(mx, my, importRect[0], importRect[1], importRect[2], importRect[3])) {
            click(1.05f);
            filter = 3;
            scrollTarget = 0;
            Capes.importDialog();
            return true;
        }
        if (cosType() == Cosmetics.Type.SHIELD && importRect[2] > 0 && inside(mx, my, importRect[0], importRect[1], importRect[2], importRect[3])) {
            click(1.05f);
            gg.aurora.Shields.importDialog();
            return true;
        }
        for (int i = 0; i < filterRects.size(); i++) {
            float[] r = filterRects.get(i);
            if (inside(mx, my, r[0], r[1], r[2], r[3])) {
                if (i != filter) {
                    click(1.05f);
                    filter = i;
                    scrollTarget = 0;
                }
                return true;
            }
        }
        searchFocused = inside(mx, my, sbx, sby, sbw, 14);
        if (searchFocused) return true;
        if (inside(mx, my, px, py, pw, ph)) {
            draggingPreview = true;
            return true;
        }
        if (my >= gy && my < gy + gh) {
            for (int i = 0; i < capeActRects.size(); i++) {
                float[] r = capeActRects.get(i);
                if (!inside(mx, my, r[0], r[1], r[2], r[3])) continue;
                String act = capeActIds.get(i);
                String id = act.substring(act.indexOf(':') + 1);
                boolean shield = act.startsWith("s");
                if (act.contains("crop:")) {
                    click(1.1f);
                    if (shield) gg.aurora.Shields.recrop(id);
                    else Capes.recrop(id);
                } else if (act.equals(confirmDelete)) {
                    confirmDelete = null;
                    click(0.8f);
                    if (shield) gg.aurora.Shields.delete(id);
                    else Capes.delete(id);
                } else {
                    confirmDelete = act;
                    confirmAt = System.currentTimeMillis();
                    click(1.0f);
                    Toasts.push(Icons.TRASH, shield ? "Delete this shield?" : "Delete this cape?", "Click the bin again to delete it", false);
                }
                return true;
            }
            for (int i = 0; i < cardRects.size(); i++) {
                float[] r = cardRects.get(i);
                if (inside(mx, my, r[0], r[1], r[2], r[3])) {
                    String id = cardIds.get(i);
                    Cosmetics.Type type = cosType();
                    if (type == Cosmetics.Type.PET && !id.isEmpty() && Cosmetics.family(id).size() > 1) {
                        boolean l = mx < r[0] + 11, rr = mx > r[0] + r[2] - 11;
                        if ((l || rr) && my < r[1] + r[2]) {
                            Cosmetics.cycleVariant(id, l ? -1 : 1);
                            NametagSync.markDirty();
                            Config.save();
                            click(1.1f);
                            return true;
                        }
                    }
                    // mini skin : choisir le pseudo (au premier choix, ou en recliquant la carte déjà portée)
                    if (type == Cosmetics.Type.PET && id.equals("mini_skin") && (id.equals(selectedId()) || Settings.petSkin.isBlank())) {
                        if (!id.equals(selectedId())) {
                            Cosmetics.select(type, id);
                            NametagSync.markDirty();
                            Config.save();
                        }
                        click(1.2f);
                        minecraft.setScreen(new MiniSkinScreen(host()));
                        return true;
                    }
                    equip(id);
                    return true;
                }
            }
        }
        return true;
    }

    private boolean clickNametag(double mx, double my) {
        if (inside(mx, my, hexRect[0], hexRect[1], hexRect[2], hexRect[3])) {
            hexDraft = "";
            click(1.1f);
            return true;
        }
        hexDraft = null;
        if (picker.click(mx, my)) return true;
        for (int i = 0; i < presetRects.size(); i++) {
            float[] r = presetRects.get(i);
            if (inside(mx, my, r[0], r[1], r[2], r[3])) {
                click(1.15f);
                setColors(NametagStyle.parseColors(NametagStyle.PRESETS[i].colors()));
                selectStop(0);
                return true;
            }
        }
        for (int i = 0; i < chipRects.size(); i++) {
            float[] r = chipRects.get(i);
            if (inside(mx, my, r[0], r[1], r[2], r[3])) {
                click(1.05f);
                selectStop(i);
                return true;
            }
        }
        int[] cols = colors();
        if (addX >= 0 && inside(mx, my, addX, addY, 18, 18)) {
            int[] n = java.util.Arrays.copyOf(cols, cols.length + 1);
            n[n.length - 1] = cols[cols.length - 1];
            click(1.2f);
            setColors(n);
            selectStop(n.length - 1);
            return true;
        }
        if (delX >= 0 && inside(mx, my, delX, delY, 18, 18)) {
            int[] n = new int[cols.length - 1];
            for (int i = 0, k = 0; i < cols.length; i++) if (i != stop) n[k++] = cols[i];
            click(0.85f);
            setColors(n);
            selectStop(Math.min(stop, n.length - 1));
            return true;
        }
        return nameRows.click(mx, my);
    }

    @Override
    public boolean typing() {
        return searchFocused || hexDraft != null;
    }

    @Override
    public boolean consumesEscape() {
        return searchFocused || hexDraft != null;
    }

    /** Typed hex code: applied to the selected nametag color as soon as it is valid. */
    private void typeHex(String add) {
        String v = (hexDraft == null ? "" : hexDraft) + add;
        if (v.length() > 7) return;
        hexDraft = v;
        Integer rgb = Rows.ColorRow.parseHex(v);
        if (rgb == null) return;
        int[] cols = colors();
        if (stop < cols.length) {
            cols[stop] = rgb;
            picker.setColor(rgb);
            setColors(cols);
        }
    }

    @Override
    protected boolean onDragged(MouseButtonEvent event, double dx, double dy) {
        if (category == 1 && picker.drag(event.x(), event.y())) return true;
        if (category == 1 && nameRows.drag(event.x(), event.y())) return true;
        if (draggingPreview) {
            yaw.target += (float) dx * 2.2f;
            return true;
        }
        return super.onDragged(event, dx, dy);
    }

    @Override
    protected boolean onReleased(MouseButtonEvent event) {
        if (picker.dragging()) {
            picker.release();
            styleChanged();
        }
        nameRows.release();
        draggingPreview = false;
        return super.onReleased(event);
    }

    @Override
    protected boolean onScrolled(double mx, double my, double sx, double sy) {
        if (category == 1) return nameRows.scroll(mx, my, sy);
        if (tab == 0 && inside(mx, my, px, py, pw, ph)) {
            zoom.target = Math.max(0.5f, Math.min(3.5f, zoom.target + (float) sy * 0.12f));
            return true;
        }
        scrollTarget -= (float) sy * 30;
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (hexDraft != null) {
            if (event.isAllowedChatCharacter()) typeHex(event.codepointAsString());
            return true;
        }
        if (searchFocused && event.isAllowedChatCharacter() && query.length() < 24) {
            query += event.codepointAsString();
            scrollTarget = 0;
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (hexDraft != null) {
            int k = event.key();
            if (k == GLFW.GLFW_KEY_BACKSPACE) {
                if (!hexDraft.isEmpty()) hexDraft = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0 ? "" : hexDraft.substring(0, hexDraft.length() - 1);
            } else if (k == GLFW.GLFW_KEY_V && (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0) {
                String clip = minecraft.keyboardHandler.getClipboard();
                if (clip != null) {
                    hexDraft = "";
                    typeHex(clip.replaceAll("\\s", ""));
                }
            } else if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER || k == GLFW.GLFW_KEY_ESCAPE) {
                hexDraft = null;
            }
            return true;
        }
        // Ctrl+V on the capes page: cape from the copied link (Tenor, or a direct image link)
        if (!searchFocused && tab == 0 && category == 0 && event.key() == GLFW.GLFW_KEY_V && (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0) {
            Capes.importLink(minecraft.keyboardHandler.getClipboard());
            return true;
        }
        if (!searchFocused && tab == 0 && cosType() == Cosmetics.Type.SHIELD && event.key() == GLFW.GLFW_KEY_V && (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0) {
            gg.aurora.Shields.importLink(minecraft.keyboardHandler.getClipboard());
            return true;
        }
        if (searchFocused && event.key() == GLFW.GLFW_KEY_BACKSPACE) {
            if (!query.isEmpty()) query = query.substring(0, query.length() - 1);
            return true;
        }
        if (searchFocused && event.key() == GLFW.GLFW_KEY_ESCAPE) {
            searchFocused = false;
            return true;
        }
        return super.keyPressed(event);
    }
}
