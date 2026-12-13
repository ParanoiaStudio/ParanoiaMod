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
    final Screen vanilla;
    final List<String> packs;
    private final Map<String, PackResources> opened = new ConcurrentHashMap<>();
    /** Cases couvertes par chaque pack (calculé en arrière-plan). */
    private final Map<String, Set<String>> coverage = new ConcurrentHashMap<>();
    private volatile boolean scanned;

    boolean byPack, community, newest, publishing;
    boolean communityAsked;
    /** « Profiles » view: saved sets of enabled packs, and the ones shared by players. */
    boolean profilesView, sharedAsked, naming;
    /** Community: folders instead of packs, only what I shared. */
    boolean commFolders, commMine;
    /** Shared folder whose page is communityPage.open (its id: the list is rebuilt on every refresh). */
    String viewing;
    String nameInput = "";
    /** Folder whose name is being typed. */
    String openFolder;
    /** Folder being edited in By item / By pack (its name), null = none. */
    String editing;
    private int mode;          // index dans ItemPacks.MODES, MODES.size() = objets seuls
    private int packIndex;
    String search = "";
    boolean searchFocus;
    float scroll, sideScroll;
    /** Case dont on choisit le style (null = pas de choix ouvert). */
    String picking;
    private float pickScroll;

    record Hit(float x, float y, float w, float h, Runnable left, Runnable right) {}

    final List<Hit> hits = new ArrayList<>();
    /** Draws what a pack changes: item textures, armor and crystals in 3D, block cubes, mannequins. */
    final PackPreviews previews = new PackPreviews(this);
    /** Community packs, publishing, and folders (saved and shared sets of packs and item styles). */
    final CommunityPage communityPage = new CommunityPage(this);

    public ItemPacksScreen(Screen parent, Screen vanilla) {
        super(parent, "Textures per item");
        this.vanilla = vanilla;
        this.packs = new ArrayList<>(ItemPacks.available());
        gg.aurora.PackFix.release = this::release;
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

    /** Closes a pack zip this screen reads, so it can be rewritten (it opens again on its next use). */
    void release(String name) {
        PackResources r = opened.remove(name);
        if (r != null) r.close();
    }

    PackResources pack(String name) {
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

    static String nameOf(String key) {
        if (key.startsWith("item:")) return ItemPacks.itemName(key.substring(5));
        for (ItemPacks.Category c : ItemPacks.CATEGORIES) if (c.key().equals(key)) return c.name();
        return key;
    }

    static ItemStack iconOf(String key) {
        List<Identifier> items = ItemPacks.itemsOf(key);
        if (items.isEmpty()) return ItemStack.EMPTY;
        return new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(items.get(0)));
    }

    static String shortName(String pack) {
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
            communityPage.profilesView(g, mx, my, a, left, top, wx + ww - 8 - left, bottom);
            return;
        }
        if (community) { // discovery gets the whole width: the item list has nothing to do with it
            communityPage.communityView(g, mx, my, a, left, top, wx + ww - 8 - left, bottom);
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
            communityPage.primary(g, mx, my, a, "Save changes", Icons.CHECK, x + 6, fy + 1, w - 12, () -> {
                if (!applied.equals(Settings.itemPacks)) apply();
                communityPage.endEdit(true);
            });
            button(g, mx, my, a, x + 6, fy + 20, w - 12, "Cancel", () -> communityPage.endEdit(false));
            Draw.text(g, "Cancel puts the folder back as it was", x + 8, fy + 39, 0.62f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        } else {
            // keeps the enabled packs and these item choices
            communityPage.primary(g, mx, my, a, "Save as folder", Icons.FOLDER, x + 6, fy + 1, w - 12, () -> {
                if (!applied.equals(Settings.itemPacks)) apply();
                communityPage.newFolder();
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
                // built now: the one caught in Options holds the packs on back then, and its Done would turn off
                // every pack or folder installed from Community since
                var repo = minecraft.getResourcePackRepository();
                minecraft.setScreen(new net.minecraft.client.gui.screens.packs.PackSelectionScreen(repo, r -> {
                    minecraft.options.updateResourcePacks(r);
                    minecraft.setScreen(parent);
                }, minecraft.getResourcePackDirectory(), net.minecraft.network.chat.Component.translatable("resourcePack.title")));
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

    static final float TW = 62, TH = 66, GAP = 5;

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
            previews.icon(g, key, chosen, tx + realW / 2 - 16, ty + 8, 32, a);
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
        boolean linked = previews.isArmor(picking) && Settings.armorPacksLinked;
        if (previews.isArmor(picking)) {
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
                communityPage.badge(g, "In use", tx + 4, ty + 4, a);
            }
            float s = 40, ix = tx + realW / 2 - s / 2, iy = ty + 6;
            previews.icon(g, picking, p, ix, iy, s, a);
            Draw.centered(g, fit(p == null ? "Vanilla" : shortName(p), 0.75f, realW - 6), tx + realW / 2, ty + ph - 14, 0.75f,
                    Draw.withAlpha(on ? Theme.TEXT : Theme.TEXT_DIM, a));
            String key = picking;
            hits.add(new Hit(tx, Math.max(gy, ty), realW, ph, () -> {
                if (linked) {
                    // same pack for every armor the pack covers (vanilla resets them all)
                    for (var c : ItemPacks.CATEGORIES) {
                        if (!previews.isArmor(c.key())) continue;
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

    static String count(int n) {
        return n >= 1000 ? String.format(Locale.ROOT, "%.1fk", n / 1000f) : String.valueOf(n);
    }

    boolean chip(GuiGraphics g, int mx, int my, float a, String label, float x, float y, float w, boolean on, Runnable run) {
        boolean hv = inside(mx, my, x, y, w, 14);
        pointer |= hv && !on;
        Draw.rrect(g, x, y, w, 14, 7, Draw.withAlpha(on ? Theme.accent() : Theme.ROW_HOVER, (on || hv ? 1f : 0.7f) * a));
        Draw.centered(g, label, x + w / 2, y + 3.6f, 0.78f, Draw.withAlpha(on ? 0xFFFFFF : hv ? Theme.TEXT : Theme.TEXT_DIM, a));
        hits.add(new Hit(x, y, w, 14, run, null));
        return hv;
    }

    /** Search and the « Mine » filter apply to packs and folders alike. */
    boolean shownEntry(String name, String author, boolean mine) {
        if (commMine && !mine) return false;
        if (search.isEmpty()) return true;
        String q = search.toLowerCase(Locale.ROOT);
        return name.toLowerCase(Locale.ROOT).contains(q) || author.toLowerCase(Locale.ROOT).contains(q);
    }

    /** Two-way switch drawn as one control (Packs / Folders). */
    void segmented(GuiGraphics g, int mx, int my, float a, String[] labels, int on, float x, float y, float w, java.util.function.IntConsumer pick) {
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
        communityPage.edit(gg.aurora.PackProfiles.find(name));
    }

    void reloadPacks() {
        packs.clear();
        packs.addAll(ItemPacks.available());
        scan();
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
            previews.icon(g, key, pack, tx + realW / 2 - 16, ty + 8, 32, a);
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

    private void apply() {
        Config.save();
        applied = Settings.itemPacks;
        minecraft.reloadResourcePacks();
    }

    String applied = Settings.itemPacks;

    // ===================================================================== entrées

    @Override
    protected boolean clickPage(double mx, double my) {
        searchFocus = false;
        if (naming) communityPage.saveProfile();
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
            else if (event.key() == GLFW.GLFW_KEY_ENTER) communityPage.saveProfile();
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
            gg.aurora.PackFix.release = n -> {};
        }
    }
}
