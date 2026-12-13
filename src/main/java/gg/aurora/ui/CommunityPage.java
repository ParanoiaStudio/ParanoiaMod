package gg.aurora.ui;

import static gg.aurora.ui.Draw.fit;
import gg.aurora.ItemPacks;
import gg.aurora.Settings;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;

/** Community and Folders views of {@link ItemPacksScreen}: shared packs, publishing, saved folders and the ones players share. */
final class CommunityPage {
    private final ItemPacksScreen screen;

    CommunityPage(ItemPacksScreen screen) {
        this.screen = screen;
    }

    void communityView(GuiGraphics g, int mx, int my, float a, float x, float y, float w, float bottom) {
        if (!screen.communityAsked) {
            screen.communityAsked = true;
            gg.aurora.CommunityPacks.refresh(screen.newest);
        }
        if (screen.viewing != null && screen.commFolders && !screen.publishing) {
            folderPage(g, mx, my, a, x, y, w, bottom);
            return;
        }
        Draw.text(g, "Community", x, y + 2, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, screen.publishing ? (screen.commFolders ? "Pick one of your folders to share its pack list" : "Pick one of your packs to publish")
                : screen.commFolders ? "Pack lists shared by players. Turning one on downloads the packs it needs."
                : "Packs made by players. Download one, then turn it on.", x, y + 13, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        String act = screen.publishing ? "Cancel" : screen.commFolders ? "Share a folder" : "Publish a pack";
        float aw = Draw.width(act, 0.8f) + (screen.publishing ? 20 : 26);
        if (screen.publishing) ghost(g, mx, my, a, act, x + w - aw, y + 1, aw, () -> {
            screen.publishing = false;
            screen.scroll = 0;
            screen.click(1.05f);
        });
        else primary(g, mx, my, a, act, Icons.SHARE, x + w - aw, y + 1, aw, () -> {
            screen.click(1.05f);
            screen.scroll = 0;
            screen.publishing = true;
        });
        // controls: what, how sorted, whose, search
        float cy = y + 26;
        screen.segmented(g, mx, my, a, new String[]{"Packs", "Folders"}, screen.commFolders ? 1 : 0, x, cy, 110, i -> {
            screen.commFolders = i == 1;
            screen.publishing = false;
            screen.scroll = 0;
            screen.click(1.05f);
            if (screen.commFolders && !screen.sharedAsked) {
                screen.sharedAsked = true;
                gg.aurora.PackProfiles.refresh(screen.newest);
            }
        });
        float cx = x + 118;
        for (int i = 0; i < 2; i++) {
            boolean nw = i == 1;
            String label = nw ? "New" : "Popular";
            float cw = Draw.width(label, 0.78f) + 16;
            screen.chip(g, mx, my, a, label, cx, cy + 1, cw, screen.newest == nw, () -> {
                if (screen.newest == nw) return;
                screen.newest = nw;
                screen.scroll = 0;
                screen.click(1.05f);
                gg.aurora.CommunityPacks.refresh(nw);
                gg.aurora.PackProfiles.refresh(nw);
            });
            cx += cw + 4;
        }
        float mw = Draw.width("Mine", 0.78f) + 16;
        screen.chip(g, mx, my, a, "Mine", cx + 6, cy + 1, mw, screen.commMine, () -> {
            screen.commMine = !screen.commMine;
            screen.scroll = 0;
            screen.click(1.05f);
        });
        float sx = cx + mw + 16, sw = x + w - sx;
        if (sw > 60) {
            Draw.rrect(g, sx, cy + 1, sw, 14, 7, Draw.withAlpha(0x000000, 0.3f * a));
            if (screen.searchFocus) Draw.ring(g, sx, cy + 1, sw, 14, 7, Draw.withAlpha(Theme.accent(), 0.8f * a));
            Draw.icon(g, Icons.SEARCH, sx + 8, cy + 8, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
            boolean caret = screen.searchFocus && (System.currentTimeMillis() / 500) % 2 == 0;
            Draw.text(g, screen.search.isEmpty() && !screen.searchFocus ? "Search by name or player" : fit(screen.search, 0.75f, sw - 22) + (caret ? "|" : ""), sx + 15, cy + 4.5f, 0.75f,
                    Draw.withAlpha(screen.search.isEmpty() && !screen.searchFocus ? Theme.TEXT_MUTED : Theme.TEXT, a));
            screen.pointer |= SubScreen.inside(mx, my, sx, cy + 1, sw, 14);
            screen.hits.add(new ItemPacksScreen.Hit(sx, cy + 1, sw, 14, () -> screen.searchFocus = true, null));
        }
        float gy = cy + 24, gh = bottom - gy - 2;
        if (screen.publishing) {
            if (screen.commFolders) shareList(g, mx, my, a, x, gy, w, gh);
            else publishList(g, mx, my, a, x, gy, w, gh);
            return;
        }
        if (screen.commFolders) {
            sharedProfiles(g, mx, my, a, x, gy, w, gh);
            return;
        }
        List<gg.aurora.CommunityPacks.Entry> list = new ArrayList<>();
        for (var e : gg.aurora.CommunityPacks.list) if (screen.shownEntry(e.name, e.author, e.mine)) list.add(e);
        String state = gg.aurora.CommunityPacks.error;
        if (state == null && list.isEmpty()) {
            state = gg.aurora.CommunityPacks.loading ? "Loading packs…"
                    : !gg.aurora.CommunityPacks.list.isEmpty() ? "Nothing matches" + (screen.search.isEmpty() ? "" : " « " + screen.search + " »")
                    : "No packs yet. Publish the first one.";
        }
        if (state != null && list.isEmpty()) {
            Draw.centered(g, state, x + w / 2, gy + gh / 2 - 6, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        int cols = Math.max(1, (int) ((w + ItemPacksScreen.GAP) / (190 + ItemPacksScreen.GAP)));
        float cw = (w - ItemPacksScreen.GAP * (cols - 1)) / cols, ch = 50;
        float content = (list.size() + cols - 1) / cols * (ch + ItemPacksScreen.GAP);
        screen.scroll = Math.max(0, Math.min(Math.max(0, content - gh), screen.scroll));
        var selected = gg.aurora.PackProfiles.current();
        g.enableScissor((int) x - 2, (int) gy - 2, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < list.size(); i++) {
            float px = x + i % cols * (cw + ItemPacksScreen.GAP), py = gy + i / cols * (ch + ItemPacksScreen.GAP) - screen.scroll;
            if (py + ch < gy || py > gy + gh) continue;
            var e = list.get(i);
            gg.aurora.CommunityPacks.seen(e);
            boolean inView = my >= gy && my < gy + gh;
            Draw.rrect(g, px, py, cw, ch, 6, Draw.withAlpha(inView && SubScreen.inside(mx, my, px, py, cw, ch) ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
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
            boolean lh = inView && SubScreen.inside(mx, my, px + 38, sy - 3, 30, 13);
            screen.pointer |= lh;
            Draw.icon(g, Icons.HEART, px + 44, sy + 3, 7, Draw.withAlpha(e.liked ? 0xF0506E : lh ? Theme.TEXT : Theme.TEXT_DIM, a));
            Draw.text(g, ItemPacksScreen.count(e.likes), px + 50, sy, 0.68f, Draw.withAlpha(Theme.TEXT_DIM, a));
            screen.hits.add(new ItemPacksScreen.Hit(px + 38, sy - 3, 30, 13, () -> {
                gg.aurora.CommunityPacks.like(e);
                screen.click(e.liked ? 1.25f : 0.85f);
            }, null));
            Draw.icon(g, Icons.ARROW_DOWN, px + 76, sy + 3, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
            Draw.text(g, ItemPacksScreen.count(e.downloads), px + 82, sy, 0.68f, Draw.withAlpha(Theme.TEXT_DIM, a));
            boolean on = e.have && selected.contains(pid);
            String label = !e.have ? "Download" : on ? "On" : "Turn on";
            float bw = Draw.width(label, 0.78f) + 16, bx = px + cw - bw - 6;
            screen.chip(g, mx, my, a, label, bx, py + ch - 19, bw, on, () -> {
                if (on) return;
                screen.click(1.05f);
                Runnable turnOn = () -> {
                    gg.aurora.PackFix.fix(gg.aurora.CommunityPacks.fileFor(e)); // downloaded broken by an older version
                    List<String> next = new ArrayList<>(gg.aurora.PackProfiles.current());
                    next.add(pid); // on top: it wins over the packs already on
                    gg.aurora.PackProfiles.apply(next);
                };
                // downloading means wanting it: turned on right away, no second click
                if (!e.have) gg.aurora.CommunityPacks.download(e, () -> {
                    screen.reloadPacks();
                    turnOn.run();
                });
                else turnOn.run();
            });
            String small = e.mine ? "Delete" : "Report";
            float rw = Draw.width(small, 0.68f) + 2, rx = px + cw - rw - 7;
            boolean rh = inView && SubScreen.inside(mx, my, rx, py + 6, rw, 9);
            screen.pointer |= rh;
            Draw.text(g, small, rx, py + 7, 0.68f, Draw.withAlpha(rh ? Theme.TEXT : Theme.TEXT_MUTED, a));
            screen.hits.add(new ItemPacksScreen.Hit(rx, py + 6, rw, 9, () -> confirmAction(e), null));
        }
        g.disableScissor();
    }

    // ===================================================================== profils de packs

    void profilesView(GuiGraphics g, int mx, int my, float a, float x, float y, float w, float bottom) {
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
        screen.scroll = Math.max(0, Math.min(Math.max(0, list.size() * step - 6 - gh), screen.scroll));
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < list.size(); i++) {
            float ry = gy + i * step - screen.scroll;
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
                bx = rowButton(g, mx, my, a, f.name().equals(screen.editing) ? "Continue editing" : "Edit", bx, by, () -> edit(f));
                if (isOn) bx = rowButton(g, mx, my, a, "Turn off", bx, by, () -> {
                    screen.click(0.9f);
                    gg.aurora.PackProfiles.turnOff(f);
                    screen.applied = Settings.itemPacks;
                });
                else {
                    float tw = Draw.width("Turn on", 0.8f) + 26;
                    bx -= tw;
                    primary(g, mx, my, a, "Turn on", Icons.CHECK, bx, by, tw, () -> {
                        screen.click(1.1f);
                        gg.aurora.PackProfiles.turnOn(f);
                        screen.applied = Settings.itemPacks;
                    });
                }
            }
            stack(g, folderPacks(f), f.itemCount() > 0, x + 10, ry + 8, a);
            float tx = x + 10 + col + 12, tw = bx - tx - 12;
            if (screen.naming && f.name().equals(screen.openFolder)) {
                float iw = Math.min(tw, Math.max(80, Draw.width(screen.nameInput, 0.9f) + 14));
                Draw.rrect(g, tx - 4, ry + 5, iw, 14, 3, Draw.withAlpha(0x000000, 0.35f * a));
                Draw.ring(g, tx - 4, ry + 5, iw, 14, 3, Draw.withAlpha(Theme.accent(), 0.8f * a));
                Draw.text(g, screen.nameInput, tx, ry + 8.5f, 0.9f, Draw.withAlpha(Theme.TEXT, a));
                if ((System.currentTimeMillis() / 530) % 2 == 0) Draw.rect(g, tx + 0.5f + Draw.width(screen.nameInput, 0.9f), ry + 7.5f, 0.8f, 9, Draw.withAlpha(0xFFFFFF, a));
                screen.hits.add(new ItemPacksScreen.Hit(tx - 4, ry + 5, iw, 14, () -> screen.naming = true, null));
                Draw.text(g, "Type a name, Enter to keep it", tx + iw + 6, ry + 9, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            } else {
                String name = fit(f.name(), 0.9f, tw - (isOn ? 44 : 14));
                float nw = Draw.width(name, 0.9f);
                boolean nh = my >= gy && my < gy + gh && SubScreen.inside(mx, my, tx - 3, ry + 5, nw + 16, 14);
                screen.pointer |= nh;
                if (nh) Draw.rrect(g, tx - 3, ry + 5, nw + 16, 14, 3, Draw.withAlpha(Theme.ROW_HOVER, a));
                Draw.text(g, name, tx, ry + 9, 0.9f, Draw.withAlpha(Theme.TEXT, a));
                Draw.icon(g, Icons.PENCIL, tx + nw + 7, ry + 12, 6, Draw.withAlpha(nh ? Theme.TEXT : Theme.TEXT_MUTED, a));
                screen.hits.add(new ItemPacksScreen.Hit(tx - 3, ry + 5, nw + 16, 14, () -> rename(f), null));
                if (isOn) badge(g, "On", tx + nw + 16, ry + 7.5f, a);
            }
            Draw.text(g, fit(summary(f), 0.72f, tw), tx, ry + 23, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
        g.disableScissor();
    }

    /** Button on a list row, placed left of bx. Returns its left edge minus the gap. */
    float rowButton(GuiGraphics g, int mx, int my, float a, String label, float bx, float by, Runnable run) {
        float w = Draw.width(label, 0.78f) + 20;
        ghost(g, mx, my, a, label, bx - w, by, w, true, run);
        return bx - w - 6;
    }

    /** The folder turned on, or null. */
    static String activeFolder() {
        for (var p : gg.aurora.PackProfiles.all()) if (gg.aurora.PackProfiles.isActive(p)) return p.name();
        return null;
    }

    /** « Pack A, Pack B · 23 item styles », the line that says what turning the folder on does. */
    static String summary(gg.aurora.PackProfiles.Profile p) {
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
    float stack(GuiGraphics g, List<String> ids, boolean items, float x, float y, float a) {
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

    static List<String> folderPacks(gg.aurora.PackProfiles.Profile p) {
        List<String> out = new ArrayList<>();
        for (String id : p.packs()) if (gg.aurora.PackProfiles.listed(id)) out.add(id);
        java.util.Collections.reverse(out);
        return out;
    }

    /** Keeps what is on now as a folder, then lets the player type its name in the list. */
    void newFolder() {
        screen.click(1.05f);
        var p = gg.aurora.PackProfiles.createFromCurrent();
        screen.editing = null;
        screen.community = screen.byPack = false;
        screen.profilesView = true;
        rename(p);
        screen.scroll = 1e6f; // new folders go last
    }

    void rename(gg.aurora.PackProfiles.Profile p) {
        screen.openFolder = p.name();
        screen.nameInput = p.name();
        screen.naming = true;
    }

    /** Edit: the folder goes on, then By item changes it; Save changes or Cancel in the sidebar ends it. */
    void edit(gg.aurora.PackProfiles.Profile p) {
        screen.click(1.05f);
        // coming back to an edit keeps its unsaved changes
        if (!p.name().equals(screen.editing) && (!gg.aurora.PackProfiles.isActive(p) || !p.items().equals(Settings.itemPacks))) gg.aurora.PackProfiles.turnOn(p);
        screen.applied = Settings.itemPacks;
        screen.editing = p.name();
        screen.profilesView = screen.community = screen.byPack = screen.naming = false;
        screen.picking = null;
        screen.scroll = screen.sideScroll = 0;
    }

    void endEdit(boolean save) {
        var p = screen.editing == null ? null : gg.aurora.PackProfiles.find(screen.editing);
        screen.editing = null;
        if (p != null && save) {
            gg.aurora.PackProfiles.update(p, new gg.aurora.PackProfiles.Profile(p.name(), gg.aurora.PackProfiles.current(), Settings.itemPacks));
            Settings.activeFolder = p.name();
            Toasts.push(Icons.CHECK, p.name(), "Changes saved", false);
        } else if (p != null) {
            gg.aurora.PackProfiles.turnOn(p); // back to what the folder holds
            screen.applied = Settings.itemPacks;
        }
        screen.click(save ? 1.1f : 0.9f);
        screen.profilesView = true;
        screen.scroll = 0;
    }

    /** Commits the folder name being typed. */
    void saveProfile() {
        screen.naming = false;
        var p = screen.openFolder == null ? null : gg.aurora.PackProfiles.find(screen.openFolder);
        if (p != null) gg.aurora.PackProfiles.update(p, new gg.aurora.PackProfiles.Profile(screen.nameInput, p.packs(), p.items()));
        screen.openFolder = null;
    }

    void confirmDelete(gg.aurora.PackProfiles.Profile p) {
        var title = net.minecraft.network.chat.Component.literal("Delete the folder « " + p.name() + " »?");
        var body = net.minecraft.network.chat.Component.literal("Only the folder goes: the packs stay in your resourcepacks folder.");
        Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            Minecraft.getInstance().setScreen(screen.host());
            if (!ok) return;
            gg.aurora.PackProfiles.delete(p);
            if (p.name().equals(screen.editing)) screen.editing = null;
        }, title, body));
    }

    void primary(GuiGraphics g, int mx, int my, float a, String label, String icon, float x, float y, float w, Runnable run) {
        boolean hv = SubScreen.inside(mx, my, x, y, w, 16);
        screen.pointer |= hv;
        int bg = hv ? Draw.lerpColor(Theme.accent(), 0xFFFFFF, 0.12f) : Theme.accent();
        Draw.rrect(g, x, y, w, 16, 4, Draw.withAlpha(bg, a));
        Draw.icon(g, icon, x + 9, y + 8, 8, Draw.withAlpha(Theme.onAccent(), a));
        Draw.text(g, label, x + 17, y + 4.2f, 0.8f, Draw.withAlpha(Theme.onAccent(), a));
        screen.hits.add(new ItemPacksScreen.Hit(x, y, w, 16, run, null));
    }

    void ghost(GuiGraphics g, int mx, int my, float a, String label, float x, float y, float w, Runnable run) {
        ghost(g, mx, my, a, label, x, y, w, false, run);
    }

    /** onRow: drawn on a list row, so it needs its own lighter fill to read as a button. */
    void ghost(GuiGraphics g, int mx, int my, float a, String label, float x, float y, float w, boolean onRow, Runnable run) {
        boolean hv = SubScreen.inside(mx, my, x, y, w, 16);
        screen.pointer |= hv;
        Draw.rrect(g, x, y, w, 16, 4, Draw.withAlpha(onRow ? (hv ? 0x3D3D3D : 0x313131) : hv ? Theme.ROW_HOVER : Theme.ROW, a));
        Draw.centered(g, label, x + w / 2, y + 4.4f, 0.78f, Draw.withAlpha(Theme.TEXT, a));
        screen.hits.add(new ItemPacksScreen.Hit(x, y, w, 16, run, null));
    }

    static void overline(GuiGraphics g, String s, float x, float y, float a) {
        Draw.text(g, s.toUpperCase(Locale.ROOT), x, y, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    static void badge(GuiGraphics g, String s, float x, float y, float a) {
        float w = Draw.width(s, 0.68f) + 10;
        // tinted, not solid: small text can land under the pill in the GUI batch, white stays readable either way
        Draw.rrect(g, x, y, w, 11, 5.5f, Draw.withAlpha(Theme.accent(), 0.3f * a));
        Draw.text(g, s, x + 5, y + 2.4f, 0.68f, Draw.withAlpha(Theme.TEXT, a));
    }

    /** pack.png of the pack, or its initial on a tile. */
    static void packIcon(GuiGraphics g, String id, float x, float y, float s, float a) {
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

    void confirmShare(gg.aurora.PackProfiles.Profile p) {
        var title = net.minecraft.network.chat.Component.literal("Share « " + p.name() + " »?");
        var out = gg.aurora.PackProfiles.unpublished(p);
        List<String> send = out.get(0), stay = out.get(1);
        StringBuilder text = new StringBuilder("Every Paranoia player will see this folder with your Minecraft name"
                + (p.itemCount() > 0 ? ", its item styles included" : "") + ". Packs that are in Community download by themselves for them.");
        if (!send.isEmpty()) text.append("\n\n").append(send.size() == 1 ? "This pack is not in Community yet and will be published there"
                : "These " + send.size() + " packs are not in Community yet and will be published there").append(" (public, under your name): ")
                .append(names(send)).append('.');
        if (!stay.isEmpty()) text.append("\n\n").append(stay.size() == 1 ? "This pack cannot be sent" : "These packs cannot be sent")
                .append(" (folder, missing here or over 20 MB), players need ").append(stay.size() == 1 ? "it" : "them").append(" already: ")
                .append(names(stay)).append('.');
        var body = net.minecraft.network.chat.Component.literal(text.toString());
        Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            Minecraft.getInstance().setScreen(screen.host());
            if (!ok) return;
            if (gg.aurora.CommunityPacks.list.isEmpty()) gg.aurora.CommunityPacks.refresh(false);
            if (!send.isEmpty()) Toasts.push(Icons.INFO, "Sharing « " + p.name() + " »", "Publishing " + send.size()
                    + (send.size() == 1 ? " pack" : " packs") + " to Community first…", false);
            gg.aurora.PackProfiles.publish(p, () -> Minecraft.getInstance().execute(() -> {
                screen.profilesView = screen.publishing = false;
                screen.openFolder = null;
                screen.community = screen.commFolders = screen.commMine = true;
                screen.newest = true;
                gg.aurora.PackProfiles.refresh(true);
            }));
        }, title, body));
    }

    /** « A, B, C and 4 more », pack names without colour codes or .zip. */
    private static String names(List<String> files) {
        List<String> n = new ArrayList<>();
        for (int i = 0; i < Math.min(5, files.size()); i++) n.add(gg.aurora.CommunityPacks.serverName(files.get(i)));
        return String.join(", ", n) + (files.size() > 5 ? " and " + (files.size() - 5) + " more" : "");
    }

    void open(gg.aurora.PackProfiles.Shared s) {
        screen.click(1.05f);
        screen.viewing = s.id;
        screen.scroll = 0;
        screen.searchFocus = false;
    }

    /** Profile of a shared folder: who made it, its packs, and every item style drawn with its real texture. */
    void folderPage(GuiGraphics g, int mx, int my, float a, float x, float y, float w, float bottom) {
        gg.aurora.PackProfiles.Shared s = null;
        for (var sh : gg.aurora.PackProfiles.shared) if (sh.id.equals(screen.viewing)) s = sh;
        if (s == null) {
            // deleted, or gone after a refresh: back to the list once loading is over
            if (!gg.aurora.PackProfiles.loading) screen.viewing = null;
            return;
        }
        var f = s;
        float bw = Draw.width("All folders", 0.78f) + 20;
        ghost(g, mx, my, a, "All folders", x, y + 1, bw, () -> {
            screen.click(1.05f);
            screen.viewing = null;
            screen.scroll = 0;
        });
        float bx = x + w;
        String small = s.mine ? "Delete" : "Report";
        float sw = Draw.width(small, 0.78f) + 20;
        bx -= sw;
        ghost(g, mx, my, a, small, bx, y + 1, sw, () -> confirmShared(f));
        float kw = Draw.width("Save copy", 0.78f) + 20;
        bx -= kw + 6;
        ghost(g, mx, my, a, "Save copy", bx, y + 1, kw, () -> {
            screen.click(1.05f);
            gg.aurora.PackProfiles.keep(f);
            Toasts.push(Icons.CHECK, "Saved in My folders", f.name + " (not turned on)", false);
        });
        float tw = Draw.width("Turn on", 0.8f) + 26;
        bx -= tw + 6;
        primary(g, mx, my, a, "Turn on", Icons.CHECK, bx, y + 1, tw, () -> {
            screen.click(1.1f);
            gg.aurora.PackProfiles.use(f, screen::reloadPacks);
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
        Draw.text(g, "by " + s.author + (s.mine ? " (you)" : "") + " · " + ItemPacksScreen.count(s.uses) + (s.uses == 1 ? " use" : " uses")
                + " · " + packs.size() + (packs.size() == 1 ? " pack" : " packs") + " · " + styles.size() + (styles.size() == 1 ? " item style" : " item styles"),
                ix, hy + 15, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));

        float gy = hy + 36, gh = bottom - gy - 2;
        // packs the item styles use that are not here yet: the gallery can only draw files on this computer
        int missing = 0, lost = 0;
        if (s.mine) {
            // its author has the files: what counts is which packs went without an id (players cannot download those)
            java.util.Set<String> unsent = new java.util.HashSet<>();
            for (String[] p : s.packs) if (p[1] == null && p[0].startsWith("file/")) unsent.add(p[0].substring(5));
            for (String[] p : s.itemPacks) if (p[1] == null) unsent.add(p[0]);
            lost = unsent.size();
        } else for (String[] p : s.itemPacks) {
            if (gg.aurora.PackProfiles.here(p[0])) continue;
            if (p[1] != null) missing++;
            else lost++;
        }
        float packRows = packs.isEmpty() ? 14 : (float) Math.ceil(packs.size() / (double) Math.max(1, (int) (w / 180))) * 22;
        int cols = Math.max(1, (int) ((w + ItemPacksScreen.GAP) / (ItemPacksScreen.TW + ItemPacksScreen.GAP)));
        float realW = (w - (cols - 1) * ItemPacksScreen.GAP) / cols;
        float galleryH = styles.isEmpty() ? 16 : ((styles.size() + cols - 1) / cols) * (ItemPacksScreen.TH + ItemPacksScreen.GAP);
        float content = 14 + packRows + 10 + 14 + (missing + lost > 0 ? 22 : 0) + galleryH;
        screen.scroll = Math.max(0, Math.min(Math.max(0, content - gh), screen.scroll));
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) (gy + gh));
        float cy = gy - screen.scroll;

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
                    : lost + (lost == 1 ? " pack wasn't" : " packs weren't") + " sent with this folder: "
                    + (f.mine ? "players see those items vanilla until you send them." : "those items show vanilla. Ask " + f.author + " to share it again.");
            Draw.text(g, fit(note, 0.72f, w - 150), x, cy + 4, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (missing > 0 && gg.aurora.PackProfiles.busy) {
                Draw.text(g, "Downloading…", x + w - Draw.width("Downloading…", 0.75f), cy + 4, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
            } else if (missing == 0 && f.mine) {
                // shared before its packs went with it: send them now, then players download them
                float dw = Draw.width("Send its packs", 0.78f) + 20;
                ghost(g, mx, my, a, "Send its packs", x + w - dw, cy, dw, () -> {
                    screen.click(1.05f);
                    var local = gg.aurora.PackProfiles.find(f.name);
                    confirmShare(local != null ? local : gg.aurora.PackProfiles.asProfile(f));
                });
            } else if (missing > 0) {
                float dw = Draw.width("Download to preview", 0.78f) + 20;
                ghost(g, mx, my, a, "Download to preview", x + w - dw, cy, dw, () -> {
                    screen.click(1.05f);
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
                float tx = x + (i % cols) * (realW + ItemPacksScreen.GAP), ty = cy + (i / cols) * (ItemPacksScreen.TH + ItemPacksScreen.GAP);
                i++;
                if (ty + ItemPacksScreen.TH < gy || ty > gy + gh) continue;
                boolean have = gg.aurora.PackProfiles.here(e.getValue());
                Draw.rrect(g, tx, ty, realW, ItemPacksScreen.TH, 4, Draw.withAlpha(Theme.ROW, 0.75f * a));
                screen.previews.icon(g, e.getKey(), have ? e.getValue() : null, tx + realW / 2 - 16, ty + 8, 32, a);
                Draw.text(g, fit(ItemPacksScreen.nameOf(e.getKey()), 0.75f, realW - 8), tx + 5, ty + ItemPacksScreen.TH - 22, 0.75f, Draw.withAlpha(Theme.TEXT, a));
                Draw.text(g, fit(have ? ItemPacksScreen.shortName(e.getValue()) : "Not downloaded", 0.7f, realW - 8), tx + 5, ty + ItemPacksScreen.TH - 12, 0.7f,
                        Draw.withAlpha(have ? Theme.TEXT_DIM : Theme.TEXT_MUTED, a));
            }
        }
        g.disableScissor();
    }

    void sharedProfiles(GuiGraphics g, int mx, int my, float a, float x, float gy, float w, float gh) {
        if (!screen.sharedAsked) {
            screen.sharedAsked = true;
            gg.aurora.PackProfiles.refresh(false);
        }
        List<gg.aurora.PackProfiles.Shared> list = new ArrayList<>();
        for (var sh : gg.aurora.PackProfiles.shared) if (screen.shownEntry(sh.name, sh.author, sh.mine)) list.add(sh);
        String state = gg.aurora.PackProfiles.error;
        if (state == null && list.isEmpty()) state = gg.aurora.PackProfiles.loading ? "Loading folders…"
                : !gg.aurora.PackProfiles.shared.isEmpty() ? "Nothing matches" + (screen.search.isEmpty() ? "" : " « " + screen.search + " »")
                : "No shared folder yet. Open one of yours and share it.";
        if (state != null && list.isEmpty()) {
            Draw.centered(g, state, x + w / 2, gy + gh / 2 - 6, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        float rh = 40, step = rh + 6;
        screen.scroll = Math.max(0, Math.min(Math.max(0, list.size() * step - 6 - gh), screen.scroll));
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < list.size(); i++) {
            float ry = gy + i * step - screen.scroll;
            if (ry + rh < gy || ry > gy + gh) continue;
            var s = list.get(i);
            boolean full = ry >= gy && ry + rh <= gy + gh;
            float top = Math.max(gy, ry), seen = Math.min(gy + gh, ry + rh) - top;
            boolean rowHv = SubScreen.inside(mx, my, x, top, w, seen);
            screen.pointer |= rowHv;
            Draw.rrect(g, x, ry, w, rh, 6, Draw.withAlpha(rowHv ? Theme.ROW_HOVER : Theme.ROW, a));
            screen.hits.add(new ItemPacksScreen.Hit(x, top, w, seen, () -> open(s), null));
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
                    screen.click(1.05f);
                    gg.aurora.PackProfiles.keep(s);
                    Toasts.push(Icons.CHECK, "Saved in My folders", s.name + " (not turned on)", false);
                });
                float vw = Draw.width("View", 0.78f) + 20;
                bx -= vw + 6;
                ghost(g, mx, my, a, "View", bx, by, vw, true, () -> open(s));
                float tw = Draw.width("Turn on", 0.8f) + 26;
                bx -= tw + 6;
                primary(g, mx, my, a, "Turn on", Icons.CHECK, bx, by, tw, () -> {
                    screen.click(1.1f);
                    gg.aurora.PackProfiles.use(s, screen::reloadPacks);
                });
            }
            float tx = x + 10 + Math.max(24 + 2 * 14, stack(g, ids, !s.items.isEmpty(), x + 10, ry + 8, a)) + 12, tw = bx - tx - 12;
            String head = fit(s.name, 0.9f, tw * 0.6f);
            Draw.text(g, head, tx, ry + 9, 0.9f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, fit("by " + s.author + (s.mine ? " (you)" : "") + " · " + ItemPacksScreen.count(s.uses) + (s.uses == 1 ? " use" : " uses"), 0.72f,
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
    void shareList(GuiGraphics g, int mx, int my, float a, float x, float gy, float w, float gh) {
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
        screen.scroll = Math.max(0, Math.min(Math.max(0, list.size() * step - 6 - gh), screen.scroll));
        g.enableScissor((int) x - 2, (int) gy, (int) (x + w + 2), (int) (gy + gh));
        for (int i = 0; i < list.size(); i++) {
            float ry = gy + i * step - screen.scroll;
            if (ry + rh < gy || ry > gy + gh) continue;
            var f = list.get(i);
            boolean hv = my >= gy && my < gy + gh && SubScreen.inside(mx, my, x, ry, w, rh);
            screen.pointer |= hv;
            Draw.rrect(g, x, ry, w, rh, 6, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, a));
            stack(g, folderPacks(f), f.itemCount() > 0, x + 10, ry + 8, a);
            float tx = x + 10 + col + 12, sw = Draw.width("Share", 0.78f) + 20, tw = w - (tx - x) - sw - 22;
            Draw.text(g, fit(f.name(), 0.9f, tw), tx, ry + 9, 0.9f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, fit(summary(f), 0.72f, tw), tx, ry + 23, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
            screen.hits.add(new ItemPacksScreen.Hit(x, Math.max(gy, ry), w, Math.min(ry + rh, gy + gh) - Math.max(gy, ry), () -> confirmShare(f), null));
            if (ry >= gy && ry + rh <= gy + gh) ghost(g, mx, my, a, "Share", x + w - 10 - sw, ry + rh / 2 - 8, sw, true, () -> confirmShare(f));
        }
        g.disableScissor();
    }

    void confirmShared(gg.aurora.PackProfiles.Shared s) {
        var title = net.minecraft.network.chat.Component.literal((s.mine ? "Delete « " : "Report « ") + s.name + " »?");
        var body = net.minecraft.network.chat.Component.literal(s.mine ? "It disappears from Community for everyone. Your own folder stays."
                : "Use this for offensive or broken folders. It is hidden after several reports.");
        Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            Minecraft.getInstance().setScreen(screen.host());
            if (!ok) return;
            if (s.mine) gg.aurora.PackProfiles.delete(s, () -> gg.aurora.PackProfiles.refresh(screen.newest));
            else gg.aurora.PackProfiles.report(s);
        }, title, body));
    }

    void confirmAction(gg.aurora.CommunityPacks.Entry e) {
        var title = net.minecraft.network.chat.Component.literal((e.mine ? "Delete « " : "Report « ") + e.name + " »?");
        var body = net.minecraft.network.chat.Component.literal(e.mine ? "It will disappear for everyone, likes and downloads included."
                : "Use this for stolen, offensive or broken packs. It is hidden after several reports.");
        Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            Minecraft.getInstance().setScreen(screen.host());
            if (!ok) return;
            if (e.mine) gg.aurora.CommunityPacks.delete(e, () -> gg.aurora.CommunityPacks.refresh(screen.newest));
            else gg.aurora.CommunityPacks.report(e);
        }, title, body));
    }

    void publishList(GuiGraphics g, int mx, int my, float a, float x, float gy, float w, float gh) {
        List<String> zips = new ArrayList<>();
        for (String p : screen.packs) if (p.toLowerCase(Locale.ROOT).endsWith(".zip")) zips.add(p);
        if (zips.isEmpty()) {
            Draw.centered(g, "Put a .zip pack in the resourcepacks folder first", x + w / 2, gy + gh / 2 - 6, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        Draw.text(g, "Pick the pack to share", x, gy, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
        float ly = gy + 12, lh = gh - 12, rh = 20;
        screen.scroll = Math.max(0, Math.min(Math.max(0, zips.size() * (rh + 3) - lh), screen.scroll));
        g.enableScissor((int) x - 2, (int) ly, (int) (x + w + 2), (int) (ly + lh));
        for (int i = 0; i < zips.size(); i++) {
            float ry = ly + i * (rh + 3) - screen.scroll;
            if (ry + rh < ly || ry > ly + lh) continue;
            String p = zips.get(i);
            boolean hv = SubScreen.inside(mx, my, x, ry, w, rh) && my >= ly && my < ly + lh;
            screen.pointer |= hv;
            Draw.rrect(g, x, ry, w, rh, 5, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
            Draw.text(g, fit(ItemPacksScreen.shortName(p), 0.85f, w - 16), x + 8, ry + 6, 0.85f, Draw.withAlpha(Theme.TEXT, a));
            screen.hits.add(new ItemPacksScreen.Hit(x, ry, w, rh, () -> confirmPublish(p), null));
        }
        g.disableScissor();
    }

    void confirmPublish(String pack) {
        String file = pack.startsWith("file/") ? pack.substring(5) : pack;
        var title = net.minecraft.network.chat.Component.literal("Publish « " + ItemPacksScreen.shortName(pack) + " »?");
        var body = net.minecraft.network.chat.Component.literal("Every Paranoia player will be able to download it, with your Minecraft name on it. "
                + "Only publish a pack you made or have the right to share.");
        Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
            Minecraft.getInstance().setScreen(screen.host());
            if (!ok) return;
            gg.aurora.CommunityPacks.publish(file, () -> {
                screen.publishing = false;
                screen.newest = true;
                gg.aurora.CommunityPacks.refresh(true);
            });
        }, title, body));
    }
}
