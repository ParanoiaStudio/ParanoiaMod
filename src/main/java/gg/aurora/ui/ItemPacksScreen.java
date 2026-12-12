package gg.aurora.ui;

import static gg.aurora.ui.Draw.fit;
import gg.aurora.Config;
import gg.aurora.ItemPacks;
import gg.aurora.Settings;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Catalogue des textures : une case par objet (cristal, obsidienne, épées…), classées par mode PvP.
 * Chaque case montre l'objet tel qu'il est rendu et le pack choisi ; un clic ouvre les styles des packs
 * qui le contiennent (aperçu de leur texture), clic droit = vanilla. Vue « Par pack » : les cases que
 * fournit un pack, à appliquer une par une.
 */
public class ItemPacksScreen extends SubScreen {
    private final Screen vanilla;
    private final List<String> packs;
    private final Map<String, PackResources> opened = new ConcurrentHashMap<>();
    /** Cases couvertes par chaque pack (calculé en arrière-plan). */
    private final Map<String, Set<String>> coverage = new ConcurrentHashMap<>();
    private volatile boolean scanned;

    private boolean byPack, community, newest, publishing;
    private boolean communityAsked;
    /** « Profiles » view: saved sets of enabled packs, and the ones shared by players. */
    private boolean profilesView, sharedAsked, naming;
    /** Community: folders instead of packs, only what I shared. */
    private boolean commFolders, commMine;
    /** Shared folder whose page is open (its id: the list is rebuilt on every refresh). */
    private String viewing;
    private String nameInput = "";
    /** Folder whose name is being typed. */
    private String openFolder;
    /** Folder being edited in By item / By pack (its name), null = none. */
    private String editing;
    private int mode;          // index dans ItemPacks.MODES, MODES.size() = objets seuls
    private int packIndex;
    private String search = "";
    private boolean searchFocus;
    private float scroll, sideScroll;
    /** Case dont on choisit le style (null = pas de choix ouvert). */
    private String picking;
    private float pickScroll;

    private record Hit(float x, float y, float w, float h, Runnable left, Runnable right) {}

    private final List<Hit> hits = new ArrayList<>();

    public ItemPacksScreen(Screen parent, Screen vanilla) {
        super(parent, "Textures per item");
        this.vanilla = vanilla;
        this.packs = new ArrayList<>(ItemPacks.available());
        Thread t = new Thread(this::scan, "Paranoia textures");
        t.setDaemon(true);
        t.start();
    }

    @Override
    protected float maxW() {
        return 640;
    }

    @Override
    protected float maxH() {
        return 350;
    }

    private void scan() {
        for (String p : packs) {
            PackResources r = pack(p);
            if (r == null) continue;
            Set<String> s = new HashSet<>();
            for (ItemPacks.Category c : ItemPacks.CATEGORIES) {
                if (ItemPacks.covers(r, ItemPacks.itemsOf(c.key()))) s.add(c.key());
            }
            coverage.put(p, s);
        }
        scanned = true;
    }

    private PackResources pack(String name) {
        if (ItemPacks.VANILLA.equals(name)) return minecraft.getVanillaPackResources();
        PackResources r = opened.get(name);
        if (r == null) {
            r = ItemPacks.open(name);
            if (r != null) opened.put(name, r);
        }
        return r;
    }

    /** Packs proposant cette case (catégorie : liste scannée ; objet seul : vérifié à la demande). */
    private List<String> packsFor(String key) {
        List<String> out = new ArrayList<>();
        for (String p : packs) {
            Set<String> s = coverage.get(p);
            if (key.startsWith("item:")) {
                if (s == null) continue;
                if (!s.contains(key)) {
                    PackResources r = pack(p);
                    if (r != null && ItemPacks.covers(r, ItemPacks.itemsOf(key))) s.add(key);
                    else continue;
                }
                out.add(p);
            } else if (s != null && s.contains(key)) {
                out.add(p);
            }
        }
        return out;
    }

    private List<String> tilesOfMode() {
        if (mode < ItemPacks.MODES.size()) {
            List<String> out = new ArrayList<>();
            for (String t : ItemPacks.MODES.get(mode).tiles()) out.add("cat:" + t);
            return out;
        }
        List<String> out = new ArrayList<>();
        for (String k : ItemPacks.mapping().keySet()) if (k.startsWith("item:")) out.add(k);
        for (String k : customSeen) if (!out.contains(k)) out.add(k);
        return out;
    }

    private final List<String> customSeen = new ArrayList<>();

    private static String nameOf(String key) {
        if (key.startsWith("item:")) return ItemPacks.itemName(key.substring(5));
        for (ItemPacks.Category c : ItemPacks.CATEGORIES) if (c.key().equals(key)) return c.name();
        return key;
    }

    private static ItemStack iconOf(String key) {
        List<Identifier> items = ItemPacks.itemsOf(key);
        if (items.isEmpty()) return ItemStack.EMPTY;
        return new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(items.get(0)));
    }

    private static String shortName(String pack) {
        String n = pack.toLowerCase(Locale.ROOT).endsWith(".zip") ? pack.substring(0, pack.length() - 4) : pack;
        return n.replaceAll("§.", "");
    }

    private int changedIn(List<String> keys) {
        Map<String, String> m = ItemPacks.mapping();
        int n = 0;
        for (String k : keys) if (m.containsKey(k)) n++;
        return n;
    }

    // ===================================================================== rendu

    @Override
    protected void renderPage(GuiGraphics g, int mx, int my, float a) {
        hits.clear();
        Map<String, String> map = ItemPacks.mapping();
        float left = wx + 8, top = wy + 32, sideW = 132, bottom = wy + wh - 8;

        // en-tête : titre + bascule de vue
        Draw.text(g, "Textures per item", wx + 8 + Draw.width("Back", 1f) + 36, wy + 11, 1.05f, Draw.withAlpha(Theme.TEXT, a));
        String[] views = {"By item", "By pack", "My folders", "Community"};
        float vx = wx + ww - 8;
        for (int i = views.length - 1; i >= 0; i--) {
            float w = Draw.width(views[i], 0.8f) + 14;
            vx -= w;
            boolean on = i == (community ? 3 : profilesView ? 2 : byPack ? 1 : 0), hv = inside(mx, my, vx, wy + 9, w, 14);
            pointer |= hv && !on;
            Draw.rrect(g, vx, wy + 9, w, 14, 7, Draw.withAlpha(on ? Theme.accent() : hv ? Theme.ROW_HOVER : Theme.ROW, a));
            Draw.centered(g, views[i], vx + w / 2, wy + 12.5f, 0.8f, Draw.withAlpha(on ? 0xFFFFFF : Theme.TEXT_DIM, a));
            boolean pk = i == 1, pf = i == 2, cm = i == 3;
            hits.add(new Hit(vx, wy + 9, w, 14, () -> {
                byPack = pk;
                profilesView = pf;
                community = cm;
                naming = false;
                search = "";
                searchFocus = false;
                publishing = false;
                viewing = null;
                scroll = 0;
                sideScroll = 0;
                picking = null;
                click(1.05f);
            }, null));
            vx -= 4;
        }
        Draw.rrect(g, wx + 8, wy + 28, ww - 16, 0.6f, 0.3f, Draw.withAlpha(0xFFFFFF, 0.07f * a));

        if (profilesView) {
            profilesView(g, mx, my, a, left, top, wx + ww - 8 - left, bottom);
            return;
        }
        if (community) { // discovery gets the whole width: the item list has nothing to do with it
            communityView(g, mx, my, a, left, top, wx + ww - 8 - left, bottom);
            return;
        }
        sidebar(g, mx, my, a, map, left, top, sideW, bottom);
        float gx = left + sideW + 10, gw = wx + ww - 8 - gx;
        if (byPack) packView(g, mx, my, a, map, gx, top, gw, bottom);
        else itemView(g, mx, my, a, map, gx, top, gw, bottom);
        if (picking != null && !byPack && !community && !profilesView) picker(g, mx, my, a, map, gx, top, gw, bottom);
    }

    private void sidebar(GuiGraphics g, int mx, int my, float a, Map<String, String> map, float x, float y, float w, float bottom) {
        Draw.rrect(g, x, y, w, bottom - y, 4, Draw.withAlpha(0x000000, 0.16f * a));
        float cy = y + 6;
        int total = ItemPacks.CATEGORIES.size(), changed = 0;
        for (String k : map.keySet()) if (k.startsWith("cat:")) changed++;
        if (editing != null) {
            Draw.ring(g, x + 3, y + 3, w - 6, 25, 4, Draw.withAlpha(Theme.accent(), 0.8f * a));
            Draw.text(g, "Editing folder", x + 8, cy, 0.68f, Draw.withAlpha(Theme.TEXT_DIM, a));
            Draw.text(g, fit(editing, 0.85f, w - 16), x + 8, cy + 9, 0.85f, Draw.withAlpha(Theme.TEXT, a));
        } else {
            Draw.text(g, "Your PvP setup", x + 8, cy, 0.85f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, changed + " of " + total + " items changed", x + 8, cy + 10, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
        cy += 26;
        float listBottom = bottom - 79;
        g.enableScissor((int) x, (int) cy, (int) (x + w), (int) listBottom);
        if (!byPack) {
            int n = ItemPacks.MODES.size() + 1;
            float content = n * 17 + 9;
            sideScroll = Math.min(sideScroll, Math.max(0, content - (listBottom - cy)));
            for (int i = 0; i < n; i++) {
                float ry = cy + i * 17 - sideScroll;
                if (i == 6) {
                    Draw.text(g, "BY TYPE", x + 8, ry + 1, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
                }
                float rowY = ry + (i >= 6 ? 9 : 0);
                if (rowY + 16 < cy || rowY > listBottom) continue;
                boolean on = i == mode, hv = inside(mx, my, x + 4, rowY, w - 8, 15) && my < listBottom;
                pointer |= hv && !on;
                if (on || hv) Draw.rrect(g, x + 4, rowY, w - 8, 15, 3, Draw.withAlpha(on ? Theme.ROW_HOVER : Theme.ROW, (on ? 0.95f : 0.7f) * a));
                if (on) Draw.rrect(g, x + 4, rowY + 3, 1.5f, 9, 0.75f, Draw.withAlpha(Theme.accent(), a));
                String label;
                List<String> keys;
                ItemStack icon;
                if (i < ItemPacks.MODES.size()) {
                    ItemPacks.Mode md = ItemPacks.MODES.get(i);
                    label = md.name();
                    keys = new ArrayList<>();
                    for (String t : md.tiles()) keys.add("cat:" + t);
                    icon = new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(md.icon())));
                } else {
                    label = "Single items";
                    keys = new ArrayList<>();
                    for (String k : map.keySet()) if (k.startsWith("item:")) keys.add(k);
                    icon = new ItemStack(net.minecraft.world.item.Items.ITEM_FRAME);
                }
                g.pose().pushMatrix();
                g.pose().translate(x + 9, rowY + 2.5f);
                g.pose().scale(0.625f, 0.625f);
                g.renderItem(icon, 0, 0);
                g.pose().popMatrix();
                Draw.text(g, fit(label, 0.78f, w - 50), x + 22, rowY + 4, 0.78f, Draw.withAlpha(on ? Theme.TEXT : Theme.TEXT_DIM, a));
                String cnt = i < ItemPacks.MODES.size() ? changedIn(keys) + "/" + keys.size() : String.valueOf(keys.size());
                Draw.text(g, cnt, x + w - 8 - Draw.width(cnt, 0.7f), rowY + 4.5f, 0.7f, Draw.withAlpha(Theme.TEXT_MUTED, a));
                int idx = i;
                hits.add(new Hit(x + 4, Math.max(cy, rowY), w - 8, 15, () -> {
                    mode = idx;
                    scroll = 0;
                    picking = null;
                    click(1.05f);
                }, null));
            }
        } else {
            if (packs.isEmpty()) Draw.text(g, "No packs", x + 8, cy + 2, 0.78f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            for (int i = 0; i < packs.size(); i++) {
                float ry = cy + i * 17 - sideScroll;
                if (ry + 16 < cy || ry > listBottom) continue;
                boolean on = i == packIndex, hv = inside(mx, my, x + 4, ry, w - 8, 15) && my < listBottom;
                pointer |= hv && !on;
                if (on || hv) Draw.rrect(g, x + 4, ry, w - 8, 15, 3, Draw.withAlpha(on ? Theme.ROW_HOVER : Theme.ROW, (on ? 0.95f : 0.7f) * a));
                if (on) Draw.rrect(g, x + 4, ry + 3, 1.5f, 9, 0.75f, Draw.withAlpha(Theme.accent(), a));
                Set<String> cov = coverage.get(packs.get(i));
                String cnt = cov == null ? "…" : String.valueOf(cov.size());
                Draw.text(g, fit(shortName(packs.get(i)), 0.76f, w - 34), x + 10, ry + 4, 0.76f, Draw.withAlpha(on ? Theme.TEXT : Theme.TEXT_DIM, a));
                Draw.text(g, cnt, x + w - 8 - Draw.width(cnt, 0.7f), ry + 4.5f, 0.7f, Draw.withAlpha(Theme.TEXT_MUTED, a));
                int idx = i;
                hits.add(new Hit(x + 4, Math.max(cy, ry), w - 8, 15, () -> {
                    packIndex = idx;
                    scroll = 0;
                    click(1.05f);
                }, null));
            }
        }
        g.disableScissor();
        // footer: keep this setup (main action), share it as a code, go back to vanilla, vanilla pack screen
        float fy = bottom - 75;
        Draw.rrect(g, x + 6, fy - 3, w - 12, 0.6f, 0.3f, Draw.withAlpha(0xFFFFFF, 0.07f * a));
        float hw = (w - 15) / 2;
        if (editing != null) { // while editing, the footer only ends the edit
            primary(g, mx, my, a, "Save changes", Icons.CHECK, x + 6, fy + 1, w - 12, () -> {
                if (!applied.equals(Settings.itemPacks)) apply();
                endEdit(true);
            });
            button(g, mx, my, a, x + 6, fy + 20, w - 12, "Cancel", () -> endEdit(false));
            Draw.text(g, "Cancel puts the folder back as it was", x + 8, fy + 39, 0.62f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        } else {
            // keeps the enabled packs and these item choices
            primary(g, mx, my, a, "Save as folder", Icons.FOLDER, x + 6, fy + 1, w - 12, () -> {
                if (!applied.equals(Settings.itemPacks)) apply();
                newFolder();
            });
            Draw.text(g, "Share code" + (scanned ? "" : " · scanning packs…"), x + 8, fy + 22, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            float third = (w - 18) / 3;
            button(g, mx, my, a, x + 6, fy + 31, third, "Copy", () -> {
                click(1.05f);
                if (ItemPacks.copyShareCode()) Toasts.push(Icons.CHECK, "Item styles", "Code copied: send it to a friend", false);
                else Toasts.push(Icons.INFO, "Item styles", "Pick a style for an item first", false);
            });
            button(g, mx, my, a, x + 9 + third, fy + 31, third, "Replace", () -> {
                click(1.05f);
                List<String> missing = ItemPacks.importShareCode();
                if (missing == null) {
                    Toasts.push(Icons.INFO, "Item styles", "Copy a code first, then press Replace", false);
                    return;
                }
                apply();
                if (missing.isEmpty()) Toasts.push(Icons.CHECK, "Item styles", "Code applied: your setup was replaced", false);
                else Toasts.push(Icons.INFO, "Applied, packs missing", listed(missing), true);
            });
            button(g, mx, my, a, x + 12 + 2 * third, fy + 31, third, "Add", () -> {
                click(1.05f);
                List<String> missing = ItemPacks.importShareCode(true);
                if (missing == null) {
                    Toasts.push(Icons.INFO, "Item styles", "Copy a code first, then press Add", false);
                    return;
                }
                apply();
                String body = ItemPacks.lastMergeAdded + " added" + (ItemPacks.lastMergeKept > 0 ? ", " + ItemPacks.lastMergeKept + " of yours kept" : "");
                if (missing.isEmpty()) Toasts.push(Icons.CHECK, "Code added", body, false);
                else Toasts.push(Icons.INFO, "Added, packs missing", listed(missing), true);
            });
        }
        button(g, mx, my, a, x + 6, fy + 47, hw, "All vanilla", () -> {
            Settings.itemPacks = "";
            click(0.9f);
            apply();
        });
        if (vanilla != null) button(g, mx, my, a, x + 9 + hw, fy + 47, hw, "Pack screen", () -> {
            WorldPanel.bypassPacks = true;
            try {
                minecraft.setScreen(vanilla);
            } finally {
                WorldPanel.bypassPacks = false;
            }
        });
    }

    /** First three names, then « +n ». */
    private static String listed(List<String> names) {
        return String.join(", ", names.subList(0, Math.min(3, names.size()))) + (names.size() > 3 ? " +" + (names.size() - 3) : "");
    }

    private void button(GuiGraphics g, int mx, int my, float a, float x, float y, float w, String label, Runnable r) {
        boolean hv = inside(mx, my, x, y, w, 13);
        pointer |= hv;
        Draw.rrect(g, x, y, w, 13, 3, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
        Draw.centered(g, label, x + w / 2, y + 3, 0.75f, Draw.withAlpha(hv ? Theme.TEXT : Theme.TEXT_DIM, a));
        hits.add(new Hit(x, y, w, 13, r, null));
    }

    /** En-tête de la zone principale + champ de recherche. Renvoie le haut de la grille. */
    private float header(GuiGraphics g, int mx, int my, float a, String title, String desc, float x, float y, float w) {
        Draw.text(g, title, x, y + 2, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, desc, x, y + 13, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        float sw = Math.min(150, w * 0.35f), sx = x + w - sw;
        Draw.rrect(g, sx, y + 2, sw, 14, 7, Draw.withAlpha(0x000000, 0.3f * a));
        if (searchFocus) Draw.ring(g, sx, y + 2, sw, 14, 7, Draw.withAlpha(Theme.accent(), 0.8f * a));
        Draw.icon(g, Icons.SEARCH, sx + 8, y + 9, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
        boolean caret = searchFocus && (System.currentTimeMillis() / 500) % 2 == 0;
        Draw.text(g, search.isEmpty() && !searchFocus ? "Search…" : search + (caret ? "|" : ""), sx + 15, y + 5.5f, 0.75f,
                Draw.withAlpha(search.isEmpty() && !searchFocus ? Theme.TEXT_MUTED : Theme.TEXT, a));
        pointer |= inside(mx, my, sx, y + 2, sw, 14);
        hits.add(new Hit(sx, y + 2, sw, 14, () -> searchFocus = true, null));
        return y + 26;
    }

    private boolean matches(String key) {
        if (search.isEmpty()) return true;
        String q = search.toLowerCase(Locale.ROOT);
        if (nameOf(key).toLowerCase(Locale.ROOT).contains(q)) return true;
        for (Identifier id : ItemPacks.itemsOf(key)) if (id.getPath().contains(q)) return true;
        return false;
    }

    private static final float TW = 62, TH = 66, GAP = 5;

    private void itemView(GuiGraphics g, int mx, int my, float a, Map<String, String> map, float x, float y, float w, float bottom) {
        boolean custom = mode >= ItemPacks.MODES.size();
        String title = custom ? "Single items" : ItemPacks.MODES.get(mode).name();
        String desc = custom ? "Any block or item, one by one" : ItemPacks.MODES.get(mode).desc();
        float gy = header(g, mx, my, a, title, desc, x, y, w);
        List<String> keys = new ArrayList<>();
        for (String k : tilesOfMode()) if (matches(k)) keys.add(k);
        int cols = Math.max(1, (int) ((w + GAP) / (TW + GAP)));
        float realW = (w - (cols - 1) * GAP) / cols;
        int count = keys.size() + (custom ? 1 : 0);
        float content = ((count + cols - 1) / cols) * (TH + GAP);
        float gh = bottom - gy - 12;
        scroll = Math.max(0, Math.min(Math.max(0, content - gh), scroll));
        g.enableScissor((int) x - 2, (int) gy - 2, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < count; i++) {
            float tx = x + (i % cols) * (realW + GAP), ty = gy + (i / cols) * (TH + GAP) - scroll;
            if (ty + TH < gy || ty > gy + gh) continue;
            boolean hv = inside(mx, my, tx, ty, realW, TH) && my < gy + gh && picking == null;
            pointer |= hv;
            if (i == keys.size()) { // « + » : ajouter un objet
                Draw.rrect(g, tx, ty, realW, TH, 4, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.6f * a));
                Draw.centered(g, "+", tx + realW / 2, ty + TH / 2 - 10, 1.6f, Draw.withAlpha(Theme.TEXT_DIM, a));
                Draw.centered(g, "Add", tx + realW / 2, ty + TH - 16, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
                hits.add(new Hit(tx, Math.max(gy, ty), realW, TH, () -> minecraft.setScreen(new ItemPickerScreen(this, "", id -> {
                    if (id != null && !id.isEmpty() && !customSeen.contains("item:" + id)) customSeen.add("item:" + id);
                })), null));
                continue;
            }
            String key = keys.get(i);
            String chosen = map.get(key);
            int avail = scanned || key.startsWith("item:") ? packsFor(key).size() : -1;
            Draw.rrect(g, tx, ty, realW, TH, 4, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, (hv ? 0.95f : 0.75f) * a));
            if (chosen != null) Draw.rrect(g, tx, ty + TH - 2, realW, 2, 1, Draw.withAlpha(Theme.accent(), a));
            // chosen pack: its own texture right away (no need to wait for the reload)
            icon(g, key, chosen, tx + realW / 2 - 16, ty + 8, 32, a);
            Draw.text(g, fit(nameOf(key), 0.75f, realW - 8), tx + 5, ty + TH - 22, 0.75f, Draw.withAlpha(Theme.TEXT, a));
            // second line: the pack in use, or how many of your packs could change it
            String line = chosen != null ? shortName(chosen) : avail < 0 ? "Vanilla" : avail == 0 ? "Vanilla only" : "Vanilla · " + avail + (avail == 1 ? " style" : " styles");
            Draw.text(g, fit(line, 0.7f, realW - 8), tx + 5, ty + TH - 12, 0.7f, Draw.withAlpha(chosen != null ? Theme.TEXT : Theme.TEXT_MUTED, a));
            hits.add(new Hit(tx, Math.max(gy, ty), realW, Math.min(TH, gy + gh - ty), () -> {
                picking = key;
                pickScroll = 0;
                click(1.1f);
            }, () -> {
                ItemPacks.set(key, null);
                click(0.85f);
            }));
        }
        g.disableScissor();
        Draw.centered(g, "Click an item to choose its style · right-click: back to vanilla", x + w / 2, bottom - 8, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        if (!applied.equals(Settings.itemPacks)) button(g, mx, my, a, x + w - 70, bottom - 11, 70, "Apply now", this::apply);
        if (keys.isEmpty() && !custom) Draw.centered(g, "No items", x + w / 2, gy + 30, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    /** Choix du style d'une case : vanilla puis chaque pack qui la contient, avec l'aperçu de sa texture. */
    private void picker(GuiGraphics g, int mx, int my, float a, Map<String, String> map, float x, float y, float w, float bottom) {
        List<String> opts = new ArrayList<>();
        opts.add(null);
        opts.addAll(packsFor(picking));
        Draw.rrect(g, x - 2, y - 2, w + 4, bottom - y + 4, 4, Draw.withAlpha(Theme.PANEL, a));
        float bw = Draw.width("All items", 0.78f) + 22;
        boolean bh = inside(mx, my, x, y + 1, bw, 15);
        pointer |= bh;
        if (bh) Draw.rrect(g, x, y + 1, bw, 15, 4, Draw.withAlpha(Theme.ROW, a));
        Draw.icon(g, Icons.ARROW_LEFT, x + 8, y + 8.5f, 8, Draw.withAlpha(bh ? Theme.TEXT : Theme.TEXT_DIM, a));
        Draw.text(g, "All items", x + 15, y + 5, 0.78f, Draw.withAlpha(bh ? Theme.TEXT : Theme.TEXT_DIM, a));
        hits.add(new Hit(x, y + 1, bw, 15, () -> picking = null, null));
        int styles = opts.size() - 1;
        Draw.text(g, nameOf(picking), x + bw + 10, y + 1, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, styles == 0 ? "None of your packs change it" : "Choose a style · " + styles + (styles == 1 ? " pack changes it" : " packs change it"),
                x + bw + 10, y + 12, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        boolean linked = isArmor(picking) && Settings.armorPacksLinked;
        if (isArmor(picking)) {
            button(g, mx, my, a, x + w - 120, y + 3, 120, linked ? "Same pack for all armor: on" : "Same pack for all armor: off", () -> {
                Settings.armorPacksLinked = !Settings.armorPacksLinked;
                Config.save();
                click(1f);
            });
        }
        float gy = y + 28, gh = bottom - gy;
        final float pw = 70, ph = 70;
        int cols = Math.max(1, (int) ((w + GAP) / (pw + GAP)));
        float realW = (w - (cols - 1) * GAP) / cols;
        float content = ((opts.size() + cols - 1) / cols) * (ph + GAP);
        pickScroll = Math.max(0, Math.min(Math.max(0, content - gh), pickScroll));
        String chosen = map.get(picking);
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) bottom);
        for (int i = 0; i < opts.size(); i++) {
            float tx = x + (i % cols) * (realW + GAP), ty = gy + (i / cols) * (ph + GAP) - pickScroll;
            if (ty + ph < gy || ty > bottom) continue;
            String p = opts.get(i);
            boolean on = p == null ? chosen == null : p.equals(chosen);
            boolean hv = inside(mx, my, tx, ty, realW, ph) && my >= gy;
            pointer |= hv;
            Draw.rrect(g, tx, ty, realW, ph, 4, Draw.withAlpha(on || hv ? Theme.ROW_HOVER : Theme.ROW, (on || hv ? 0.95f : 0.75f) * a));
            if (on) {
                Draw.ring(g, tx, ty, realW, ph, 4, Draw.withAlpha(Theme.accent(), a));
                badge(g, "In use", tx + 4, ty + 4, a);
            }
            float s = 40, ix = tx + realW / 2 - s / 2, iy = ty + 6;
            icon(g, picking, p, ix, iy, s, a);
            Draw.centered(g, fit(p == null ? "Vanilla" : shortName(p), 0.75f, realW - 6), tx + realW / 2, ty + ph - 14, 0.75f,
                    Draw.withAlpha(on ? Theme.TEXT : Theme.TEXT_DIM, a));
            String key = picking;
            hits.add(new Hit(tx, Math.max(gy, ty), realW, ph, () -> {
                if (linked) {
                    // same pack for every armor the pack covers (vanilla resets them all)
                    for (var c : ItemPacks.CATEGORIES) {
                        if (!isArmor(c.key())) continue;
                        if (p == null || c.key().equals(key) || packsFor(c.key()).contains(p)) ItemPacks.set(c.key(), p);
                    }
                } else {
                    ItemPacks.set(key, p);
                }
                picking = null;
                click(1.2f);
            }, null));
        }
        g.disableScissor();
        // clic hors des styles : rien (le panneau couvre toute la zone)
        hits.add(0, new Hit(x - 2, y - 2, w + 4, bottom - y + 4, () -> {}, null));
    }

    private static String count(int n) {
        return n >= 1000 ? String.format(Locale.ROOT, "%.1fk", n / 1000f) : String.valueOf(n);
    }

    private boolean chip(GuiGraphics g, int mx, int my, float a, String label, float x, float y, float w, boolean on, Runnable run) {
        boolean hv = inside(mx, my, x, y, w, 14);
        pointer |= hv && !on;
        Draw.rrect(g, x, y, w, 14, 7, Draw.withAlpha(on ? Theme.accent() : Theme.ROW_HOVER, (on || hv ? 1f : 0.7f) * a));
        Draw.centered(g, label, x + w / 2, y + 3.6f, 0.78f, Draw.withAlpha(on ? 0xFFFFFF : hv ? Theme.TEXT : Theme.TEXT_DIM, a));
        hits.add(new Hit(x, y, w, 14, run, null));
        return hv;
    }

    /** Search and the « Mine » filter apply to packs and folders alike. */
    private boolean shownEntry(String name, String author, boolean mine) {
        if (commMine && !mine) return false;
        if (search.isEmpty()) return true;
        String q = search.toLowerCase(Locale.ROOT);
        return name.toLowerCase(Locale.ROOT).contains(q) || author.toLowerCase(Locale.ROOT).contains(q);
    }

    /** Two-way switch drawn as one control (Packs / Folders). */
    private void segmented(GuiGraphics g, int mx, int my, float a, String[] labels, int on, float x, float y, float w, java.util.function.IntConsumer pick) {
        Draw.rrect(g, x, y, w, 16, 4, Draw.withAlpha(Theme.ROW, a));
        float iw = (w - 2) / labels.length;
        for (int i = 0; i < labels.length; i++) {
            float ix = x + 1 + i * iw;
            boolean sel = i == on, hv = !sel && inside(mx, my, ix, y + 1, iw, 14);
            pointer |= hv;
            if (sel) Draw.rrect(g, ix, y + 1, iw, 14, 3, Draw.withAlpha(Theme.ROW_HOVER, a));
            Draw.centered(g, labels[i], ix + iw / 2, y + 4.6f, 0.78f, Draw.withAlpha(sel || hv ? Theme.TEXT : Theme.TEXT_DIM, a));
            int at = i;
            hits.add(new Hit(ix, y + 1, iw, 14, () -> {
                if (at != on) pick.accept(at);
            }, null));
        }
    }

    /**
     * Community: one place to discover what players share. Packs or folders, then sort, « Mine » and search;
     * the main action on the right publishes (packs) or explains how to share a folder.
     */
    private void communityView(GuiGraphics g, int mx, int my, float a, float x, float y, float w, float bottom) {
        if (!communityAsked) {
            communityAsked = true;
            gg.aurora.CommunityPacks.refresh(newest);
        }
        if (viewing != null && commFolders && !publishing) {
            folderPage(g, mx, my, a, x, y, w, bottom);
            return;
        }
        Draw.text(g, "Community", x, y + 2, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, publishing ? (commFolders ? "Pick one of your folders to share its pack list" : "Pick one of your packs to publish")
                : commFolders ? "Pack lists shared by players. Turning one on downloads the packs it needs."
                : "Packs made by players. Download one, then turn it on.", x, y + 13, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        String act = publishing ? "Cancel" : commFolders ? "Share a folder" : "Publish a pack";
        float aw = Draw.width(act, 0.8f) + (publishing ? 20 : 26);
        if (publishing) ghost(g, mx, my, a, act, x + w - aw, y + 1, aw, () -> {
            publishing = false;
            scroll = 0;
            click(1.05f);
        });
        else primary(g, mx, my, a, act, Icons.SHARE, x + w - aw, y + 1, aw, () -> {
            click(1.05f);
            scroll = 0;
            publishing = true;
        });
        // controls: what, how sorted, whose, search
        float cy = y + 26;
        segmented(g, mx, my, a, new String[]{"Packs", "Folders"}, commFolders ? 1 : 0, x, cy, 110, i -> {
            commFolders = i == 1;
            publishing = false;
            scroll = 0;
            click(1.05f);
            if (commFolders && !sharedAsked) {
                sharedAsked = true;
                gg.aurora.PackProfiles.refresh(newest);
            }
        });
        float cx = x + 118;
        for (int i = 0; i < 2; i++) {
            boolean nw = i == 1;
            String label = nw ? "New" : "Popular";
            float cw = Draw.width(label, 0.78f) + 16;
            chip(g, mx, my, a, label, cx, cy + 1, cw, newest == nw, () -> {
                if (newest == nw) return;
                newest = nw;
                scroll = 0;
                click(1.05f);
                gg.aurora.CommunityPacks.refresh(nw);
                gg.aurora.PackProfiles.refresh(nw);
            });
            cx += cw + 4;
        }
        float mw = Draw.width("Mine", 0.78f) + 16;
        chip(g, mx, my, a, "Mine", cx + 6, cy + 1, mw, commMine, () -> {
            commMine = !commMine;
            scroll = 0;
            click(1.05f);
        });
        float sx = cx + mw + 16, sw = x + w - sx;
        if (sw > 60) {
            Draw.rrect(g, sx, cy + 1, sw, 14, 7, Draw.withAlpha(0x000000, 0.3f * a));
            if (searchFocus) Draw.ring(g, sx, cy + 1, sw, 14, 7, Draw.withAlpha(Theme.accent(), 0.8f * a));
            Draw.icon(g, Icons.SEARCH, sx + 8, cy + 8, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
            boolean caret = searchFocus && (System.currentTimeMillis() / 500) % 2 == 0;
            Draw.text(g, search.isEmpty() && !searchFocus ? "Search by name or player" : fit(search, 0.75f, sw - 22) + (caret ? "|" : ""), sx + 15, cy + 4.5f, 0.75f,
                    Draw.withAlpha(search.isEmpty() && !searchFocus ? Theme.TEXT_MUTED : Theme.TEXT, a));
            pointer |= inside(mx, my, sx, cy + 1, sw, 14);
            hits.add(new Hit(sx, cy + 1, sw, 14, () -> searchFocus = true, null));
        }
        float gy = cy + 24, gh = bottom - gy - 2;
        if (publishing) {
            if (commFolders) shareList(g, mx, my, a, x, gy, w, gh);
            else publishList(g, mx, my, a, x, gy, w, gh);
            return;
        }
        if (commFolders) {
            sharedProfiles(g, mx, my, a, x, gy, w, gh);
            return;
        }
        List<gg.aurora.CommunityPacks.Entry> list = new ArrayList<>();
        for (var e : gg.aurora.CommunityPacks.list) if (shownEntry(e.name, e.author, e.mine)) list.add(e);
        String state = gg.aurora.CommunityPacks.error;
        if (state == null && list.isEmpty()) {
            state = gg.aurora.CommunityPacks.loading ? "Loading packs…"
                    : !gg.aurora.CommunityPacks.list.isEmpty() ? "Nothing matches" + (search.isEmpty() ? "" : " « " + search + " »")
                    : "No packs yet. Publish the first one.";
        }
        if (state != null && list.isEmpty()) {
            Draw.centered(g, state, x + w / 2, gy + gh / 2 - 6, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        int cols = Math.max(1, (int) ((w + GAP) / (190 + GAP)));
        float cw = (w - GAP * (cols - 1)) / cols, ch = 50;
        float content = (list.size() + cols - 1) / cols * (ch + GAP);
        scroll = Math.max(0, Math.min(Math.max(0, content - gh), scroll));
        var selected = gg.aurora.PackProfiles.current();
        g.enableScissor((int) x - 2, (int) gy - 2, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < list.size(); i++) {
            float px = x + i % cols * (cw + GAP), py = gy + i / cols * (ch + GAP) - scroll;
            if (py + ch < gy || py > gy + gh) continue;
            var e = list.get(i);
            gg.aurora.CommunityPacks.seen(e);
            boolean inView = my >= gy && my < gy + gh;
            Draw.rrect(g, px, py, cw, ch, 6, Draw.withAlpha(inView && inside(mx, my, px, py, cw, ch) ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
            String pid = "file/" + gg.aurora.CommunityPacks.fileFor(e).getFileName();
            if (e.have) packIcon(g, pid, px + 7, py + 7, 26, a);
            else {
                Draw.rrect(g, px + 7, py + 7, 26, 26, 4, Draw.withAlpha(Theme.TILE, a));
                Draw.centered(g, e.name.substring(0, 1).toUpperCase(Locale.ROOT), px + 20, py + 16, 1f, Draw.withAlpha(Theme.TEXT_DIM, a));
            }
            float tw = cw - 40 - 8;
            Draw.text(g, fit(e.name, 0.85f, tw - 34), px + 40, py + 8, 0.85f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, fit("by " + e.author + (e.mine ? " (you)" : ""), 0.68f, tw - 34), px + 40, py + 19, 0.68f, Draw.withAlpha(Theme.TEXT_DIM, a));
            float sy = py + ch - 13;
            boolean lh = inView && inside(mx, my, px + 38, sy - 3, 30, 13);
            pointer |= lh;
            Draw.icon(g, Icons.HEART, px + 44, sy + 3, 7, Draw.withAlpha(e.liked ? 0xF0506E : lh ? Theme.TEXT : Theme.TEXT_DIM, a));
            Draw.text(g, count(e.likes), px + 50, sy, 0.68f, Draw.withAlpha(Theme.TEXT_DIM, a));
            hits.add(new Hit(px + 38, sy - 3, 30, 13, () -> {
                gg.aurora.CommunityPacks.like(e);
                click(e.liked ? 1.25f : 0.85f);
            }, null));
            Draw.icon(g, Icons.ARROW_DOWN, px + 76, sy + 3, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
            Draw.text(g, count(e.downloads), px + 82, sy, 0.68f, Draw.withAlpha(Theme.TEXT_DIM, a));
            boolean on = e.have && selected.contains(pid);
            String label = !e.have ? "Download" : on ? "On" : "Turn on";
            float bw = Draw.width(label, 0.78f) + 16, bx = px + cw - bw - 6;
            chip(g, mx, my, a, label, bx, py + ch - 19, bw, on, () -> {
                if (on) return;
                click(1.05f);
                Runnable turnOn = () -> {
                    gg.aurora.PackFix.fix(gg.aurora.CommunityPacks.fileFor(e)); // downloaded broken by an older version
                    List<String> next = new ArrayList<>(gg.aurora.PackProfiles.current());
                    next.add(pid); // on top: it wins over the packs already on
                    gg.aurora.PackProfiles.apply(next);
                };
                // downloading means wanting it: turned on right away, no second click
                if (!e.have) gg.aurora.CommunityPacks.download(e, () -> {
                    reloadPacks();
                    turnOn.run();
                });
                else turnOn.run();
            });
            String small = e.mine ? "Delete" : "Report";
            float rw = Draw.width(small, 0.68f) + 2, rx = px + cw - rw - 7;
            boolean rh = inView && inside(mx, my, rx, py + 6, rw, 9);
            pointer |= rh;
            Draw.text(g, small, rx, py + 7, 0.68f, Draw.withAlpha(rh ? Theme.TEXT : Theme.TEXT_MUTED, a));
            hits.add(new Hit(rx, py + 6, rw, 9, () -> confirmAction(e), null));
        }
        g.disableScissor();
    }

    // ===================================================================== profils de packs

    private void profilesView(GuiGraphics g, int mx, int my, float a, float x, float y, float w, float bottom) {
        Draw.text(g, "My folders", x, y + 2, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "A folder keeps your packs and item styles. One folder is on at a time: turning another on replaces it.", x, y + 13, 0.72f,
                Draw.withAlpha(Theme.TEXT_DIM, a));
        String save = "Save current setup";
        float pw = Draw.width(save, 0.8f) + 26;
        primary(g, mx, my, a, save, Icons.FOLDER, x + w - pw, y + 1, pw, this::newFolder);
        float gy = y + 30, gh = bottom - gy - 2;
        var list = gg.aurora.PackProfiles.all();
        if (list.isEmpty()) {
            float cy = gy + gh / 2 - 30;
            Draw.icon(g, Icons.FOLDER, x + w / 2, cy, 36, Draw.withAlpha(Theme.TEXT_MUTED, a));
            Draw.centered(g, "No folders yet", x + w / 2, cy + 26, 0.95f, Draw.withAlpha(Theme.TEXT, a));
            Draw.centered(g, "Choose packs and item styles, then press Save current setup to keep them here.", x + w / 2, cy + 39, 0.72f,
                    Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        String on = activeFolder();
        float col = 0;
        for (var f : list) col = Math.max(col, Math.min(3, folderPacks(f).size()));
        col = 24 + Math.max(0, col - 1) * 14;
        float rh = 40, step = rh + 6;
        scroll = Math.max(0, Math.min(Math.max(0, list.size() * step - 6 - gh), scroll));
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < list.size(); i++) {
            float ry = gy + i * step - scroll;
            if (ry + rh < gy || ry > gy + gh) continue;
            var f = list.get(i);
            boolean full = ry >= gy && ry + rh <= gy + gh, isOn = f.name().equals(on);
            Draw.rrect(g, x, ry, w, rh, 6, Draw.withAlpha(Theme.ROW, a));
            if (isOn) Draw.ring(g, x, ry, w, rh, 6, Draw.withAlpha(Theme.accent(), 0.8f * a));
            // actions, right to left: Delete, Share, Edit, then Turn on / Turn off (the main one)
            float bx = x + w - 10, by = ry + rh / 2 - 8;
            if (full) {
                bx = rowButton(g, mx, my, a, "Delete", bx, by, () -> confirmDelete(f));
                bx = rowButton(g, mx, my, a, "Share", bx, by, () -> confirmShare(f));
                bx = rowButton(g, mx, my, a, f.name().equals(editing) ? "Continue editing" : "Edit", bx, by, () -> edit(f));
                if (isOn) bx = rowButton(g, mx, my, a, "Turn off", bx, by, () -> {
                    click(0.9f);
                    gg.aurora.PackProfiles.turnOff(f);
                    applied = Settings.itemPacks;
                });
                else {
                    float tw = Draw.width("Turn on", 0.8f) + 26;
                    bx -= tw;
                    primary(g, mx, my, a, "Turn on", Icons.CHECK, bx, by, tw, () -> {
                        click(1.1f);
                        gg.aurora.PackProfiles.turnOn(f);
                        applied = Settings.itemPacks;
                    });
                }
            }
            stack(g, folderPacks(f), f.itemCount() > 0, x + 10, ry + 8, a);
            float tx = x + 10 + col + 12, tw = bx - tx - 12;
            if (naming && f.name().equals(openFolder)) {
                float iw = Math.min(tw, Math.max(80, Draw.width(nameInput, 0.9f) + 14));
                Draw.rrect(g, tx - 4, ry + 5, iw, 14, 3, Draw.withAlpha(0x000000, 0.35f * a));
                Draw.ring(g, tx - 4, ry + 5, iw, 14, 3, Draw.withAlpha(Theme.accent(), 0.8f * a));
                Draw.text(g, nameInput, tx, ry + 8.5f, 0.9f, Draw.withAlpha(Theme.TEXT, a));
                if ((System.currentTimeMillis() / 530) % 2 == 0) Draw.rect(g, tx + 0.5f + Draw.width(nameInput, 0.9f), ry + 7.5f, 0.8f, 9, Draw.withAlpha(0xFFFFFF, a));
                hits.add(new Hit(tx - 4, ry + 5, iw, 14, () -> naming = true, null));
                Draw.text(g, "Type a name, Enter to keep it", tx + iw + 6, ry + 9, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            } else {
                String name = fit(f.name(), 0.9f, tw - (isOn ? 44 : 14));
                float nw = Draw.width(name, 0.9f);
                boolean nh = my >= gy && my < gy + gh && inside(mx, my, tx - 3, ry + 5, nw + 16, 14);
                pointer |= nh;
                if (nh) Draw.rrect(g, tx - 3, ry + 5, nw + 16, 14, 3, Draw.withAlpha(Theme.ROW_HOVER, a));
                Draw.text(g, name, tx, ry + 9, 0.9f, Draw.withAlpha(Theme.TEXT, a));
                Draw.icon(g, Icons.PENCIL, tx + nw + 7, ry + 12, 6, Draw.withAlpha(nh ? Theme.TEXT : Theme.TEXT_MUTED, a));
                hits.add(new Hit(tx - 3, ry + 5, nw + 16, 14, () -> rename(f), null));
                if (isOn) badge(g, "On", tx + nw + 16, ry + 7.5f, a);
            }
            Draw.text(g, fit(summary(f), 0.72f, tw), tx, ry + 23, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
        g.disableScissor();
    }

    /** Button on a list row, placed left of bx. Returns its left edge minus the gap. */
    private float rowButton(GuiGraphics g, int mx, int my, float a, String label, float bx, float by, Runnable run) {
        float w = Draw.width(label, 0.78f) + 20;
        ghost(g, mx, my, a, label, bx - w, by, w, true, run);
        return bx - w - 6;
    }

    /** The folder turned on, or null. */
    private static String activeFolder() {
        for (var p : gg.aurora.PackProfiles.all()) if (gg.aurora.PackProfiles.isActive(p)) return p.name();
        return null;
    }

    /** « Pack A, Pack B · 23 item styles », the line that says what turning the folder on does. */
    private static String summary(gg.aurora.PackProfiles.Profile p) {
        List<String> ids = folderPacks(p), parts = new ArrayList<>(), names = new ArrayList<>();
        int missing = 0;
        for (String id : ids) {
            if (names.size() < 3) names.add(gg.aurora.PackProfiles.title(id));
            if (!gg.aurora.PackProfiles.present(id)) missing++;
        }
        if (!ids.isEmpty()) parts.add(String.join(", ", names) + (ids.size() > 3 ? " +" + (ids.size() - 3) : ""));
        int n = p.itemCount();
        if (n > 0) parts.add(n + (n == 1 ? " item style" : " item styles"));
        if (missing > 0) parts.add(missing + (missing == 1 ? " pack missing" : " packs missing"));
        return parts.isEmpty() ? "Vanilla textures, no pack" : String.join(" · ", parts);
    }

    /** Up to 3 overlapping pack icons (top pack in front), else an item or folder tile. Returns the width used. */
    private float stack(GuiGraphics g, List<String> ids, boolean items, float x, float y, float a) {
        float s = 24, off = 14;
        int n = Math.min(3, ids.size());
        if (n == 0) {
            Draw.rrect(g, x, y, s, s, 4, Draw.withAlpha(Theme.TILE, a));
            if (items) {
                g.pose().pushMatrix();
                g.pose().translate(x + 4, y + 4);
                g.renderItem(new ItemStack(net.minecraft.world.item.Items.END_CRYSTAL), 0, 0);
                g.pose().popMatrix();
            } else Draw.icon(g, Icons.FOLDER, x + s / 2, y + s / 2, 11, Draw.withAlpha(Theme.TEXT_MUTED, a));
            return s;
        }
        for (int k = n - 1; k >= 0; k--) packIcon(g, ids.get(k), x + k * off, y, s, a);
        return s + (n - 1) * off;
    }

    private static List<String> folderPacks(gg.aurora.PackProfiles.Profile p) {
        List<String> out = new ArrayList<>();
        for (String id : p.packs()) if (gg.aurora.PackProfiles.listed(id)) out.add(id);
        java.util.Collections.reverse(out);
        return out;
    }

    /** Keeps what is on now as a folder, then lets the player type its name in the list. */
    private void newFolder() {
        click(1.05f);
        var p = gg.aurora.PackProfiles.createFromCurrent();
        editing = null;
        community = byPack = false;
        profilesView = true;
        rename(p);
        scroll = 1e6f; // new folders go last
    }

    private void rename(gg.aurora.PackProfiles.Profile p) {
        openFolder = p.name();
        nameInput = p.name();
        naming = true;
    }

    /** Edit: the folder goes on, then By item changes it; Save changes or Cancel in the sidebar ends it. */
    private void edit(gg.aurora.PackProfiles.Profile p) {
        click(1.05f);
        // coming back to an edit keeps its unsaved changes
        if (!p.name().equals(editing) && (!gg.aurora.PackProfiles.isActive(p) || !p.items().equals(Settings.itemPacks))) gg.aurora.PackProfiles.turnOn(p);
        applied = Settings.itemPacks;
        editing = p.name();
        profilesView = community = byPack = naming = false;
        picking = null;
        scroll = sideScroll = 0;
    }

    private void endEdit(boolean save) {
        var p = editing == null ? null : gg.aurora.PackProfiles.find(editing);
        editing = null;
        if (p != null && save) {
            gg.aurora.PackProfiles.update(p, new gg.aurora.PackProfiles.Profile(p.name(), gg.aurora.PackProfiles.current(), Settings.itemPacks));
            Settings.activeFolder = p.name();
            Toasts.push(Icons.CHECK, p.name(), "Changes saved", false);
        } else if (p != null) {
            gg.aurora.PackProfiles.turnOn(p); // back to what the folder holds
            applied = Settings.itemPacks;
        }
        click(save ? 1.1f : 0.9f);
        profilesView = true;
        scroll = 0;
    }

    /** Commits the folder name being typed. */
    private void saveProfile() {
        naming = false;
        var p = openFolder == null ? null : gg.aurora.PackProfiles.find(openFolder);
        if (p != null) gg.aurora.PackProfiles.update(p, new gg.aurora.PackProfiles.Profile(nameInput, p.packs(), p.items()));
        openFolder = null;
    }

    private void confirmDelete(gg.aurora.PackProfiles.Profile p) {
        var title = net.minecraft.network.chat.Component.literal("Delete the folder « " + p.name() + " »?");
        var body = net.minecraft.network.chat.Component.literal("Only the folder goes: the packs stay in your resourcepacks folder.");
        minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            minecraft.setScreen(host());
            if (!ok) return;
            gg.aurora.PackProfiles.delete(p);
            if (p.name().equals(editing)) editing = null;
        }, title, body));
    }

    private void primary(GuiGraphics g, int mx, int my, float a, String label, String icon, float x, float y, float w, Runnable run) {
        boolean hv = inside(mx, my, x, y, w, 16);
        pointer |= hv;
        int bg = hv ? Draw.lerpColor(Theme.accent(), 0xFFFFFF, 0.12f) : Theme.accent();
        Draw.rrect(g, x, y, w, 16, 4, Draw.withAlpha(bg, a));
        Draw.icon(g, icon, x + 9, y + 8, 8, Draw.withAlpha(Theme.onAccent(), a));
        Draw.text(g, label, x + 17, y + 4.2f, 0.8f, Draw.withAlpha(Theme.onAccent(), a));
        hits.add(new Hit(x, y, w, 16, run, null));
    }

    private void ghost(GuiGraphics g, int mx, int my, float a, String label, float x, float y, float w, Runnable run) {
        ghost(g, mx, my, a, label, x, y, w, false, run);
    }

    /** onRow: drawn on a list row, so it needs its own lighter fill to read as a button. */
    private void ghost(GuiGraphics g, int mx, int my, float a, String label, float x, float y, float w, boolean onRow, Runnable run) {
        boolean hv = inside(mx, my, x, y, w, 16);
        pointer |= hv;
        Draw.rrect(g, x, y, w, 16, 4, Draw.withAlpha(onRow ? (hv ? 0x3D3D3D : 0x313131) : hv ? Theme.ROW_HOVER : Theme.ROW, a));
        Draw.centered(g, label, x + w / 2, y + 4.4f, 0.78f, Draw.withAlpha(Theme.TEXT, a));
        hits.add(new Hit(x, y, w, 16, run, null));
    }

    private static void overline(GuiGraphics g, String s, float x, float y, float a) {
        Draw.text(g, s.toUpperCase(Locale.ROOT), x, y, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    private static void badge(GuiGraphics g, String s, float x, float y, float a) {
        float w = Draw.width(s, 0.68f) + 10;
        // tinted, not solid: small text can land under the pill in the GUI batch, white stays readable either way
        Draw.rrect(g, x, y, w, 11, 5.5f, Draw.withAlpha(Theme.accent(), 0.3f * a));
        Draw.text(g, s, x + 5, y + 2.4f, 0.68f, Draw.withAlpha(Theme.TEXT, a));
    }

    /** pack.png of the pack, or its initial on a tile. */
    private static void packIcon(GuiGraphics g, String id, float x, float y, float s, float a) {
        var tex = gg.aurora.PackProfiles.icon(id);
        if (tex != null) {
            Draw.image(g, tex, x, y, s, s, 64, 64, 0, 0, 64, 64, Draw.withAlpha(0xFFFFFF, gg.aurora.PackProfiles.present(id) ? a : 0.4f * a));
            return;
        }
        Draw.rrect(g, x, y, s, s, 3, Draw.withAlpha(Theme.TILE, a));
        String t = gg.aurora.PackProfiles.title(id);
        Draw.centered(g, t.isEmpty() ? "?" : t.substring(0, 1).toUpperCase(Locale.ROOT), x + s / 2, y + s / 2 - 3.5f * s / 16, 0.8f * s / 16,
                Draw.withAlpha(Theme.TEXT_DIM, a));
    }

    private void confirmShare(gg.aurora.PackProfiles.Profile p) {
        var title = net.minecraft.network.chat.Component.literal("Share « " + p.name() + " »?");
        var body = net.minecraft.network.chat.Component.literal("Every Paranoia player will see this list of packs with your Minecraft name. "
                + "Packs that are in Community download by themselves for them; the others they need already."
                + (p.itemCount() > 0 ? " Its item styles are shared too, with the packs they use." : ""));
        minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            minecraft.setScreen(host());
            if (!ok) return;
            if (gg.aurora.CommunityPacks.list.isEmpty()) gg.aurora.CommunityPacks.refresh(false);
            gg.aurora.PackProfiles.publish(p, () -> minecraft.execute(() -> {
                profilesView = publishing = false;
                openFolder = null;
                community = commFolders = commMine = true;
                newest = true;
                gg.aurora.PackProfiles.refresh(true);
            }));
        }, title, body));
    }

    private void open(gg.aurora.PackProfiles.Shared s) {
        click(1.05f);
        viewing = s.id;
        scroll = 0;
        searchFocus = false;
    }

    /** Profile of a shared folder: who made it, its packs, and every item style drawn with its real texture. */
    private void folderPage(GuiGraphics g, int mx, int my, float a, float x, float y, float w, float bottom) {
        gg.aurora.PackProfiles.Shared s = null;
        for (var sh : gg.aurora.PackProfiles.shared) if (sh.id.equals(viewing)) s = sh;
        if (s == null) {
            // deleted, or gone after a refresh: back to the list once loading is over
            if (!gg.aurora.PackProfiles.loading) viewing = null;
            return;
        }
        var f = s;
        float bw = Draw.width("All folders", 0.78f) + 20;
        ghost(g, mx, my, a, "All folders", x, y + 1, bw, () -> {
            click(1.05f);
            viewing = null;
            scroll = 0;
        });
        float bx = x + w;
        String small = s.mine ? "Delete" : "Report";
        float sw = Draw.width(small, 0.78f) + 20;
        bx -= sw;
        ghost(g, mx, my, a, small, bx, y + 1, sw, () -> confirmShared(f));
        float kw = Draw.width("Save copy", 0.78f) + 20;
        bx -= kw + 6;
        ghost(g, mx, my, a, "Save copy", bx, y + 1, kw, () -> {
            click(1.05f);
            gg.aurora.PackProfiles.keep(f);
            Toasts.push(Icons.CHECK, "Saved in My folders", f.name + " (not turned on)", false);
        });
        float tw = Draw.width("Turn on", 0.8f) + 26;
        bx -= tw + 6;
        primary(g, mx, my, a, "Turn on", Icons.CHECK, bx, y + 1, tw, () -> {
            click(1.1f);
            gg.aurora.PackProfiles.use(f, this::reloadPacks);
        });

        List<String[]> packs = new ArrayList<>();
        for (String[] p : s.packs) if (gg.aurora.PackProfiles.listed(p[0])) packs.add(p);
        java.util.Collections.reverse(packs);
        List<String> ids = new ArrayList<>();
        for (String[] p : packs) ids.add(p[0]);
        Map<String, String> styles = ItemPacks.mapping(s.items);
        float hy = y + 26;
        float ix = x + stack(g, ids, !styles.isEmpty(), x, hy, a) + 10;
        Draw.text(g, fit(s.name, 1.15f, w - (ix - x)), ix, hy + 1, 1.15f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "by " + s.author + (s.mine ? " (you)" : "") + " · " + count(s.uses) + (s.uses == 1 ? " use" : " uses")
                + " · " + packs.size() + (packs.size() == 1 ? " pack" : " packs") + " · " + styles.size() + (styles.size() == 1 ? " item style" : " item styles"),
                ix, hy + 15, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));

        float gy = hy + 36, gh = bottom - gy - 2;
        // packs the item styles use that are not here yet: the gallery can only draw files on this computer
        int missing = 0, lost = 0;
        for (String[] p : s.itemPacks) {
            if (gg.aurora.PackProfiles.here(p[0])) continue;
            if (p[1] != null) missing++;
            else lost++;
        }
        float packRows = packs.isEmpty() ? 14 : (float) Math.ceil(packs.size() / (double) Math.max(1, (int) (w / 180))) * 22;
        int cols = Math.max(1, (int) ((w + GAP) / (TW + GAP)));
        float realW = (w - (cols - 1) * GAP) / cols;
        float galleryH = styles.isEmpty() ? 16 : ((styles.size() + cols - 1) / cols) * (TH + GAP);
        float content = 14 + packRows + 10 + 14 + (missing + lost > 0 ? 22 : 0) + galleryH;
        scroll = Math.max(0, Math.min(Math.max(0, content - gh), scroll));
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) (gy + gh));
        float cy = gy - scroll;

        overline(g, "Packs", x, cy, a);
        cy += 14;
        if (packs.isEmpty()) {
            Draw.text(g, "None: only item styles, on top of vanilla textures", x, cy, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        } else {
            int per = Math.max(1, (int) (w / 180));
            float pw = (w - (per - 1) * 6) / per;
            for (int i = 0; i < packs.size(); i++) {
                String[] p = packs.get(i);
                float px = x + (i % per) * (pw + 6), py = cy + (i / per) * 22;
                Draw.rrect(g, px, py, pw, 18, 4, Draw.withAlpha(Theme.ROW, a));
                packIcon(g, p[0], px + 2, py + 1, 16, a);
                boolean have = gg.aurora.PackProfiles.present(p[0]);
                String state = have ? "" : p[1] != null ? "downloads when turned on" : "not in Community";
                float sw2 = state.isEmpty() ? 0 : Draw.width(state, 0.68f) + 8;
                Draw.text(g, fit(gg.aurora.PackProfiles.title(p[0]), 0.75f, pw - 26 - sw2), px + 23, py + 5, 0.75f, Draw.withAlpha(Theme.TEXT, a));
                if (!state.isEmpty()) Draw.text(g, state, px + pw - sw2, py + 5.5f, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            }
        }
        cy += packRows + 10;

        overline(g, "Item styles", x, cy, a);
        cy += 14;
        if (missing + lost > 0) {
            String note = missing > 0 ? missing + (missing == 1 ? " pack isn't" : " packs aren't") + " on your computer: those items show vanilla for now."
                    : lost + (lost == 1 ? " pack isn't" : " packs aren't") + " in Community: those items show vanilla.";
            Draw.text(g, fit(note, 0.72f, w - 150), x, cy + 4, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (missing > 0 && gg.aurora.PackProfiles.busy) {
                Draw.text(g, "Downloading…", x + w - Draw.width("Downloading…", 0.75f), cy + 4, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
            } else if (missing > 0) {
                float dw = Draw.width("Download to preview", 0.78f) + 20;
                ghost(g, mx, my, a, "Download to preview", x + w - dw, cy, dw, () -> {
                    click(1.05f);
                    gg.aurora.PackProfiles.preview(f, () -> {
                    });
                });
            }
            cy += 22;
        }
        if (styles.isEmpty()) {
            Draw.text(g, "None: this folder only changes packs", x, cy, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        } else {
            int i = 0;
            for (var e : styles.entrySet()) {
                float tx = x + (i % cols) * (realW + GAP), ty = cy + (i / cols) * (TH + GAP);
                i++;
                if (ty + TH < gy || ty > gy + gh) continue;
                boolean have = gg.aurora.PackProfiles.here(e.getValue());
                Draw.rrect(g, tx, ty, realW, TH, 4, Draw.withAlpha(Theme.ROW, 0.75f * a));
                icon(g, e.getKey(), have ? e.getValue() : null, tx + realW / 2 - 16, ty + 8, 32, a);
                Draw.text(g, fit(nameOf(e.getKey()), 0.75f, realW - 8), tx + 5, ty + TH - 22, 0.75f, Draw.withAlpha(Theme.TEXT, a));
                Draw.text(g, fit(have ? shortName(e.getValue()) : "Not downloaded", 0.7f, realW - 8), tx + 5, ty + TH - 12, 0.7f,
                        Draw.withAlpha(have ? Theme.TEXT_DIM : Theme.TEXT_MUTED, a));
            }
        }
        g.disableScissor();
    }

    private void sharedProfiles(GuiGraphics g, int mx, int my, float a, float x, float gy, float w, float gh) {
        if (!sharedAsked) {
            sharedAsked = true;
            gg.aurora.PackProfiles.refresh(false);
        }
        List<gg.aurora.PackProfiles.Shared> list = new ArrayList<>();
        for (var sh : gg.aurora.PackProfiles.shared) if (shownEntry(sh.name, sh.author, sh.mine)) list.add(sh);
        String state = gg.aurora.PackProfiles.error;
        if (state == null && list.isEmpty()) state = gg.aurora.PackProfiles.loading ? "Loading folders…"
                : !gg.aurora.PackProfiles.shared.isEmpty() ? "Nothing matches" + (search.isEmpty() ? "" : " « " + search + " »")
                : "No shared folder yet. Open one of yours and share it.";
        if (state != null && list.isEmpty()) {
            Draw.centered(g, state, x + w / 2, gy + gh / 2 - 6, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        float rh = 40, step = rh + 6;
        scroll = Math.max(0, Math.min(Math.max(0, list.size() * step - 6 - gh), scroll));
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < list.size(); i++) {
            float ry = gy + i * step - scroll;
            if (ry + rh < gy || ry > gy + gh) continue;
            var s = list.get(i);
            boolean full = ry >= gy && ry + rh <= gy + gh;
            float top = Math.max(gy, ry), seen = Math.min(gy + gh, ry + rh) - top;
            boolean rowHv = inside(mx, my, x, top, w, seen);
            pointer |= rowHv;
            Draw.rrect(g, x, ry, w, rh, 6, Draw.withAlpha(rowHv ? Theme.ROW_HOVER : Theme.ROW, a));
            hits.add(new Hit(x, top, w, seen, () -> open(s), null));
            List<String> ids = new ArrayList<>(), names = new ArrayList<>();
            int unavailable = 0;
            for (String[] p : s.packs) {
                if (!gg.aurora.PackProfiles.listed(p[0])) continue;
                ids.add(p[0]);
                if (!gg.aurora.PackProfiles.present(p[0]) && p[1] == null) unavailable++;
            }
            // stored bottom first, shown top first
            java.util.Collections.reverse(ids);
            for (String id : ids) if (names.size() < 3) names.add(gg.aurora.PackProfiles.title(id));
            float bx = x + w - 10, by = ry + rh / 2 - 8;
            if (full) {
                String small = s.mine ? "Delete" : "Report";
                float sw = Draw.width(small, 0.78f) + 20;
                bx -= sw;
                ghost(g, mx, my, a, small, bx, by, sw, true, () -> confirmShared(s));
                float kw = Draw.width("Save copy", 0.78f) + 20;
                bx -= kw + 6;
                ghost(g, mx, my, a, "Save copy", bx, by, kw, true, () -> {
                    click(1.05f);
                    gg.aurora.PackProfiles.keep(s);
                    Toasts.push(Icons.CHECK, "Saved in My folders", s.name + " (not turned on)", false);
                });
                float vw = Draw.width("View", 0.78f) + 20;
                bx -= vw + 6;
                ghost(g, mx, my, a, "View", bx, by, vw, true, () -> open(s));
                float tw = Draw.width("Turn on", 0.8f) + 26;
                bx -= tw + 6;
                primary(g, mx, my, a, "Turn on", Icons.CHECK, bx, by, tw, () -> {
                    click(1.1f);
                    gg.aurora.PackProfiles.use(s, this::reloadPacks);
                });
            }
            float tx = x + 10 + Math.max(24 + 2 * 14, stack(g, ids, !s.items.isEmpty(), x + 10, ry + 8, a)) + 12, tw = bx - tx - 12;
            String head = fit(s.name, 0.9f, tw * 0.6f);
            Draw.text(g, head, tx, ry + 9, 0.9f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, fit("by " + s.author + (s.mine ? " (you)" : "") + " · " + count(s.uses) + (s.uses == 1 ? " use" : " uses"), 0.72f,
                    tw - Draw.width(head, 0.9f) - 8), tx + Draw.width(head, 0.9f) + 8, ry + 10, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            int styles = ItemPacks.mapping(s.items).size();
            String line = ids.isEmpty() ? (styles > 0 ? "" : "Vanilla textures, no pack") : String.join(", ", names) + (ids.size() > 3 ? " +" + (ids.size() - 3) : "");
            if (styles > 0) line += (line.isEmpty() ? "" : " · ") + styles + (styles == 1 ? " item style" : " item styles");
            if (unavailable > 0) line += " · " + unavailable + (unavailable == 1 ? " pack you can't get here" : " packs you can't get here");
            Draw.text(g, fit(line, 0.72f, tw), tx, ry + 23, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
        g.disableScissor();
    }

    /** Community « Share a folder »: the player's folders, one click to share. */
    private void shareList(GuiGraphics g, int mx, int my, float a, float x, float gy, float w, float gh) {
        var list = gg.aurora.PackProfiles.all();
        if (list.isEmpty()) {
            Draw.centered(g, "You have no folders yet. Save your setup in My folders first.", x + w / 2, gy + gh / 2 - 6, 0.85f,
                    Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        float col = 0;
        for (var f : list) col = Math.max(col, Math.min(3, folderPacks(f).size()));
        col = 24 + Math.max(0, col - 1) * 14;
        float rh = 40, step = rh + 6;
        scroll = Math.max(0, Math.min(Math.max(0, list.size() * step - 6 - gh), scroll));
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < list.size(); i++) {
            float ry = gy + i * step - scroll;
            if (ry + rh < gy || ry > gy + gh) continue;
            var f = list.get(i);
            boolean hv = my >= gy && my < gy + gh && inside(mx, my, x, ry, w, rh);
            pointer |= hv;
            Draw.rrect(g, x, ry, w, rh, 6, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, a));
            stack(g, folderPacks(f), f.itemCount() > 0, x + 10, ry + 8, a);
            float tx = x + 10 + col + 12, sw = Draw.width("Share", 0.78f) + 20, tw = w - (tx - x) - sw - 22;
            Draw.text(g, fit(f.name(), 0.9f, tw), tx, ry + 9, 0.9f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, fit(summary(f), 0.72f, tw), tx, ry + 23, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
            hits.add(new Hit(x, Math.max(gy, ry), w, Math.min(ry + rh, gy + gh) - Math.max(gy, ry), () -> confirmShare(f), null));
            if (ry >= gy && ry + rh <= gy + gh) ghost(g, mx, my, a, "Share", x + w - 10 - sw, ry + rh / 2 - 8, sw, true, () -> confirmShare(f));
        }
        g.disableScissor();
    }

    private void confirmShared(gg.aurora.PackProfiles.Shared s) {
        var title = net.minecraft.network.chat.Component.literal((s.mine ? "Delete « " : "Report « ") + s.name + " »?");
        var body = net.minecraft.network.chat.Component.literal(s.mine ? "It disappears from Community for everyone. Your own folder stays."
                : "Use this for offensive or broken folders. It is hidden after several reports.");
        minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            minecraft.setScreen(host());
            if (!ok) return;
            if (s.mine) gg.aurora.PackProfiles.delete(s, () -> gg.aurora.PackProfiles.refresh(newest));
            else gg.aurora.PackProfiles.report(s);
        }, title, body));
    }

    private void confirmAction(gg.aurora.CommunityPacks.Entry e) {
        var title = net.minecraft.network.chat.Component.literal((e.mine ? "Delete « " : "Report « ") + e.name + " »?");
        var body = net.minecraft.network.chat.Component.literal(e.mine ? "It will disappear for everyone, likes and downloads included."
                : "Use this for stolen, offensive or broken packs. It is hidden after several reports.");
        minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            minecraft.setScreen(host());
            if (!ok) return;
            if (e.mine) gg.aurora.CommunityPacks.delete(e, () -> gg.aurora.CommunityPacks.refresh(newest));
            else gg.aurora.CommunityPacks.report(e);
        }, title, body));
    }

    public void debugCommunity() {
        community = true;
    }

    public void debugCommunity(boolean folders, boolean sharing) {
        community = true;
        commFolders = folders;
        publishing = sharing;
    }

    public void debugView(String id) {
        community = commFolders = true;
        viewing = id;
    }

    public void debugFolders() {
        profilesView = true;
    }

    public void debugPick(String key) {
        picking = key;
    }

    public void debugEdit(String name) {
        edit(gg.aurora.PackProfiles.find(name));
    }

    private void reloadPacks() {
        packs.clear();
        packs.addAll(ItemPacks.available());
        scan();
    }

    private void publishList(GuiGraphics g, int mx, int my, float a, float x, float gy, float w, float gh) {
        List<String> zips = new ArrayList<>();
        for (String p : packs) if (p.toLowerCase(Locale.ROOT).endsWith(".zip")) zips.add(p);
        if (zips.isEmpty()) {
            Draw.centered(g, "Put a .zip pack in the resourcepacks folder first", x + w / 2, gy + gh / 2 - 6, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        Draw.text(g, "Pick the pack to share", x, gy, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
        float ly = gy + 12, lh = gh - 12, rh = 20;
        scroll = Math.max(0, Math.min(Math.max(0, zips.size() * (rh + 3) - lh), scroll));
        g.enableScissor((int) x - 2, (int) ly, (int) (x + w + 2), (int) (ly + lh));
        for (int i = 0; i < zips.size(); i++) {
            float ry = ly + i * (rh + 3) - scroll;
            if (ry + rh < ly || ry > ly + lh) continue;
            String p = zips.get(i);
            boolean hv = inside(mx, my, x, ry, w, rh) && my >= ly && my < ly + lh;
            pointer |= hv;
            Draw.rrect(g, x, ry, w, rh, 5, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
            Draw.text(g, fit(shortName(p), 0.85f, w - 16), x + 8, ry + 6, 0.85f, Draw.withAlpha(Theme.TEXT, a));
            hits.add(new Hit(x, ry, w, rh, () -> confirmPublish(p), null));
        }
        g.disableScissor();
    }

    private void confirmPublish(String pack) {
        String file = pack.startsWith("file/") ? pack.substring(5) : pack;
        var title = net.minecraft.network.chat.Component.literal("Publish « " + shortName(pack) + " »?");
        var body = net.minecraft.network.chat.Component.literal("Every Paranoia player will be able to download it, with your Minecraft name on it. "
                + "Only publish a pack you made or have the right to share.");
        minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            minecraft.setScreen(host());
            if (!ok) return;
            gg.aurora.CommunityPacks.publish(file, () -> {
                publishing = false;
                newest = true;
                gg.aurora.CommunityPacks.refresh(true);
            });
        }, title, body));
    }

    private void packView(GuiGraphics g, int mx, int my, float a, Map<String, String> map, float x, float y, float w, float bottom) {
        if (packs.isEmpty()) {
            Draw.centered(g, "Put packs in the resourcepacks folder", x + w / 2, y + 40, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            return;
        }
        packIndex = Math.max(0, Math.min(packs.size() - 1, packIndex));
        String pack = packs.get(packIndex);
        Set<String> cov = coverage.get(pack);
        float gy = header(g, mx, my, a, fit(shortName(pack), 1f, w - 170),
                cov == null ? "Scanning pack…" : cov.size() + " items in this pack · click: apply / remove", x, y, w);
        if (cov == null) return;
        List<String> keys = new ArrayList<>();
        for (ItemPacks.Category c : ItemPacks.CATEGORIES) if (cov.contains(c.key()) && matches(c.key())) keys.add(c.key());
        int cols = Math.max(1, (int) ((w + GAP) / (TW + GAP)));
        float realW = (w - (cols - 1) * GAP) / cols;
        float content = ((keys.size() + cols - 1) / cols) * (TH + GAP);
        float gh = bottom - gy - 12;
        scroll = Math.max(0, Math.min(Math.max(0, content - gh), scroll));
        PackResources r = pack(pack);
        g.enableScissor((int) x - 2, (int) gy - 2, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < keys.size(); i++) {
            float tx = x + (i % cols) * (realW + GAP), ty = gy + (i / cols) * (TH + GAP) - scroll;
            if (ty + TH < gy || ty > gy + gh) continue;
            String key = keys.get(i);
            boolean applied = pack.equals(map.get(key));
            boolean hv = inside(mx, my, tx, ty, realW, TH) && my < gy + gh;
            pointer |= hv;
            Draw.rrect(g, tx, ty, realW, TH, 4, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, (hv ? 0.95f : 0.75f) * a));
            if (applied) Draw.rrect(g, tx, ty + TH - 2, realW, 2, 1, Draw.withAlpha(Theme.accent(), a));
            icon(g, key, pack, tx + realW / 2 - 16, ty + 8, 32, a);
            Draw.text(g, fit(nameOf(key), 0.75f, realW - 8), tx + 5, ty + TH - 22, 0.75f, Draw.withAlpha(Theme.TEXT, a));
            String other = map.get(key);
            String state = applied ? "Applied" : other == null ? "Vanilla" : fit(shortName(other), 0.68f, realW - 8);
            Draw.text(g, state, tx + 5, ty + TH - 12, 0.68f, Draw.withAlpha(applied ? Theme.accent() : Theme.TEXT_MUTED, a));
            hits.add(new Hit(tx, Math.max(gy, ty), realW, Math.min(TH, gy + gh - ty), () -> {
                ItemPacks.set(key, applied ? null : pack);
                click(applied ? 0.9f : 1.2f);
            }, () -> {
                ItemPacks.set(key, null);
                click(0.85f);
            }));
        }
        g.disableScissor();
        if (keys.isEmpty()) Draw.centered(g, "This pack changes no item in the catalog", x + w / 2, gy + 30, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float bx = x, by = bottom - 11;
        button(g, mx, my, a, bx, by, 120, "Apply all", () -> {
            for (String k : keys) ItemPacks.set(k, pack);
            click(1.2f);
        });
    }

    private static boolean isArmor(String key) {
        return key.endsWith("_armor");
    }

    private static boolean isCrystal(String key) {
        return key.equals("cat:crystal");
    }

    /**
     * Tile picture. No pack = the real vanilla texture (never whatever happens to be loaded), so a label
     * and its picture always agree. Crystals and armor show the entity, not the item.
     */
    private void icon(GuiGraphics g, String key, String pack, float x, float y, float s, float a) {
        Identifier first = ItemPacks.itemsOf(key).isEmpty() ? null : ItemPacks.itemsOf(key).get(0);
        String name = pack == null ? ItemPacks.VANILLA : pack;
        PackResources r = pack(name);
        if (first != null && r != null && (isArmor(key) || isCrystal(key))) {
            // armor: a real armor stand wearing the pack's textures, exactly like the vanilla preview
            if (isArmor(key) && minecraft.level != null && entity(g, key, name, r, first, x, y, s)) return;
            // crystal: the real spinning 3D crystal on every card, each with its own pack texture
            if (isCrystal(key) && minecraft.level != null) {
                Identifier f = ItemPacks.entityFiles(first).get(0);
                Identifier tex = ItemPacks.load(name, r, f);
                if (tex == null) tex = ItemPacks.load(ItemPacks.VANILLA, pack(ItemPacks.VANILLA), f);
                if (tex != null && entity(g, key, null, null, null, x, y, s, tex)) return;
            }
            // already applied: the real 3D entity with the loaded textures
            String loaded = ItemPacks.mapping(applied).get(key);
            boolean live = java.util.Objects.equals(loaded, pack) && minecraft.level != null;
            if (live && entity(g, key, null, null, null, x, y, s)) return;
            if (isArmor(key) ? mannequin(g, name, r, first, x, y, s, a) : crystal(g, name, r, first, x, y, s, a)) return;
        }
        if (first != null && r != null && blockFaces(g, key, name, r, x + s / 2, y + s / 2, s * 0.5f, a)) return;
        Identifier tex = r == null || first == null ? null : ItemPacks.previewTexture(name, r, first);
        if (tex == null) {
            g.pose().pushMatrix();
            g.pose().translate(x + (s - 32) / 2, y + (s - 32) / 2);
            g.pose().scale(2, 2);
            g.renderItem(iconOf(key), 0, 0);
            g.pose().popMatrix();
            return;
        }
        if (iconOf(key).getItem() instanceof net.minecraft.world.item.BlockItem && !ItemPacks.flatBlock(first)) cube(g, tex, x + s / 2, y + s / 2, s * 0.5f, a);
        else picture(g, tex, x, y, s, a);
    }

    /** Draws a loaded texture, playing its animation if it has one. */
    private void picture(GuiGraphics g, Identifier tex, float x, float y, float s, float a) {
        int[] i = ItemPacks.info(tex);
        if (i == null) {
            Draw.image(g, tex, x, y, s, s, 1, 1, 0, 0, 1, 1, Draw.withAlpha(0xFFFFFF, a));
            return;
        }
        int frame = i[2] <= 1 ? 0 : (int) (System.currentTimeMillis() / (50L * i[3]) % i[2]);
        Draw.image(g, tex, x, y, s, s, i[0], i[1] * i[2], 0, frame * i[1], i[0], i[1], Draw.withAlpha(0xFFFFFF, a));
    }

    private final Map<String, net.minecraft.world.entity.Entity> entities = new HashMap<>();

    /**
     * Real entity in the tile (armor stand with the full set, end crystal). False if it can't be built.
     * With a pack, the armor pieces point to a preview equipment asset built from that pack's textures
     * (vanilla asset if the pack has none for this armor, so the tile still shows the real thing).
     */
    private boolean entity(GuiGraphics g, String key, String packName, PackResources r, Identifier first, float x, float y, float s) {
        return entity(g, key, packName, r, first, x, y, s, null);
    }

    private boolean entity(GuiGraphics g, String key, String packName, PackResources r, Identifier first, float x, float y, float s, Identifier crystalTex) {
        net.minecraft.resources.ResourceKey<net.minecraft.world.item.equipment.EquipmentAsset> asset =
                packName == null || r == null || first == null ? null : ItemPacks.previewAsset(packName, r, first);
        if (packName != null && asset == null && !ItemPacks.VANILLA.equals(packName)) return false;
        try {
            var e = entities.computeIfAbsent(packName == null ? key : key + "|" + packName, k -> {
                if (isCrystal(key)) return new net.minecraft.world.entity.boss.enderdragon.EndCrystal(minecraft.level, 0, 0, 0);
                var st = new net.minecraft.world.entity.decoration.ArmorStand(minecraft.level, 0, 0, 0);
                for (Identifier id : ItemPacks.itemsOf(key)) {
                    ItemStack it = new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(id));
                    var eq = it.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
                    if (eq == null) continue;
                    if (asset != null) {
                        it.set(net.minecraft.core.component.DataComponents.EQUIPPABLE,
                                net.minecraft.world.item.equipment.Equippable.builder(eq.slot()).setAsset(asset).setEquipSound(eq.equipSound()).build());
                    }
                    st.setItemSlot(eq.slot(), it);
                }
                return st;
            });
            var render = minecraft.getEntityRenderDispatcher().getRenderer(e);
            var state = render.createRenderState(e, 1f);
            if (crystalTex != null) ItemPacks.CRYSTAL_PREVIEW.put(state, crystalTex);
            state.lightCoords = 0xF000F0;
            state.shadowPieces.clear();
            state.outlineColor = 0;
            state.ageInTicks = (System.currentTimeMillis() % 100000L) / 50f;
            float height = isCrystal(key) ? 2f : 2.1f;
            if (state instanceof net.minecraft.client.renderer.entity.state.LivingEntityRenderState l) {
                l.bodyRot = 200;
                l.yRot = 0;
                l.xRot = 0;
            }
            var rot = new org.joml.Quaternionf().rotateZ((float) Math.PI);
            Draw.entity3d(g, state, s / height, new org.joml.Vector3f(0, height / 2, 0), rot, null,
                    Math.round(x), Math.round(y), Math.round(x + s), Math.round(y + s));
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** Pack preview of a full armor set: front view on a small stand, drawn from the worn textures. */
    private boolean mannequin(GuiGraphics g, String name, PackResources r, Identifier first, float x, float y, float s, float a) {
        var files = ItemPacks.entityFiles(first);
        if (files.size() < 2) return false;
        Identifier body = ItemPacks.load(name, r, files.get(0)), legs = ItemPacks.load(name, r, files.get(1));
        if (body == null) {
            PackResources van = pack(ItemPacks.VANILLA);
            body = ItemPacks.load(ItemPacks.VANILLA, van, files.get(0));
            legs = ItemPacks.load(ItemPacks.VANILLA, van, files.get(1));
        }
        if (body == null) return false;
        float k = s / 44f, ox = x + s / 2 - 1 * k, oy = y + s * 0.5f - 15 * k;
        int tint = first.getPath().contains("leather") ? 0xA06540 : 0xFFFFFF;
        // painter's order for a three-quarter view from the front right
        box(g, STAND, 64, 64, ox, oy, k, -6, 31, -6, 12, 1, 12, 0, 32, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, -3, 20, -1, 2, 11, 2, 8, 0, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, 1, 20, -1, 2, 11, 2, 40, 16, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, -4, 18, -1, 8, 2, 2, 0, 48, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, -6, 8, -1.5f, 12, 3, 3, 0, 26, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, -1, 1, -1, 2, 7, 2, 0, 0, 0xFFFFFF, a);
        int tw = texW(body), th = texH(body);
        box(g, body, tw, th, ox, oy, k, -9, 7, -3, 6, 14, 6, 40, 16, 4, 12, 4, tint, a);
        if (legs != null) {
            int lw = texW(legs), lh = texH(legs);
            box(g, legs, lw, lh, ox, oy, k, -4.5f, 19.5f, -2.5f, 5, 13, 5, 0, 16, 4, 12, 4, tint, a);
            box(g, legs, lw, lh, ox, oy, k, -0.5f, 19.5f, -2.5f, 5, 13, 5, 0, 16, 4, 12, 4, tint, a);
        }
        box(g, body, tw, th, ox, oy, k, -5, 19, -3, 6, 14, 6, 0, 16, 4, 12, 4, tint, a);
        box(g, body, tw, th, ox, oy, k, -1, 19, -3, 6, 14, 6, 0, 16, 4, 12, 4, tint, a);
        box(g, body, tw, th, ox, oy, k, -5, 7, -3, 10, 14, 6, 16, 16, 8, 12, 4, tint, a);
        box(g, body, tw, th, ox, oy, k, 3, 7, -3, 6, 14, 6, 40, 16, 4, 12, 4, tint, a);
        box(g, body, tw, th, ox, oy, k, -5, -1, -5, 10, 10, 10, 0, 0, 8, 8, 8, tint, a);
        return true;
    }

    private static final Identifier STAND = Identifier.withDefaultNamespace("textures/entity/armorstand/wood.png");
    /** Screen axes of the three-quarter view: x to the right, y down, z towards the viewer. */
    private static final float EXX = 0.87f, EXY = 0.17f, EZX = -0.5f, EZY = 0.3f;

    private static int texW(Identifier t) {
        int[] i = ItemPacks.info(t);
        return i == null ? 64 : i[0];
    }

    private static int texH(Identifier t) {
        int[] i = ItemPacks.info(t);
        return i == null ? 32 : i[1];
    }

    private void box(GuiGraphics g, Identifier tex, int tw, int th, float ox, float oy, float k, float x, float y, float z, float w, float h, float d,
                     int u, int v, int tint, float a) {
        box(g, tex, tw, th, ox, oy, k, x, y, z, w, h, d, u, v, (int) w, (int) h, (int) d, tint, a);
    }

    /** A model cube: position and size in model pixels, then its texture net (inflated cubes keep their net). */
    private void box(GuiGraphics g, Identifier tex, int tw, int th, float ox, float oy, float k, float x, float y, float z, float w, float h, float d,
                     int u, int v, int nw, int nh, int nd, int tint, float a) {
        float q = tw / 64f;
        float x1 = x + w, z1 = z + d;
        // right side, top, front: the three faces this view shows
        face(g, tex, tw, th, ox + k * (x1 * EXX + z1 * EZX), oy + k * (x1 * EXY + z1 * EZY + y), -EZX * k, -EZY * k, 0, k, d, h,
                u * q, (v + nd) * q, nd * q, nh * q, tint, 0.68f, a);
        face(g, tex, tw, th, ox + k * (x * EXX + z * EZX), oy + k * (x * EXY + z * EZY + y), EXX * k, EXY * k, EZX * k, EZY * k, w, d,
                (u + nd) * q, v * q, nw * q, nd * q, tint, 1f, a);
        face(g, tex, tw, th, ox + k * (x * EXX + z1 * EZX), oy + k * (x * EXY + z1 * EZY + y), EXX * k, EXY * k, 0, k, w, h,
                (u + nd) * q, (v + nd) * q, nw * q, nh * q, tint, 0.86f, a);
    }

    private void face(GuiGraphics g, Identifier tex, int tw, int th, float px, float py, float ax, float ay, float bx, float by, float w, float h,
                      float u, float v, float uw, float vh, int tint, float shade, float a) {
        g.pose().pushMatrix();
        g.pose().translate(px, py);
        g.pose().mul(new org.joml.Matrix3x2f(ax, ay, bx, by, 0, 0));
        int r = Math.round((tint >> 16 & 255) * shade), gr = Math.round((tint >> 8 & 255) * shade), b = Math.round((tint & 255) * shade);
        Draw.image(g, tex, 0, 0, w, h, tw, th, u, v, uw, vh, Draw.withAlpha(r << 16 | gr << 8 | b, a));
        g.pose().popMatrix();
    }

    /** Pack preview of the crystal: its entity texture on a cube over the bedrock base. */
    private boolean crystal(GuiGraphics g, String name, PackResources r, Identifier first, float x, float y, float s, float a) {
        Identifier f = ItemPacks.entityFiles(first).get(0);
        Identifier tex = ItemPacks.load(name, r, f);
        if (tex == null) tex = ItemPacks.load(ItemPacks.VANILLA, pack(ItemPacks.VANILLA), f);
        if (tex == null) return false;
        float c = s * 0.34f, cx = x + s / 2, cy = y + s * 0.5f;
        int[] i = ItemPacks.info(tex);
        float q = i == null ? 1 : i[0] / 64f;
        int tw = i == null ? 64 : i[0], th = i == null ? 32 : i[1];
        // each face its own square of the box layout: glass frame (u 0) around the rune core (u 32)
        float[][] uv = {{8, 0}, {0, 8}, {8, 8}};
        for (int k = 0; k < 3; k++) {
            float[] fc = FACES[k];
            face(g, cx, cy, c, fc);
            int v = shade(fc, a);
            Draw.image(g, tex, c * 0.2f, c * 0.2f, c * 0.6f, c * 0.6f, tw, th, (uv[k][0] + 32) * q, uv[k][1] * q, 8 * q, 8 * q, v);
            Draw.image(g, tex, 0, 0, c, c, tw, th, uv[k][0] * q, uv[k][1] * q, 8 * q, 8 * q, v);
            g.pose().popMatrix();
        }
        return true;
    }

    /** Isometric faces: shear matrix, offset from the centre (in radii) and shading. Top, left, right. */
    private static final float[][] FACES = {{1, 0.5f, -1, 0.5f, 0, -1, 1f}, {1, 0.5f, 0, 1, -1, -0.5f, 0.62f}, {1, -0.5f, 0, 1, 0, 0, 0.8f}};

    /** Pushes the pose of one cube face; draw in 0..r then pop. */
    private static void face(GuiGraphics g, float cx, float cy, float r, float[] f) {
        g.pose().pushMatrix();
        g.pose().translate(cx + f[4] * r, cy + f[5] * r);
        g.pose().mul(new org.joml.Matrix3x2f(f[0], f[1], f[2], f[3], 0, 0));
    }

    private static int shade(float[] f, float a) {
        int c = Math.round(255 * f[6]);
        return Draw.withAlpha((c << 16) | (c << 8) | c, a);
    }

    /** Current frame of a loaded texture: {width, frame height, v offset}. */
    private static int[] frame(Identifier tex) {
        int[] i = ItemPacks.info(tex);
        if (i == null) return new int[]{16, 16, 0, 16};
        int f = i[2] <= 1 ? 0 : (int) (System.currentTimeMillis() / (50L * i[3]) % i[2]);
        return new int[]{i[0], i[1], f * i[1], i[1] * i[2]};
    }

    /** Whole texture (current frame) on a face. */
    private static void full(GuiGraphics g, Identifier tex, float r, int argb) {
        int[] f = frame(tex);
        Draw.image(g, tex, 0, 0, r, r, f[0], f[3], 0, f[2], f[0], f[1], argb);
    }

    /** Isometric cube from one texture: three sheared faces with simple shading. */
    private void cube(GuiGraphics g, Identifier tex, float cx, float cy, float r, float a) {
        cube(g, tex, tex, tex, cx, cy, r, a);
    }

    private void cube(GuiGraphics g, Identifier top, Identifier left, Identifier right, float cx, float cy, float r, float a) {
        Identifier[] t = {top, left, right};
        for (int k = 0; k < 3; k++) {
            face(g, cx, cy, r, FACES[k]);
            full(g, t[k], r, shade(FACES[k], a));
            g.pose().popMatrix();
        }
    }

    /** Pack texture, or the game's own when the pack doesn't have it. */
    private Identifier tex(String name, PackResources r, String path) {
        Identifier id = Identifier.withDefaultNamespace(path);
        Identifier out = ItemPacks.load(name, r, id);
        return out != null ? out : ItemPacks.load(ItemPacks.VANILLA, pack(ItemPacks.VANILLA), id);
    }

    /**
     * Blocks whose faces differ: the charged respawn anchor (glowing top, level 4 side) and the ender chest
     * (entity texture: lid, latch side with the eye). False if the textures can't be found.
     */
    private boolean blockFaces(GuiGraphics g, String key, String name, PackResources r, float cx, float cy, float rad, float a) {
        if (key.equals("cat:anchor")) {
            Identifier top = tex(name, r, "textures/block/respawn_anchor_top.png"), side = tex(name, r, "textures/block/respawn_anchor_side4.png");
            if (top == null || side == null) return false;
            cube(g, top, side, side, cx, cy, rad, a);
            return true;
        }
        if (!key.equals("cat:ender_chest")) return false;
        Identifier id = Identifier.withDefaultNamespace("textures/entity/chest/ender.png");
        Identifier t = ItemPacks.loadFlipped(name, r, id);
        if (t == null) t = ItemPacks.loadFlipped(ItemPacks.VANILLA, pack(ItemPacks.VANILLA), id);
        if (t == null) return false;
        int[] i = ItemPacks.info(t);
        int tw = i == null ? 64 : i[0], th = i == null ? 64 : i[1];
        float q = tw / 64f, c = rad * 0.9f;
        cy += rad * 0.08f;
        // chest model is drawn upside down: every part of its texture is flipped vertically
        for (int k = 0; k < 3; k++) {
            face(g, cx, cy, c, FACES[k]);
            int col = shade(FACES[k], a);
            if (k == 0) {
                flipped(g, t, 0, 0, c, c, tw, th, 28 * q, 0, 14 * q, 14 * q, col);
            } else {
                float u = (k == 1 ? 0 : 42) * q; // left: side, right: front with the eye
                flipped(g, t, 0, 0, c, c / 3f, tw, th, u, 14 * q, 14 * q, 5 * q, col);
                flipped(g, t, 0, c / 3f, c, c * 2 / 3f, tw, th, u, 33 * q, 14 * q, 10 * q, col);
                if (k == 2) flipped(g, t, c * 6 / 14f, c * 2 / 15f, c * 2 / 14f, c * 4 / 15f, tw, th, 1 * q, 1 * q, 2 * q, 4 * q, col);
            }
            g.pose().popMatrix();
        }
        return true;
    }

    /** Region (u, v, uw, vh) of the texture, shown upside down: read from the flipped copy, drawn upright. */
    private static void flipped(GuiGraphics g, Identifier tex, float x, float y, float w, float h, int tw, int th, float u, float v, float uw, float vh, int argb) {
        Draw.image(g, tex, x, y, w, h, tw, th, u, th - v - vh, uw, vh, argb);
    }

    /** Applies the current choices now (same reload as the vanilla pack screen). */
    private void apply() {
        Config.save();
        applied = Settings.itemPacks;
        minecraft.reloadResourcePacks();
    }

    private String applied = Settings.itemPacks;

    // ===================================================================== entrées

    @Override
    protected boolean clickPage(double mx, double my) {
        searchFocus = false;
        if (naming) saveProfile();
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (mx >= h.x() && mx < h.x() + h.w() && my >= h.y() && my < h.y() + h.h() && h.left() != null) {
                h.left().run();
                return true;
            }
        }
        if (picking != null) {
            picking = null;
            return true;
        }
        return false;
    }

    @Override
    protected boolean onClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (event.x() >= h.x() && event.x() < h.x() + h.w() && event.y() >= h.y() && event.y() < h.y() + h.h() && h.right() != null) {
                    h.right().run();
                    return true;
                }
            }
            return true;
        }
        return super.onClicked(event, doubleClick);
    }

    @Override
    protected boolean onScrolled(double mx, double my, double sx, double sy) {
        float sideRight = wx + 8 + 132;
        if (profilesView) {
            scroll -= (float) sy * 24;
            return true;
        }
        if (community) scroll -= (float) sy * 24;
        else if (picking != null) pickScroll -= (float) sy * 24;
        else if (mx < sideRight) sideScroll = Math.max(0, sideScroll - (float) sy * 17);
        else scroll -= (float) sy * 24;
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (naming) {
            if (event.isAllowedChatCharacter() && nameInput.length() < 40) nameInput += event.codepointAsString();
            return true;
        }
        if (!searchFocus) return super.charTyped(event);
        search += event.codepointAsString();
        scroll = 0;
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE && picking != null) {
            picking = null;
            return true;
        }
        if (event.key() == GLFW.GLFW_KEY_ESCAPE && viewing != null && !searchFocus) {
            viewing = null;
            scroll = 0;
            return true;
        }
        if (naming) {
            if (event.key() == GLFW.GLFW_KEY_BACKSPACE && !nameInput.isEmpty()) nameInput = nameInput.substring(0, nameInput.length() - 1);
            else if (event.key() == GLFW.GLFW_KEY_ENTER) saveProfile();
            else if (event.key() == GLFW.GLFW_KEY_ESCAPE) naming = false;
            return true;
        }
        if (searchFocus) {
            if (event.key() == GLFW.GLFW_KEY_BACKSPACE && !search.isEmpty()) {
                search = search.substring(0, search.length() - 1);
                return true;
            }
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_ESCAPE) {
                searchFocus = false;
                return true;
            }
            return true; // typing owns the keyboard (Enter/Escape handled above)
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        super.onClose();
        Config.save();
        // pack changé : on recharge les ressources (comme l'écran vanilla)
        if (!applied.equals(Settings.itemPacks)) minecraft.reloadResourcePacks();
    }

    @Override
    public void removed() {
        super.removed();
        // fermé pour de bon (pas pendant le sélecteur d'objet)
        if (!(minecraft.screen instanceof ItemPickerScreen)) {
            opened.values().forEach(PackResources::close);
            opened.clear();
        }
    }
}
