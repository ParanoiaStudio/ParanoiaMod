package gg.aurora.waypoint;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import gg.aurora.Settings;
import gg.aurora.ui.Draw;
import gg.aurora.ui.Icons;
import gg.aurora.ui.ItemPickerScreen;
import gg.aurora.ui.Spring;
import gg.aurora.ui.Theme;
import gg.aurora.ui.WaypointRows;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import gg.aurora.waypoint.WaypointsScreen.Field;
import gg.aurora.waypoint.WaypointsScreen.Line;

/** Right side of {@link WaypointsScreen}: the editor card (one waypoint, a group of them, or a folder) and its widgets. */
final class WaypointEditor {
    private final WaypointsScreen screen;

    WaypointEditor(WaypointsScreen screen) {
        this.screen = screen;
    }

    /** Delete confirmation pending (2nd screen.click). */
    long confirmDeleteUntil, confirmMergeUntil;
    // ---- editor: share bar open
    boolean sharing;
    String shareTo = "";
    // ---- editor: fallback scroll when the card is taller than the panel (zone + highlight on a small GUI scale)
    float cardScroll, cardMax;
    /** 0 = compact, 1 = airy: grows while there is free space under the card, so it fills the panel. */
    float breath;

    float L(float compact, float airy) {
        return compact + (airy - compact) * breath;
    }
    float clipTop = -1e9f, clipBottom = 1e9f;

    // ===================================================================== editor card

    void renderEditor(GuiGraphics g, int mx, int my, float a) {
        screen.ex = screen.lx + screen.lw + 8;
        screen.ey = screen.ly;
        screen.ew = screen.wx + screen.ww - 10 - screen.ex;
        screen.eh = screen.lh;
        screen.fieldOrder.clear();
        Draw.rrect(g, screen.ex, screen.ey, screen.ew, screen.eh, 8, Draw.withAlpha(0x000000, 0.22f * a));
        screen.multi.removeIf(w -> !WaypointStore.LIST.contains(w));
        if (!screen.multi.isEmpty()) {
            g.enableScissor((int) screen.ex, (int) screen.ey, (int) (screen.ex + screen.ew), (int) (screen.ey + screen.eh));
            bulkCard(g, mx, my, a);
            g.disableScissor();
            return;
        }
        screen.proxy = null;
        if (screen.selected == null) {
            float cy = screen.ey + screen.eh / 2 - 30;
            Draw.icon(g, Icons.PIN, screen.ex + screen.ew / 2, cy, 22, Draw.withAlpha(Theme.TEXT_MUTED, a));
            Draw.centered(g, "Select a waypoint", screen.ex + screen.ew / 2, cy + 18, 1f, Draw.withAlpha(Theme.TEXT, a));
            Draw.centered(g, "or create a new one", screen.ex + screen.ew / 2, cy + 30, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
            float bw = 130;
            action(g, "+ New waypoint here", screen.ex + screen.ew / 2 - bw / 2, cy + 46, bw, 18, true, false, mx, my, a, screen::newWaypoint);
            return;
        }
        g.enableScissor((int) screen.ex, (int) screen.ey, (int) (screen.ex + screen.ew), (int) (screen.ey + screen.eh));
        if (screen.selected instanceof Waypoint w) waypointCard(g, w, mx, my, a);
        else if (screen.selected instanceof Waypoint.Folder f) folderCard(g, f, mx, my, a);
        else if (screen.selected instanceof Waypoint.Group gr) groupCard(g, gr, mx, my, a);
        else if (screen.selected == WaypointsScreen.TOOLS) toolsCard(g, mx, my, a);
        g.disableScissor();
    }

    static final float PAD = 10;

    void waypointCard(GuiGraphics g, Waypoint w, int mx, int my, float a) {
        boolean isNew = w == screen.creating;
        float x0 = screen.ex + PAD, top = screen.ey + PAD - cardScroll, W = screen.ew - 2 * PAD;
        float bh = L(17, 21), by = screen.ey + screen.eh - bh - L(7, 10), sg = L(6, 16);
        g.enableScissor((int) screen.ex, (int) screen.ey, (int) (screen.ex + screen.ew), (int) (by - 6));
        clipTop = screen.ey;
        clipBottom = by - 6;

        // ---- top: name + meta, live preview on the right
        float pvw = Math.min(118, W * 0.38f), pvh = L(28, 38), pvx = screen.ex + screen.ew - PAD - pvw;
        Draw.rrect(g, pvx, top, pvw, pvh, 6, Draw.withAlpha(0x2A2F38, a));
        for (int i = 0; i * 8 < pvw - 6; i++) for (int j = 0; j * 8 < pvh - 6; j++) if ((i + j) % 2 == 0)
            g.fill((int) (pvx + 3 + i * 8), (int) (top + 3 + j * 8), (int) Math.min(pvx + pvw - 3, pvx + 3 + i * 8 + 8),
                    (int) Math.min(top + pvh - 3, top + 3 + j * 8 + 8), Draw.withAlpha(0x343A45, a));
        double d = screen.distance(w);
        WaypointHud.drawLabel(g, Minecraft.getInstance().font, w, pvx + pvw / 2, top + pvh / 2 + 7, d < 0 ? 50 : d, 0.85f);
        float nameW = pvx - 8 - x0;
        bigField(g, new Field("name", () -> w.name, v -> w.name = v, 32, false), x0 - 3, top - 2, nameW + 3, isNew ? "Name your waypoint" : "Name", mx, my, a);
        Waypoint.Folder in = WaypointStore.folder(w.folder);
        StringBuilder meta = new StringBuilder(dimName(w.dim));
        if (w.area) meta.append("  ·  ").append(w.sizeText());
        if (d >= 0) meta.append("  ·  ").append(WaypointHud.distText(d));
        float mxo = x0;
        if (isNew) {
            String t = w.area ? "New zone" : "New";
            float tw = Draw.width(t, 0.66f) + 10;
            Draw.rrect(g, x0, top + 19 + L(0, 3), tw, 10, 5, Draw.withAlpha(0xFFFFFF, a));
            Draw.text(g, t, x0 + 5, top + 21.5f + L(0, 3), 0.66f, Draw.withAlpha(0x000000, a));
            mxo += tw + 5;
        }
        Draw.text(g, meta.toString(), mxo, top + 20.5f + L(0, 3), 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));

        // ---- position : libellé + liens sur une ligne, champs pleine largeur dessous
        float y = top + pvh + sg;
        hair(g, x0, y - sg / 2, W, a);
        boolean shaped = w.area && w.blocks != null;
        caption(g, shaped ? "Blocks" : w.area ? "Corners" : "Position", x0, y, a);
        float rx = x0 + W;
        if (WaypointShare.canTeleport()) {
            String tp = isNew ? "Teleport" : "Teleport (T)";
            rx -= Draw.width(tp, 0.65f);
            link(g, tp, rx, y + 0.5f, mx, my, a, () -> WaypointShare.teleport(w));
            rx -= 10;
        }
        if (w.area) {
            rx -= Draw.width("Reselect", 0.65f);
            link(g, "Reselect", rx, y + 0.5f, mx, my, a, () -> {
                // la zone reste en place : ses coins ne changent qu'une fois la nouvelle sélection confirmée
                WaypointStore.save();
                Minecraft.getInstance().setScreen(null);
                if (shaped) ZoneEditor.startBlocks(w);
                else ZoneEditor.startZone(w);
            });
            rx -= 10;
        }
        rx -= Draw.width("Copy", 0.65f);
        link(g, "Copy", rx, y + 0.5f, mx, my, a, () -> {
            String c = w.area ? w.x + " " + w.y + " " + w.z + " " + w.x2 + " " + w.y2 + " " + w.z2 : w.x + " " + w.y + " " + w.z;
            Minecraft.getInstance().keyboardHandler.setClipboard(c);
            gg.aurora.ui.Toasts.push(Icons.COPY, "Coordinates copied", c, false);
        });
        Waypoint.Group grp = WaypointStore.group(w.group);
        if (grp != null && !isNew) {
            String gl = "Group: " + (grp.name.length() > 14 ? grp.name.substring(0, 13) + "…" : grp.name);
            rx -= 10 + Draw.width(gl, 0.65f);
            link(g, gl, rx, y + 0.5f, mx, my, a, () -> screen.select(grp));
        }
        y += L(10, 13);
        if (shaped) { // zone bloc par bloc : les coins ne se modifient pas à la main
            float fh = L(16, 20);
            Draw.rrect(g, x0, y, W, fh, 5, Draw.withAlpha(Theme.ROW, 0.6f * a));
            Draw.text(g, w.sizeText() + "  ·  " + w.minX() + " " + w.minY() + " " + w.minZ() + "  »  " + w.maxX() + " " + w.maxY() + " " + w.maxZ(),
                    x0 + 6, y + fh / 2 - 3, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
            y += fh;
        } else if (w.area) { // both corners on one line
            float half = (W - 12) / 2;
            xyz(g, w, false, x0, y, half, mx, my, a);
            Draw.icon(g, Icons.CHEVRONS, x0 + half + 6, y + L(16, 20) / 2, 6, Draw.withAlpha(Theme.TEXT_MUTED, a));
            y = xyz(g, w, true, x0 + half + 12, y, half, mx, my, a);
        } else {
            y = xyz(g, w, false, x0, y, W, mx, my, a);
        }

        // ---- dossier : libellé en ligne, puces à droite
        y += sg;
        float fl = Draw.width("Folder", 0.72f) + 10;
        caption(g, "Folder", x0, y + L(14, 17) / 2 - 3, a);
        y = folderChips(g, w, x0 + fl, y, W - fl, mx, my, a);

        // ---- deux cartes : étiquette | surbrillance du bloc
        y += sg + 2;
        float cgap = L(6, 8), lw0 = Math.round((W - cgap) * 0.56f), rw0 = W - cgap - lw0;
        float p = L(7, 9), rg = L(6, 9), hh = 11, ddH = L(16, 19), iconH = L(20, 24);
        float labelH = p + hh + rg + ddH + rg + L(10, 13) + rg + iconH + p;
        float hlH = p + hh + rg + 11 + rg + 17 + rg + 17 + p;
        float cardH = Math.max(labelH, hlH);
        float lx0 = x0, hx0 = x0 + lw0 + cgap;
        section(g, lx0, y, lw0, cardH, a);
        section(g, hx0, y, rw0, cardH, a);

        // Label
        float ix = lx0 + p, iw = lw0 - 2 * p, iy = y + p;
        sectionHead(g, "Label", false, ix, iy, iw, mx, my, a, null);
        iy += hh + rg;
        styleDropdown(g, w, ix, iy, iw, ddH, mx, my, a);
        iy += ddH + rg;
        colorRow(g, w, ix, iy, iw, mx, my, a);
        iy += L(10, 13) + rg;
        icon(g, w, ix, iy, iw, mx, my, a);

        // Highlight
        float hxi = hx0 + p, hw = rw0 - 2 * p, hy = y + p;
        sectionHead(g, w.area ? "Zone" : "Highlight", w.block, hxi, hy, hw, mx, my, a, () -> w.block = !w.block);
        boolean off = !w.block;
        float ha = off ? a * 0.45f : a;
        inert = off;
        hy += hh + rg;
        Draw.text(g, "Through walls", hxi, hy + 2, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, ha));
        switchAt(g, w.walls, hxi + hw - 20, hy, mx, my, ha, () -> w.walls = !w.walls);
        hy += 11 + rg;
        sliderStack(g, "Fill", w.fill, v -> w.fill = (float) v, hxi, hy, hw, mx, my, ha);
        hy += 17 + rg;
        sliderStack(g, "Outline", w.outline, v -> w.outline = (float) v, hxi, hy, hw, mx, my, ha);
        inert = false;
        float end = y + cardH;
        g.disableScissor();
        clipTop = -1e9f;
        clipBottom = 1e9f;
        // only scrolls when it really does not fit
        cardMax = end + cardScroll - (by - 8) > 2 ? end + cardScroll - (by - 8) : 0;
        // breathe into the free space (or tighten when it overflows); settles in a few frames
        float free = (by - 8) - (end + cardScroll);
        if (Math.abs(free) > 1.5f) breath = Draw.clamp01(breath + free / 240f);
        cardScroll = Math.max(0, Math.min(cardMax, cardScroll));
        if (cardMax > 2) {
            float vh = by - 6 - screen.ey, barH = Math.max(12, vh * vh / (vh + cardMax));
            Draw.rrect(g, screen.ex + screen.ew - 4, screen.ey + (vh - barH) * (cardScroll / cardMax), 2, barH, 1, Draw.withAlpha(0xFFFFFF, 0.25f * a));
        }

        // ---- actions
        Draw.rect(g, x0, by - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        if (sharing) {
            shareBar(g, w, x0, by, W, bh, mx, my, a);
        } else if (isNew) {
            float bg = L(4, 8), cw = Math.round(W * 0.28f);
            action(g, "Cancel", x0 + W - cw, by, cw, bh, false, false, mx, my, a, () -> {
                screen.creating = null;
                screen.select(null);
            });
            action(g, w.area ? "Create zone" : "Create waypoint", x0, by, W - cw - bg, bh, true, false, mx, my, a, () -> {
                if (w.name.isBlank()) w.name = w.area ? "Zone" : "Waypoint";
                WaypointStore.LIST.add(w);
                screen.creating = null;
                WaypointStore.save();
                screen.select(w);
            });
        } else {
            float bg = L(4, 8), third = (W - 3 * bg) / 4;
            boolean confirm = System.currentTimeMillis() < confirmDeleteUntil;
            boolean locked = WaypointStore.locked(w);
            action(g, "Share", x0, by, third, bh, false, false, mx, my, a, () -> sharing = true);
            action(g, "Duplicate", x0 + third + bg, by, third, bh, false, false, mx, my, a, () -> {
                Waypoint c = w.copy();
                c.name = w.name + " (copy)";
                c.locked = false;
                WaypointStore.LIST.add(c);
                WaypointStore.save();
                screen.select(c);
            });
            action(g, w.locked ? "Unlock" : "Lock", x0 + 2 * (third + bg), by, third, bh, false, false, mx, my, a, () -> {
                w.locked = !w.locked;
                screen.changed();
            });
            String delLabel = locked ? (w.locked ? "Locked" : "Folder locked") : confirm ? "Sure?" : "Delete";
            action(g, delLabel, x0 + 3 * (third + bg), by, third, bh, false, !locked, mx, my, a, () -> {
                if (locked) return;
                if (!confirm) {
                    confirmDeleteUntil = System.currentTimeMillis() + 2500;
                    return;
                }
                WaypointStore.LIST.remove(w);
                WaypointStore.pruneGroups();
                WaypointStore.save();
                screen.select(null);
            });
        }
    }

    Field shareField() {
        return new Field("share", () -> shareTo, v -> shareTo = v, 16, false);
    }

    /** First online player that completes what is typed (Tab / Enter takes it), or null. */
    String shareGuess() {
        if (shareTo.isEmpty()) return null;
        for (String n : WaypointShare.players(shareTo)) if (n.length() > shareTo.length()) return n;
        return null;
    }

    void sendTo(Waypoint w) {
        String g = shareGuess();
        if (g != null && WaypointShare.players(shareTo).stream().noneMatch(n -> n.equalsIgnoreCase(shareTo))) shareTo = g;
        if (!shareTo.isBlank()) WaypointShare.confirm(screen, w, shareTo.trim());
    }

    /** Share bar: player (with online suggestions) · Send · In chat · Copy code · close. */
    void shareBar(GuiGraphics g, Waypoint w, float x0, float by, float W, float bh, int mx, int my, float a) {
        float bg = L(4, 8), bw = L(46, 56), fw = W - 3 * bw - bh - 4 * bg;
        Field f = shareField();
        smallField(g, f, x0, by, fw, bh, "Player name", null, mx, my, a);
        String guess = shareGuess();
        if (guess != null && focused(f)) { // complétion en gris après le texte tapé
            float tx = x0 + 5 + Draw.width(screen.buf, 0.82f);
            if (tx + Draw.width(guess.substring(screen.buf.length()), 0.82f) < x0 + fw - 4 && guess.toLowerCase(Locale.ROOT).startsWith(screen.buf.toLowerCase(Locale.ROOT)))
                Draw.text(g, guess.substring(screen.buf.length()), tx, by + bh / 2 - 3.2f, 0.82f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        }
        float bx = x0 + fw + bg;
        action(g, "Send", bx, by, bw, bh, true, false, mx, my, a, () -> sendTo(w));
        action(g, "In chat", bx + bw + bg, by, bw, bh, false, false, mx, my, a, () -> WaypointShare.confirm(screen, w, null));
        action(g, "Copy code", bx + 2 * (bw + bg), by, bw, bh, false, false, mx, my, a, () -> WaypointShare.copy(w));
        float cx = x0 + W - bh;
        boolean hv = WaypointsScreen.inside(mx, my, cx, by, bh, bh);
        screen.pointer |= hv;
        Draw.rrect(g, cx, by, bh, bh, bh / 2, Draw.withAlpha(hv ? 0x333333 : 0x272727, a));
        Draw.centered(g, "×", cx + bh / 2, by + bh / 2 - 3.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
        hit(cx, by, bh, bh, () -> sharing = false);
        // joueurs en ligne : petites puces au-dessus de la barre, un clic remplit le champ
        List<String> online = WaypointShare.players(shareTo);
        online.removeIf(n -> n.equalsIgnoreCase(shareTo));
        if (online.isEmpty()) return;
        float ch = 14, cy = by - ch - 6, px = x0;
        float stripW = 0;
        int shown = 0;
        for (String n : online) {
            float cw = Draw.width(n, 0.75f) + 12;
            if (stripW + cw > fw + 3 * bw) break;
            stripW += cw + 3;
            shown++;
        }
        if (shown == 0) return;
        Draw.rrect(g, px - 3, cy - 3, stripW + 3, ch + 6, 9, Draw.withAlpha(0x1A1A1A, 0.97f * a));
        Draw.ring(g, px - 3, cy - 3, stripW + 3, ch + 6, 9, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        for (int i = 0; i < shown; i++) {
            String n = online.get(i);
            float cw = Draw.width(n, 0.75f) + 12;
            boolean h2 = WaypointsScreen.inside(mx, my, px, cy, cw, ch);
            screen.pointer |= h2;
            Draw.rrect(g, px, cy, cw, ch, ch / 2, Draw.withAlpha(h2 ? Theme.ROW_HOVER : Theme.ROW, a));
            Draw.text(g, n, px + 6, cy + ch / 2 - 3.2f, 0.75f, Draw.withAlpha(Theme.TEXT, a));
            hit(px, cy, cw, ch, () -> {
                shareTo = n;
                focusField(shareField());
            });
            px += cw + 3;
        }
    }

    /** Group card: same places as the waypoint card, every change applies to the whole selection. */
    void bulkCard(GuiGraphics g, int mx, int my, float a) {
        List<Waypoint> ws = new ArrayList<>(screen.multi);
        Waypoint first = ws.get(0);
        // stand-in: common values, or "mixed" markers so that any pick applies to all
        screen.proxy = first.copy();
        screen.proxy.name = first.name;
        boolean allVisible = true, allBlock = true, allWalls = true, allLocked = true;
        for (Waypoint w : ws) {
            if (!w.folder.equals(first.folder)) screen.proxy.folder = "\u0000";
            if (w.preset != first.preset) screen.proxy.preset = -1;
            if (!w.style.equals(first.style)) screen.proxy.style = "\u0000";
            allLocked &= w.locked;
            if (w.color != first.color) screen.proxy.color = -1;
            if (w.iconType != first.iconType) screen.proxy.iconType = -1;
            allVisible &= w.visible;
            allBlock &= w.block;
            allWalls &= w.walls;
        }
        screen.proxy.visible = allVisible;
        screen.proxy.block = allBlock;
        screen.proxy.walls = allWalls;
        screen.proxy.locked = allLocked;
        screen.snap = screen.proxy.copy();
        Waypoint w = screen.proxy;

        float x0 = screen.ex + PAD, top = screen.ey + PAD - cardScroll, W = screen.ew - 2 * PAD;
        float bh = L(17, 21), by = screen.ey + screen.eh - bh - L(7, 10), sg = L(6, 16), cg = L(9, 12);
        g.enableScissor((int) screen.ex, (int) screen.ey, (int) (screen.ex + screen.ew), (int) (by - 6));
        clipTop = screen.ey;
        clipBottom = by - 6;

        // ---- top: count + how to select, select all / clear on the right
        int n = ws.size();
        Draw.text(g, n + (n == 1 ? " waypoint selected" : " waypoints selected"), x0, top + 2.5f, 1.15f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "Right-click drag in the list  ·  Ctrl / Shift + click  ·  Esc to finish", x0, top + 20.5f + L(0, 3), 0.68f,
                Draw.withAlpha(Theme.TEXT_MUTED, a));
        float lx2 = x0 + W - Draw.width("Clear", 0.65f);
        link(g, "Clear", lx2, top + 4, mx, my, a, () -> {
            screen.multi.clear();
            screen.selected = null;
        });
        float sw0 = Draw.width("Select all", 0.65f);
        link(g, "Select all", lx2 - 12 - sw0, top + 4, mx, my, a, () -> screen.multi.addAll(screen.shownWaypoints()));

        float y = top + L(28, 38) + sg;
        Draw.rect(g, x0, y - 4, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        caption(g, "MOVE TO FOLDER", x0, y, a);
        y = folderChips(g, w, x0, y + cg, W, mx, my, a);

        y += sg;
        caption(g, "STYLE  ·  " + styleName(w).toUpperCase(Locale.ROOT), x0, y, a);
        int savedColor = w.color;
        if (w.color < 0) w.color = first.color; // thumbnails need a real color
        y = styles(g, w, x0, y + cg, W, mx, my, a);
        w.color = savedColor;
        screen.snap.color = savedColor;

        y += sg;
        float iconW = L(124, 140);
        caption(g, "COLOR", x0, y, a);
        caption(g, "ICON", x0 + W - iconW, y, a);
        float cy = y + cg, iconH = L(20, 24);
        float dot = Math.min(L(12, 16), (W - iconW - 12 - 8 * L(3, 5)) / 9);
        colors(g, () -> w.color, v -> w.color = v, x0, cy + (iconH - dot) / 2, W - iconW - 12, false, mx, my, a);
        icon(g, w, x0 + W - iconW, cy, iconW, mx, my, a);
        y = cy + iconH;

        y += sg;
        Draw.rect(g, x0, y - 4, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        float chipH = L(15, 18), cx = x0;
        cx += chip(g, Icons.EYE, "Shown", w.visible, cx, y, mx, my, a, () -> w.visible = !w.visible) + L(4, 6);
        cx += chip(g, Icons.LAYERS, "Highlight", w.block, cx, y, mx, my, a, () -> w.block = !w.block) + L(4, 6);
        cx += chip(g, Icons.GLOBE, "Through walls", w.walls, cx, y, mx, my, a, () -> w.walls = !w.walls) + L(4, 6);
        chip(g, Icons.LOCK, "Locked", w.locked, cx, y, mx, my, a, () -> w.locked = !w.locked);
        float ssw = (W - 14) / 2, sy = y + chipH + L(5, 10);
        slider(g, "Fill", w.fill, v -> w.fill = (float) v, x0, sy, ssw, mx, my, a);
        slider(g, "Outline", w.outline, v -> w.outline = (float) v, x0 + ssw + 14, sy, ssw, mx, my, a);
        float end = sy + 10;

        g.disableScissor();
        clipTop = -1e9f;
        clipBottom = 1e9f;
        cardMax = end + cardScroll - (by - 8) > 2 ? end + cardScroll - (by - 8) : 0;
        cardScroll = Math.max(0, Math.min(cardMax, cardScroll));
        float free = (by - 8) - (end + cardScroll);
        if (Math.abs(free) > 1.5f) breath = Draw.clamp01(breath + free / 240f);

        // ---- actions on the whole group
        Draw.rect(g, x0, by - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        boolean zones = n >= 2; // merge: zones and plain waypoints alike
        int nb = zones ? 4 : 3;
        float bg = L(4, 8), half = (W - (nb - 1) * bg) / nb;
        boolean confirm = System.currentTimeMillis() < confirmDeleteUntil;
        int locked = 0;
        for (Waypoint q : ws) if (WaypointStore.locked(q)) locked++;
        int deletable = n - locked;
        action(g, "Duplicate " + n, x0, by, half, bh, false, false, mx, my, a, () -> {
            List<Waypoint> copies = new ArrayList<>();
            for (Waypoint q : ws) {
                Waypoint c = q.copy();
                c.name = q.name + " (copy)";
                c.locked = false;
                WaypointStore.LIST.add(c);
                copies.add(c);
            }
            WaypointStore.save();
            screen.multi.clear();
            screen.multi.addAll(copies);
        });
        if (zones) { // zones seulement : fusion dans la première sélectionnée, 2e clic pour confirmer
            boolean sure = System.currentTimeMillis() < confirmMergeUntil;
            action(g, sure ? "Sure? Merge " + n : "Merge " + n, x0 + half + bg, by, half, bh, false, false, mx, my, a, () -> mergeSel(ws));
        }
        // group: far away the selection shows as one label (a trap and its ladders)
        action(g, "Group " + n, x0 + (zones ? 2 : 1) * (half + bg), by, half, bh, false, false, mx, my, a, () -> groupSel(ws));
        String del = deletable == 0 ? "Locked" : confirm ? "Sure? Delete " + deletable : "Delete " + deletable + (locked > 0 ? " (" + locked + " locked)" : "");
        action(g, del, x0 + (zones ? 3 : 2) * (half + bg), by, half, bh, false, deletable > 0, mx, my, a, () -> deleteSel(ws));
    }

    // ---- actions on a selection (group card buttons and the right-click bar)

    /** 2nd screen.click within 2.5 s merges into the first screen.selected waypoint. */
    void mergeSel(List<Waypoint> ws) {
        if (System.currentTimeMillis() >= confirmMergeUntil) {
            confirmMergeUntil = System.currentTimeMillis() + 2500;
            return;
        }
        confirmMergeUntil = 0;
        String err = ZoneEditor.merge(ws);
        if (err != null) {
            gg.aurora.ui.Toasts.push(Icons.INFO, "Merge", err, false);
            return;
        }
        gg.aurora.ui.Toasts.push(Icons.LAYERS, "Merged", ws.get(0).name + " · " + ws.get(0).sizeText(), false);
        screen.select(ws.get(0));
    }

    void groupSel(List<Waypoint> ws) {
        Waypoint.Group gr = new Waypoint.Group();
        gr.name = "Group " + (WaypointStore.GROUPS.size() + 1);
        gr.color = ws.get(0).color;
        WaypointStore.GROUPS.add(gr);
        for (Waypoint q : ws) q.group = gr.id;
        WaypointStore.pruneGroups();
        WaypointStore.save();
        screen.select(gr);
    }

    /** 2nd screen.click within 2.5 s deletes; locked waypoints stay. */
    void deleteSel(List<Waypoint> ws) {
        if (ws.stream().allMatch(WaypointStore::locked)) return;
        if (System.currentTimeMillis() >= confirmDeleteUntil) {
            confirmDeleteUntil = System.currentTimeMillis() + 2500;
            return;
        }
        for (Waypoint q : ws) if (!WaypointStore.locked(q)) WaypointStore.LIST.remove(q);
        WaypointStore.pruneGroups();
        WaypointStore.save();
        confirmDeleteUntil = 0;
        screen.multi.clear();
        screen.selected = null;
    }

    void templateSel(List<Waypoint> ws) {
        if (Minecraft.getInstance().player == null) return;
        Templates.Template t = Templates.create(Minecraft.getInstance(), "Template " + (Templates.all().size() + 1), ws);
        if (t == null) {
            gg.aurora.ui.Toasts.push(Icons.INFO, "Template", "None of them is in this dimension", false);
            return;
        }
        gg.aurora.ui.Toasts.push(Icons.LAYERS, "Template saved", t.name + " · in « Templates », top of the menu", false);
    }

    // ---- right-click box selection: drag over rows, release = action bar

    boolean boxing, bar;
    double boxX0, boxY0, boxX1, boxY1;
    float barX, barY;
    final float[] barRect = new float[4];

    void boxSelect() {
        screen.multi.clear();
        screen.multi.addAll(screen.sweepBase);
        double x0 = Math.min(boxX0, boxX1), x1 = Math.max(boxX0, boxX1), y0 = Math.min(boxY0, boxY1), y1 = Math.max(boxY0, boxY1);
        if (x1 < screen.lx || x0 > screen.lx + screen.lw) return;
        float listY = screen.ly + 43;
        for (Line l : screen.lines) {
            float ry = listY + l.y() - screen.scroll;
            if (l.item() instanceof Waypoint w && ry < y1 + 0.5 && ry + l.h() > y0) screen.multi.add(w);
        }
    }

    /** Context menu at the release point of a right-screen.click box: actions on the selection. */
    void selectionBar(GuiGraphics g, int mx, int my, float a) {
        if (screen.multi.isEmpty()) bar = false;
        if (!bar || boxing) return;
        List<Waypoint> ws = new ArrayList<>(screen.multi);
        int n = ws.size();
        boolean allLocked = ws.stream().allMatch(q -> q.locked), noDel = ws.stream().allMatch(WaypointStore::locked);
        boolean sureDel = System.currentTimeMillis() < confirmDeleteUntil, sureMerge = System.currentTimeMillis() < confirmMergeUntil;
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        labels.add(allLocked ? "Unlock" : "Lock");
        runs.add(() -> {
            for (Waypoint q : ws) q.locked = !allLocked;
            WaypointStore.save();
            bar = false;
        });
        labels.add("Create group");
        runs.add(() -> groupSel(ws));
        if (n >= 2) {
            labels.add(sureMerge ? "Click again to merge" : "Merge into one zone");
            runs.add(() -> {
                mergeSel(ws);
                bar = System.currentTimeMillis() < confirmMergeUntil; // stays open for the 2nd click
            });
        }
        labels.add("Save as template");
        runs.add(() -> {
            templateSel(ws);
            bar = false;
        });
        int del = labels.size();
        labels.add(noDel ? "Locked, cannot delete" : sureDel ? "Click again to delete" : "Delete selected");
        runs.add(() -> {
            deleteSel(ws);
            bar = System.currentTimeMillis() < confirmDeleteUntil;
        });
        float rh = 14, pad = 3, w = 0;
        for (String l : labels) w = Math.max(w, Draw.width(l, 0.75f));
        w += 18;
        float h = labels.size() * rh + pad * 2;
        float x = Math.max(screen.wx + 4, Math.min(screen.wx + screen.ww - 4 - w, barX + 2)), y = Math.max(screen.wy + 4, Math.min(screen.wy + screen.wh - 4 - h, barY + 2));
        barRect[0] = x;
        barRect[1] = y;
        barRect[2] = w;
        barRect[3] = h;
        Draw.glow(g, x, y + 2, w, h, 8, Draw.withAlpha(0x000000, 0.55f * a));
        Draw.rrect(g, x, y, w, h, 4, Draw.withAlpha(0x161616, 0.98f * a));
        Draw.ring(g, x, y, w, h, 4, Draw.withAlpha(0xFFFFFF, 0.12f * a));
        hit(x, y, w, h, () -> {}); // the menu's background swallows its clicks (registered before its rows)
        for (int i = 0; i < labels.size(); i++) {
            float ry = y + pad + i * rh;
            boolean off = i == del && noDel, hv = !off && WaypointsScreen.inside(mx, my, x + 2, ry, w - 4, rh);
            screen.pointer |= hv;
            if (hv) Draw.rrect(g, x + 2, ry, w - 4, rh, 3, Draw.withAlpha(i == del ? 0x4A2226 : 0x2E2E2E, a));
            int col = off ? Theme.TEXT_MUTED : i == del ? 0xF0605A : Theme.TEXT;
            Draw.text(g, labels.get(i), x + 9, ry + 4, 0.75f, Draw.withAlpha(col, a));
            if (!off) hit(x + 2, ry, w - 4, rh, runs.get(i));
        }
    }

    void folderCard(GuiGraphics g, Waypoint.Folder f, int mx, int my, float a) {
        float x0 = screen.ex + PAD, top = screen.ey + PAD, W = screen.ew - 2 * PAD;
        Draw.icon(g, Icons.FOLDER, x0 + 6, top + 9, 12, Draw.withAlpha(f.color, a));
        bigField(g, new Field("name", () -> f.name, v -> f.name = v, 32, false), x0 + 13, top, W - 13, "Folder name", mx, my, a);
        int n = 0;
        for (Waypoint w : WaypointStore.LIST) if (w.folder.equals(f.id)) n++;
        Draw.text(g, n + (n == 1 ? " waypoint" : " waypoints"), x0 + 16, top + 23.5f, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float y = top + 46;
        Draw.rect(g, x0, y - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        caption(g, "COLOR", x0, y, a);
        y = colors(g, () -> f.color, v -> f.color = v, x0, y + 10, Math.min(W, 200), false, mx, my, a) + 9;
        caption(g, "DISPLAY", x0, y, a);
        y += 10;
        float cx = x0;
        cx += chip(g, Icons.EYE, "Shown", f.visible, cx, y, mx, my, a, () -> f.visible = !f.visible) + 4;
        chip(g, Icons.LOCK, "Locked", f.locked, cx, y, mx, my, a, () -> f.locked = !f.locked);
        y += 24;
        chip(g, Icons.PIN, "New waypoint in this folder", false, x0, y, mx, my, a, screen::newWaypoint);
        Draw.text(g, "Tip: drag waypoints from the list onto a folder", x0, y + 22, 0.66f, Draw.withAlpha(Theme.TEXT_MUTED, a));

        float bh = L(17, 21), by = screen.ey + screen.eh - bh - L(7, 10);
        Draw.rect(g, x0, by - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        boolean confirm = System.currentTimeMillis() < confirmDeleteUntil;
        action(g, f.locked ? "Locked" : confirm ? "Sure? Its waypoints stay, without folder" : "Delete folder", x0, by, W, bh, false, !f.locked,
                mx, my, a, () -> {
                    if (f.locked) return;
                    if (!confirm) {
                        confirmDeleteUntil = System.currentTimeMillis() + 2500;
                        return;
                    }
                    for (Waypoint w : WaypointStore.LIST) if (w.folder.equals(f.id)) w.folder = "";
                    WaypointStore.FOLDERS.remove(f);
                    WaypointStore.save();
                    screen.select(null);
                });
    }

    /** Group: name, color, fold screen.distance; save it as a template, or ungroup. */
    void groupCard(GuiGraphics g, Waypoint.Group gr, int mx, int my, float a) {
        float x0 = screen.ex + PAD, top = screen.ey + PAD, W = screen.ew - 2 * PAD;
        Draw.icon(g, Icons.LAYERS, x0 + 6, top + 9, 12, Draw.withAlpha(gr.color, a));
        bigField(g, new Field("name", () -> gr.name, v -> gr.name = v, 32, false), x0 + 13, top, W - 13, "Group name", mx, my, a);
        List<Waypoint> members = new ArrayList<>();
        for (Waypoint w : WaypointStore.LIST) if (w.group.equals(gr.id)) members.add(w);
        int n = members.size();
        Draw.text(g, n + (n == 1 ? " waypoint" : " waypoints") + "  ·  one label from " + gr.collapse + " blocks away", x0 + 16, top + 23.5f, 0.72f,
                Draw.withAlpha(Theme.TEXT_MUTED, a));
        float y = top + 46;
        hair(g, x0, y - 5, W, a);
        caption(g, "COLOR", x0, y, a);
        y = colors(g, () -> gr.color, v -> gr.color = v, x0, y + 10, Math.min(W, 200), false, mx, my, a) + 12;
        sliderStack(g, "Fold into one label beyond", gr.collapse + " blocks", (gr.collapse - 8) / 240f,
                v -> gr.collapse = 8 + (int) Math.round(v * 20) * 12, x0, y, Math.min(W, 240), mx, my, a);
        y += 28;
        chip(g, Icons.CHECK, "Select its waypoints", false, x0, y, mx, my, a, () -> {
            screen.select(null);
            screen.multi.addAll(members);
        });
        Draw.text(g, "A template pastes this group again later, around you, turned to the way you face.", x0, y + 24, 0.66f,
                Draw.withAlpha(Theme.TEXT_MUTED, a));
        Draw.text(g, "Stand where you will stand next time, face a cardinal direction, then save.", x0, y + 33, 0.66f,
                Draw.withAlpha(Theme.TEXT_MUTED, a));

        float bh = L(17, 21), by = screen.ey + screen.eh - bh - L(7, 10), bg = L(4, 8), half = (W - bg) / 2;
        Draw.rect(g, x0, by - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        action(g, "Save as template", x0, by, half, bh, true, false, mx, my, a, () -> {
            if (Minecraft.getInstance().player == null || n == 0) return;
            Templates.Template t = Templates.create(Minecraft.getInstance(), gr);
            if (t == null) gg.aurora.ui.Toasts.push(Icons.INFO, "Template", "None of its waypoints is in this dimension", false);
            else gg.aurora.ui.Toasts.push(Icons.LAYERS, "Template saved", t.name + " · in « Templates », top of the menu", false);
        });
        boolean sure = System.currentTimeMillis() < screen.confirmUngroupUntil;
        action(g, sure ? "Sure? Waypoints stay" : "Ungroup", x0 + half + bg, by, half, bh, false, true, mx, my, a, () -> {
            if (!sure) {
                screen.confirmUngroupUntil = System.currentTimeMillis() + 2500;
                return;
            }
            for (Waypoint w : members) w.group = "";
            WaypointStore.GROUPS.remove(gr);
            WaypointStore.save();
            screen.select(null);
        });
    }

    /** Templates (paste, delete), Xaero's Minimap import, clear the unlocked waypoints. */
    void toolsCard(GuiGraphics g, int mx, int my, float a) {
        float x0 = screen.ex + PAD, top = screen.ey + PAD - cardScroll, W = screen.ew - 2 * PAD;
        float bh = L(17, 21), by = screen.ey + screen.eh - bh - L(7, 10), rh = 22;
        g.enableScissor((int) screen.ex, (int) screen.ey, (int) (screen.ex + screen.ew), (int) (by - 6));
        clipTop = screen.ey;
        clipBottom = by - 6;
        Draw.icon(g, Icons.LAYERS, x0 + 6, top + 9, 12, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "Templates", x0 + 16, top + 2.5f, 1.15f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "A set of waypoints saved once, pasted anywhere, turned to face where you look.", x0, top + 18, 0.72f,
                Draw.withAlpha(Theme.TEXT_MUTED, a));
        float y = top + 34;
        List<Templates.Template> ts = Templates.all();
        String[] steps = {"Right-click and drag over waypoints in the list", "Click « Template » in the bar that opens",
                "Here: stand where it goes, face the same way, « Paste here »"};
        if (ts.isEmpty()) { // first use: how to make one, in 3 steps
            for (int i = 0; i < steps.length; i++) {
                Draw.rrect(g, x0, y, 13, 13, 6.5f, Draw.withAlpha(0x4DA3FF, 0.9f * a));
                Draw.centered(g, String.valueOf(i + 1), x0 + 6.5f, y + 3, 0.72f, Draw.withAlpha(0x0B1A2A, a));
                Draw.text(g, steps[i], x0 + 19, y + 3, 0.78f, Draw.withAlpha(Theme.TEXT_DIM, a));
                y += 18;
            }
            y += 4;
        } else {
            caption(g, "SAVED · " + ts.size(), x0, y, a);
            y += 11;
        }
        for (int i = 0; i < ts.size(); i++) {
            Templates.Template t = ts.get(i);
            Draw.rrect(g, x0, y, W, rh - 2, 5, Draw.withAlpha(Theme.ROW, 0.7f * a));
            Draw.text(g, t.name, x0 + 6, y + 3, 0.85f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, t.waypoints.size() + (t.waypoints.size() == 1 ? " waypoint" : " waypoints") + " · saved facing "
                    + new String[]{"south", "west", "north", "east"}[Math.floorMod(t.facing, 4)], x0 + 6, y + 12, 0.62f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            float bw = 46;
            boolean sure = screen.confirmTemplate == i && System.currentTimeMillis() < screen.confirmTemplateUntil;
            final int k = i;
            action(g, sure ? "Sure?" : "Delete", x0 + W - bw - 3, y + 3, bw, rh - 8, false, true, mx, my, a, () -> {
                if (!sure) {
                    screen.confirmTemplate = k;
                    screen.confirmTemplateUntil = System.currentTimeMillis() + 2500;
                    return;
                }
                Templates.all().remove(t);
                Templates.save();
                screen.confirmTemplate = -1;
            });
            action(g, "Paste here", x0 + W - 2 * bw - 8, y + 3, bw, rh - 8, true, false, mx, my, a, () -> {
                if (Minecraft.getInstance().player == null) return;
                int c = Templates.apply(Minecraft.getInstance(), t);
                gg.aurora.ui.Toasts.push(Icons.LAYERS, "Template pasted", t.name + " · " + c + " waypoints", false);
                screen.select(WaypointStore.GROUPS.get(WaypointStore.GROUPS.size() - 1));
            });
            y += rh;
        }
        if (!ts.isEmpty()) {
            Draw.text(g, "New one: " + steps[0].toLowerCase(Locale.ROOT) + ", then « Template ».", x0, y + 2, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            y += 14;
        }

        y += 8;
        caption(g, "IMPORT FROM XAERO'S MINIMAP", x0, y, a);
        y += 11;
        if (screen.xaeroWorlds.isEmpty()) {
            Draw.text(g, "No Xaero waypoints found in .minecraft/xaero/minimap.", x0, y + 2, 0.7f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            y += 14;
        }
        for (java.nio.file.Path p : screen.xaeroWorlds) {
            Draw.rrect(g, x0, y, W, rh - 2, 5, Draw.withAlpha(Theme.ROW, 0.7f * a));
            String name = p.getFileName().toString();
            while (name.length() > 1 && Draw.width(name, 0.8f) > W - 70) name = name.substring(0, name.length() - 2) + "…";
            Draw.text(g, name, x0 + 6, y + 6, 0.8f, Draw.withAlpha(Theme.TEXT, a));
            action(g, "Import", x0 + W - 49, y + 3, 46, rh - 8, false, false, mx, my, a, () -> {
                int c = XaeroImport.importWorld(p);
                gg.aurora.ui.Toasts.push(Icons.PIN, "Xaero import", c == 0 ? "Nothing new to import" : c + " waypoints, locked, in a new folder", false);
            });
            y += rh;
        }
        float end = y;
        g.disableScissor();
        clipTop = -1e9f;
        clipBottom = 1e9f;
        cardMax = end + cardScroll - (by - 8) > 2 ? end + cardScroll - (by - 8) : 0;
        cardScroll = Math.max(0, Math.min(cardMax, cardScroll));

        Draw.rect(g, x0, by - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        long n = WaypointStore.LIST.stream().filter(w -> !WaypointStore.locked(w)).count();
        boolean sure = System.currentTimeMillis() < screen.confirmClearUntil;
        String label = n == 0 ? "Nothing to clear: every waypoint is locked" : sure ? "Sure? Delete " + n + " unlocked waypoints" : "Clear " + n + " unlocked waypoints";
        action(g, label, x0, by, W, bh, false, n > 0, mx, my, a, () -> {
            if (n == 0) return;
            if (!sure) {
                screen.confirmClearUntil = System.currentTimeMillis() + 2500;
                return;
            }
            WaypointStore.clearUnlocked();
            screen.confirmClearUntil = 0;
        });
    }

    // ===================================================================== editor widgets

    /** Section désactivée (interrupteur coupé) : dessinée en retrait, rien n'y est cliquable. */
    boolean inert;

    void hit(float x, float y, float w, float h, Runnable run) {
        if (inert) return;
        // clipped by the card's scroll area: only the visible part is clickable
        float y0 = Math.max(y, clipTop), y1 = Math.min(y + h, clipBottom);
        if (y1 <= y0) return;
        y = y0;
        h = y1 - y0;
        screen.actionRects.add(new float[]{x, y, w, h});
        screen.actionRuns.add(run);
    }

    static void hair(GuiGraphics g, float x, float y, float w, float a) {
        Draw.rect(g, x, y, w, 0.6f, Draw.withAlpha(0xFFFFFF, 0.07f * a));
    }

    static void caption(GuiGraphics g, String s, float x, float y, float a) {
        // libellés en casse normale (pas de capitales espacées)
        String c = s.isEmpty() ? s : s.charAt(0) + s.substring(1).toLowerCase(Locale.ROOT);
        Draw.text(g, c, x, y, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    void link(GuiGraphics g, String s, float x, float y, int mx, int my, float a, Runnable run) {
        float w = Draw.width(s, 0.65f);
        boolean hv = WaypointsScreen.inside(mx, my, x - 2, y - 2, w + 4, 9);
        screen.pointer |= hv;
        Draw.text(g, s, x, y, 0.65f, Draw.withAlpha(hv ? Theme.TEXT : Theme.TEXT_DIM, a));
        if (hv) Draw.rect(g, x, y + 6.5f, w, 0.6f, Draw.withAlpha(Theme.TEXT, a));
        hit(x - 2, y - 2, w + 4, 9, () -> {
            run.run();
            screen.changed();
        });
    }

    boolean focused(Field f) {
        return screen.focus != null && screen.focus.key().equals(f.key());
    }

    void focusField(Field f) {
        screen.focus = f;
        screen.buf = f.get().get();
        fresh = false;
    }

    /** True right after « + Folder »: the first WaypointsScreen.key typed replaces the default name. */
    boolean fresh;

    String shown(Field f, boolean on) {
        boolean blink = on && (System.nanoTime() / 500_000_000L) % 2 == 0;
        return (on ? screen.buf : f.get().get()) + (blink ? "|" : "");
    }

    /** Title-size field without a box: a box only shows on hover / while typing. */
    void bigField(GuiGraphics g, Field f, float x, float y, float w, String placeholder, int mx, int my, float a) {
        screen.fieldOrder.add(f);
        boolean on = focused(f), hv = WaypointsScreen.inside(mx, my, x, y, w, 19);
        screen.pointer |= hv && !on;
        if (on || hv) Draw.rrect(g, x, y, w, 19, 5, Draw.withAlpha(on ? Theme.ROW_HOVER : Theme.ROW, (on ? 0.95f : 0.6f) * a));
        if (on) Draw.ring(g, x, y, w, 19, 5, Draw.withAlpha(0xFFFFFF, 0.6f * a));
        String t = shown(f, on);
        boolean empty = f.get().get().isEmpty() && !on;
        float sc = 1.15f;
        while (t.length() > 1 && Draw.width(t, sc) > w - 18) t = t.substring(1);
        Draw.text(g, empty ? placeholder : t, x + 4, y + 4.5f, sc, Draw.withAlpha(empty ? Theme.TEXT_MUTED : Theme.TEXT, a));
        if (hv && !on) Draw.icon(g, Icons.PENCIL, x + w - 8, y + 9.5f, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
        hit(x, y, w, 19, () -> focusField(f));
    }

    void smallField(GuiGraphics g, Field f, float x, float y, float w, float h, String placeholder, String prefix, int mx, int my, float a) {
        screen.fieldOrder.add(f);
        boolean on = focused(f), hv = WaypointsScreen.inside(mx, my, x, y, w, h);
        screen.pointer |= hv && !on;
        Draw.rrect(g, x, y, w, h, 5, Draw.withAlpha(on ? Theme.ROW_HOVER : hv ? Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, 0.5f) : Theme.ROW, 0.95f * a));
        if (on) Draw.ring(g, x, y, w, h, 5, Draw.withAlpha(0xFFFFFF, 0.6f * a));
        float tx = x + 5;
        if (prefix != null) {
            Draw.text(g, prefix, tx, y + h / 2 - 3, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            tx += Draw.width(prefix, 0.72f) + 4;
        }
        String t = shown(f, on);
        boolean empty = f.get().get().isEmpty() && !on;
        while (t.length() > 1 && Draw.width(t, 0.82f) > x + w - 4 - tx) t = t.substring(1);
        Draw.text(g, empty ? placeholder : t, tx, y + h / 2 - 3.2f, 0.82f, Draw.withAlpha(empty ? Theme.TEXT_MUTED : Theme.TEXT, a));
        hit(x, y, w, h, () -> focusField(f));
    }

    /** X / Y / Z on one line + a button that takes the current position. Returns the next y. */
    float xyz(GuiGraphics g, Waypoint w, boolean second, float x, float y, float colW, int mx, int my, float a) {
        float h = L(16, 20), bw = h, gp = L(3, 5), fw = (colW - bw - 3 * gp) / 3;
        String sfx = second ? "2" : "";
        smallField(g, new Field("x" + sfx, () -> String.valueOf(second ? w.x2 : w.x), v -> {
            if (second) w.x2 = WaypointsScreen.parseInt(v, w.x2);
            else w.x = WaypointsScreen.parseInt(v, w.x);
        }, 9, true), x, y, fw, h, null, "X", mx, my, a);
        smallField(g, new Field("y" + sfx, () -> String.valueOf(second ? w.y2 : w.y), v -> {
            if (second) w.y2 = WaypointsScreen.parseInt(v, w.y2);
            else w.y = WaypointsScreen.parseInt(v, w.y);
        }, 9, true), x + fw + gp, y, fw, h, null, "Y", mx, my, a);
        smallField(g, new Field("z" + sfx, () -> String.valueOf(second ? w.z2 : w.z), v -> {
            if (second) w.z2 = WaypointsScreen.parseInt(v, w.z2);
            else w.z = WaypointsScreen.parseInt(v, w.z);
        }, 9, true), x + 2 * (fw + gp), y, fw, h, null, "Z", mx, my, a);
        float bx = x + colW - bw;
        boolean hv = WaypointsScreen.inside(mx, my, bx, y, bw, h);
        screen.pointer |= hv;
        Draw.rrect(g, bx, y, bw, h, 5, Draw.withAlpha(hv ? 0xFFFFFF : Theme.ROW, 0.95f * a));
        Draw.icon(g, Icons.PIN, bx + bw / 2, y + h / 2, 8, Draw.withAlpha(hv ? 0x000000 : Theme.TEXT, a));
        if (hv) tooltip(g, "Use my position", bx + bw / 2, y - 11, a);
        hit(bx, y, bw, h, () -> {
            if (Minecraft.getInstance().player == null) return;
            BlockPos p = second ? Minecraft.getInstance().player.blockPosition() : Minecraft.getInstance().player.blockPosition().below();
            if (second) {
                w.x2 = p.getX();
                w.y2 = p.getY();
                w.z2 = p.getZ();
            } else {
                w.x = p.getX();
                w.y = p.getY();
                w.z = p.getZ();
                w.dim = Minecraft.getInstance().level.dimension().identifier().toString();
            }
            screen.focus = null;
            screen.changed();
        });
        return y + h;
    }

    void tooltip(GuiGraphics g, String s, float cx, float y, float a) {
        float tw = Draw.width(s, 0.7f) + 8;
        Draw.rrect(g, cx - tw / 2, y, tw, 10, 4, Draw.withAlpha(0x000000, 0.85f * a));
        Draw.text(g, s, cx - tw / 2 + 4, y + 2.2f, 0.7f, Draw.withAlpha(0xFFFFFF, a));
    }

    /** Folder chips that wrap: No folder, each folder, + New. Returns the next y. */
    float folderChips(GuiGraphics g, Waypoint w, float x, float y, float colW, int mx, int my, float a) {
        float cx = x, cy = y, h = L(14, 17), gp = L(3, 5);
        List<Waypoint.Folder> fs = WaypointStore.FOLDERS;
        for (int i = -1; i <= fs.size(); i++) {
            Waypoint.Folder f = i >= 0 && i < fs.size() ? fs.get(i) : null;
            boolean add = i == fs.size();
            String label = add ? "+ New" : f == null ? "None" : f.name;
            float cw = Draw.width(label, 0.75f) + (f != null ? 17 : 10) + L(0, 6);
            if (cx + cw > x + colW && cx > x) {
                cx = x;
                cy += h + gp;
            }
            String id = f == null ? "" : f.id;
            boolean sel = !add && id.equals(w.folder);
            boolean hv = WaypointsScreen.inside(mx, my, cx, cy, cw, h);
            screen.pointer |= hv && !sel;
            if (sel) Draw.rrect(g, cx, cy, cw, h, h / 2, Draw.withAlpha(0xFFFFFF, a));
            else {
                Draw.rrect(g, cx, cy, cw, h, h / 2, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
                if (add) Draw.ring(g, cx, cy, cw, h, h / 2, Draw.withAlpha(0xFFFFFF, 0.2f * a));
            }
            float tx = cx + 5 + L(0, 3);
            if (f != null) {
                Draw.rrect(g, tx, cy + h / 2 - 2.5f, 5, 5, 2.5f, Draw.withAlpha(f.color, a));
                tx += 7;
            }
            Draw.text(g, label, tx, cy + h / 2 - 3.2f, 0.75f, Draw.withAlpha(sel ? 0x000000 : add ? Theme.TEXT_DIM : Theme.TEXT, a));
            final Waypoint.Folder ff = f;
            hit(cx, cy, cw, h, () -> {
                if (add) {
                    Waypoint.Folder nf = screen.addFolder();
                    w.folder = nf.id;
                } else {
                    w.folder = ff == null ? "" : ff.id;
                    if (ff != null) ff.collapsed = false;
                }
                screen.changed();
            });
            cx += cw + gp;
        }
        return cy + h;
    }

    // ---- styles: the built-in presets, then the player's own (LabelStyles), as one list of indexes

    static int styleCount() {
        return Waypoint.PRESETS.length + LabelStyles.all().size();
    }

    static String styleName(int i) {
        int n = Waypoint.PRESETS.length;
        return i < n ? Waypoint.PRESETS[i] : LabelStyles.all().get(i - n).name;
    }

    static String styleName(Waypoint w) {
        if ("\u0000".equals(w.style)) return "Mixed";
        LabelStyles.Style s = LabelStyles.get(w.style);
        if (s != null) return s.name;
        return w.preset < 0 ? "Mixed" : Waypoint.PRESETS[Math.min(Waypoint.PRESETS.length - 1, w.preset)];
    }

    static boolean styleIs(Waypoint w, int i) {
        int n = Waypoint.PRESETS.length;
        return i < n ? LabelStyles.get(w.style) == null && w.preset == i : LabelStyles.all().get(i - n).id.equals(w.style);
    }

    static void setStyle(Waypoint w, int i) {
        int n = Waypoint.PRESETS.length;
        if (i < n) {
            w.preset = i;
            w.style = "";
        } else w.style = LabelStyles.all().get(i - n).id;
    }

    /** Every label style as small live thumbnails. Returns the next y. */
    float styles(GuiGraphics g, Waypoint w, float x, float y, float colW, int mx, int my, float a) {
        int n = styleCount();
        float gp = L(3, 6), tw = (colW - (n - 1) * gp) / n, th = L(24, 36);
        int saved = w.preset;
        String savedStyle = w.style;
        for (int i = 0; i < n; i++) {
            float tx = x + i * (tw + gp);
            w.preset = saved;
            w.style = savedStyle;
            boolean sel = styleIs(w, i), hv = WaypointsScreen.inside(mx, my, tx, y, tw, th);
            screen.pointer |= hv && !sel;
            Draw.rrect(g, tx, y, tw, th, 5, Draw.withAlpha(sel ? Theme.ROW_HOVER : hv ? Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, 0.5f) : Theme.ROW, 0.95f * a));
            if (sel) Draw.ring(g, tx, y, tw, th, 5, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            g.enableScissor((int) tx + 1, (int) y + 1, (int) (tx + tw - 1), (int) (y + th - 1));
            setStyle(w, i);
            WaypointHud.drawLabel(g, Minecraft.getInstance().font, w, tx + tw / 2, y + th / 2 + 7, 24, L(0.5f, 0.6f));
            if (i == Waypoint.NONE) Draw.centered(g, "None", tx + tw / 2, y + th / 2 - 3, 0.6f, Draw.withAlpha(Theme.TEXT_DIM, a));
            g.disableScissor();
            if (hv) tooltip(g, styleName(i), tx + tw / 2, y - 11, a);
            final int k = i;
            hit(tx, y, tw, th, () -> {
                setStyle(w, k);
                screen.changed();
            });
        }
        w.preset = saved;
        w.style = savedStyle;
        return y + th;
    }

    /** Color dots + hex field. Returns the next y. */
    float colors(GuiGraphics g, Supplier<Integer> get, Consumer<Integer> set, float x, float y, float colW, boolean hex, int mx, int my, float a) {
        int[] cols = WaypointRows.Palette.COLORS;
        // the hex field only shows when there is room for it next to full-size dots
        if (hex && colW < cols.length * 15 + 56) hex = false;
        float hexW = hex ? 50 : 0;
        float gp = L(3, 5), s = Math.min(L(12, 16), (colW - hexW - (hex ? 6 : 0) - (cols.length - 1) * gp) / cols.length);
        int cur = get.get() < 0 ? -1 : get.get() & 0xFFFFFF;
        for (int i = 0; i < cols.length; i++) {
            float sx = x + i * (s + gp);
            boolean hv = WaypointsScreen.inside(mx, my, sx, y, s, s);
            screen.pointer |= hv;
            if (cols[i] == cur) Draw.ring(g, sx - 2, y - 2, s + 4, s + 4, (s + 4) / 2, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            Draw.rrect(g, sx, y, s, s, s / 2, Draw.withAlpha(cols[i], a));
            if (hv && cols[i] != cur) Draw.ring(g, sx, y, s, s, s / 2, Draw.withAlpha(0xFFFFFF, 0.5f * a));
            final int c = cols[i];
            hit(sx, y, s, s, () -> {
                set.accept(c);
                screen.changed();
            });
        }
        if (hex) {
            float hx = x + colW - hexW;
            smallField(g, new Field("hex", () -> get.get() < 0 ? "" : String.format(Locale.ROOT, "%06X", get.get() & 0xFFFFFF), v -> {
                String t = v.replace("#", "").trim();
                if (t.length() == 6) {
                    try {
                        set.accept(Integer.parseInt(t, 16));
                    } catch (NumberFormatException ignored) {
                        // keep the old color until the code is valid
                    }
                }
            }, 7, false), hx, y - 1.5f, hexW, s + 3, null, "#", mx, my, a);
        }
        return y + s;
    }

    /** Icon slot (screen.click: pick an item) + kind switch + "held item". Returns the next y. */
    float icon(GuiGraphics g, Waypoint w, float x, float y, float colW, int mx, int my, float a) {
        float s = L(20, 24);
        boolean hv = WaypointsScreen.inside(mx, my, x, y, s, s);
        screen.pointer |= hv;
        Draw.rrect(g, x, y, s, s, 5, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
        Draw.ring(g, x, y, s, s, 5, Draw.withAlpha(0xFFFFFF, (hv ? 0.3f : 0.14f) * a));
        ItemStack st = w.iconType == 3 ? ItemStack.EMPTY : Waypoints.iconStack(w);
        boolean img = w.iconType == 3;
        if (img && LabelStyles.drawImage(g, w.icon, x + s / 2, y + s / 2, s - 6, a)) {
            // image drawn
        } else if (w.iconType == 1 && !st.isEmpty()) g.renderItem(st, Math.round(x + s / 2 - 8), Math.round(y + s / 2 - 8));
        else if (w.iconType == 2) Draw.centered(g, w.name.isEmpty() ? "?" : w.name.substring(0, 1).toUpperCase(), x + s / 2, y + 6.5f, 0.9f, Draw.withAlpha(Theme.TEXT, a));
        else Draw.rrect(g, x + s / 2 - 1.5f, y + s / 2 - 1.5f, 3, 3, 1.5f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        if (hv) tooltip(g, img ? (w.icon.isEmpty() ? "Pick an image" : w.icon + " · click: next") : st.isEmpty() ? "Pick an item" : st.getHoverName().getString(), x + s / 2, y - 11, a);
        hit(x, y, s, s, () -> {
            if (img) nextImage(w);
            else Minecraft.getInstance().setScreen(new ItemPickerScreen(screen, w.icon, v -> {
                w.icon = v;
                w.iconType = 1;
                screen.changed();
            }));
        });
        // kind: none / item / initial / image, as a small segmented switch
        String[] kinds = {"None", "Item", "Aa", "Img"};
        float kx = x + s + L(6, 8), kh = L(14, 17), ky = y + (s - kh) / 2;
        float kw = 0;
        for (String k : kinds) kw += Draw.width(k, 0.72f) + 10;
        Draw.rrect(g, kx, ky, kw + 2, kh, kh / 2, Draw.withAlpha(Theme.ROW, 0.9f * a));
        float cx = kx + 1;
        for (int i = 0; i < kinds.length; i++) {
            float cw = Draw.width(kinds[i], 0.72f) + 10;
            boolean sel = w.iconType == i, h2 = WaypointsScreen.inside(mx, my, cx, ky, cw, kh);
            screen.pointer |= h2 && !sel;
            if (sel) Draw.rrect(g, cx, ky + 1, cw, kh - 2, (kh - 2) / 2, Draw.withAlpha(0xFFFFFF, a));
            Draw.text(g, kinds[i], cx + 5, ky + kh / 2 - 3.1f, 0.72f, Draw.withAlpha(sel ? 0x000000 : Theme.TEXT_DIM, a));
            final int k = i;
            hit(cx, ky, cw, kh, () -> {
                if (k == 3 && w.iconType != 3) {
                    nextImage(w);
                    return;
                }
                w.iconType = k;
                screen.changed();
            });
            cx += cw;
        }
        // take the item in hand (image kind: open the icons folder instead)
        float hx = kx + kw + L(8, 10), hw = kh + 2;
        if (img && hx + hw <= x + colW) {
            boolean h3 = WaypointsScreen.inside(mx, my, hx, ky - 1, hw, kh + 2);
            screen.pointer |= h3;
            Draw.rrect(g, hx, ky - 1, hw, kh + 2, 5, Draw.withAlpha(h3 ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
            Draw.icon(g, Icons.FOLDER, hx + hw / 2, ky + kh / 2, 8, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (h3) tooltip(g, "Open the icons folder (PNG)", hx + hw / 2, ky - 12, a);
            hit(hx, ky - 1, hw, kh + 2, () -> {
                LabelStyles.reloadImages();
                LabelStyles.openFolder();
            });
        } else if (hx + hw <= x + colW) {
            boolean h3 = WaypointsScreen.inside(mx, my, hx, ky - 1, hw, kh + 2);
            screen.pointer |= h3;
            Draw.rrect(g, hx, ky - 1, hw, kh + 2, 5, Draw.withAlpha(h3 ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
            Draw.icon(g, Icons.BAG, hx + hw / 2, ky + kh / 2, 8, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (h3) tooltip(g, "Use the item in my hand", hx + hw / 2, ky - 12, a);
            hit(hx, ky - 1, hw, kh + 2, () -> {
                if (Minecraft.getInstance().player == null) return;
                ItemStack h = Minecraft.getInstance().player.getMainHandItem();
                if (h.isEmpty()) return;
                w.icon = BuiltInRegistries.ITEM.getKey(h.getItem()).toString();
                w.iconType = 1;
                screen.changed();
            });
        }
        return y + s;
    }

    /** Next PNG of the icons folder as the icon; with none there, opens the folder. */
    void nextImage(Waypoint w) {
        List<String> imgs = LabelStyles.images();
        if (imgs.isEmpty()) {
            gg.aurora.ui.Toasts.push(Icons.INFO, "Image icons", "Put PNG images in this folder, then pick « Img » again", false);
            LabelStyles.openFolder();
            return;
        }
        int i = w.iconType == 3 ? imgs.indexOf(w.icon) : -1;
        w.icon = imgs.get((i + 1) % imgs.size());
        w.iconType = 3;
        screen.changed();
    }

    /** Toggle chip: icon + label, filled when on. Returns its width. */
    float chip(GuiGraphics g, String icon, String label, boolean on, float x, float y, int mx, int my, float a, Runnable toggle) {
        float h = L(15, 18), w = Draw.width(label, 0.75f) + L(22, 28);
        boolean hv = WaypointsScreen.inside(mx, my, x, y, w, h);
        screen.pointer |= hv;
        Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(on ? 0xFFFFFF : hv ? Theme.ROW_HOVER : Theme.ROW, (on ? 1f : 0.9f) * a));
        if (!on) Draw.ring(g, x, y, w, h, h / 2, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        float ix = x + L(9, 11);
        Draw.icon(g, icon, ix, y + h / 2, 7, Draw.withAlpha(on ? 0x000000 : Theme.TEXT_DIM, a));
        Draw.text(g, label, ix + 7, y + h / 2 - 3.2f, 0.75f, Draw.withAlpha(on ? 0x000000 : Theme.TEXT_DIM, a));
        hit(x, y, w, h, () -> {
            toggle.run();
            screen.changed();
        });
        return w;
    }

    /** Carte de section (Label, Highlight) : fond légèrement relevé, fin contour. */
    static void section(GuiGraphics g, float x, float y, float w, float h, float a) {
        Draw.rrect(g, x, y, w, h, 7, Draw.withAlpha(0xFFFFFF, 0.035f * a));
        Draw.ring(g, x, y, w, h, 7, Draw.withAlpha(0xFFFFFF, 0.07f * a));
    }

    /** En-tête de section : titre à gauche, interrupteur à droite. */
    void sectionHead(GuiGraphics g, String title, boolean on, float x, float y, float w, int mx, int my, float a, Runnable toggle) {
        Draw.text(g, title, x, y + 1.5f, 0.85f, Draw.withAlpha(Theme.TEXT, a));
        if (toggle != null) switchAt(g, on, x + w - 20, y, mx, my, a, toggle);
    }

    void switchAt(GuiGraphics g, boolean on, float x, float y, int mx, int my, float a, Runnable toggle) {
        boolean hv = !inert && WaypointsScreen.inside(mx, my, x - 2, y - 2, 24, 14.5f);
        screen.pointer |= hv;
        Draw.toggle(g, x, y, on ? 1 : 0, 0, a);
        hit(x - 2, y - 2, 24, 14.5f, () -> {
            toggle.run();
            screen.changed();
        });
    }

    /** Couleurs : pastilles + puce « # » qui bascule la ligne en champ hexadécimal. */
    boolean hexEdit;

    void colorRow(GuiGraphics g, Waypoint w, float x, float y, float colW, int mx, int my, float a) {
        float s = L(10, 13), chipW = 18;
        if (hexEdit && (screen.focus == null || !screen.focus.key().equals("hex"))) hexEdit = false;
        if (hexEdit) {
            // pastille de la couleur en cours + champ sur le reste de la ligne (Entrée ou clic ailleurs : retour aux pastilles)
            Draw.rrect(g, x, y - 1.5f, s + 3, s + 3, (s + 3) / 2, Draw.withAlpha(w.color, a));
            smallField(g, screen.focus, x + s + 8, y - 1.5f, colW - s - 8, s + 3, null, "#", mx, my, a);
            return;
        }
        int[] cols = WaypointRows.Palette.COLORS;
        float gp = Math.min(L(3, 5), (colW - chipW - 4 - cols.length * 8) / (cols.length - 1));
        float d = Math.min(s, (colW - chipW - 4 - (cols.length - 1) * gp) / cols.length);
        colors(g, () -> w.color, v -> w.color = v, x, y + (s - d) / 2, colW - chipW - 4, false, mx, my, a);
        float cx = x + colW - chipW;
        boolean known = false;
        for (int c : cols) known |= c == (w.color & 0xFFFFFF);
        boolean hv = !inert && WaypointsScreen.inside(mx, my, cx, y - 1.5f, chipW, s + 3);
        screen.pointer |= hv;
        Draw.rrect(g, cx, y - 1.5f, chipW, s + 3, (s + 3) / 2, Draw.withAlpha(known ? (hv ? Theme.ROW_HOVER : Theme.ROW) : w.color, a));
        if (!known) Draw.ring(g, cx - 2, y - 3.5f, chipW + 4, s + 7, (s + 7) / 2, Draw.withAlpha(0xFFFFFF, 0.9f * a));
        Draw.centered(g, "#", cx + chipW / 2, y + s / 2 - 3, 0.75f, Draw.withAlpha(known ? Theme.TEXT_DIM : WaypointHud.contrast(w.color), a));
        if (hv) tooltip(g, "Custom color", cx + chipW / 2, y - 13, a);
        hit(cx, y - 1.5f, chipW, s + 3, () -> {
            hexEdit = true;
            focusField(new Field("hex", () -> String.format(Locale.ROOT, "%06X", w.color & 0xFFFFFF), v -> {
                String t = v.replace("#", "").trim();
                if (t.length() == 6) {
                    try {
                        w.color = Integer.parseInt(t, 16);
                    } catch (NumberFormatException ignored) {
                        // garde l'ancienne couleur tant que le code n'est pas valide
                    }
                }
            }, 7, false));
        });
    }

    // ---- liste déroulante des styles : bouton dans la carte, menu dessiné par-dessus tout en fin de frame
    boolean styleOpen, styleWasOpen;
    Waypoint styleFor;
    float styleX, styleY, styleW, styleH;

    void styleDropdown(GuiGraphics g, Waypoint w, float x, float y, float wd, float h, int mx, int my, float a) {
        boolean hv = !inert && WaypointsScreen.inside(mx, my, x, y, wd, h);
        screen.pointer |= hv;
        boolean open = styleOpen && styleFor == w;
        Draw.rrect(g, x, y, wd, h, 5, Draw.withAlpha(open || hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
        if (open) Draw.ring(g, x, y, wd, h, 5, Draw.withAlpha(0xFFFFFF, 0.5f * a));
        Draw.text(g, "Style", x + 6, y + h / 2 - 3, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        String name = styleName(w);
        Draw.text(g, name, x + 10 + Draw.width("Style", 0.72f), y + h / 2 - 3.2f, 0.8f, Draw.withAlpha(Theme.TEXT, a));
        g.pose().pushMatrix();
        g.pose().translate(x + wd - 8, y + h / 2);
        if (open) g.pose().rotate((float) Math.PI);
        Draw.icon(g, Icons.CARET_DOWN, 0, 0, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
        g.pose().popMatrix();
        styleX = x;
        styleY = y;
        styleW = wd;
        styleH = h;
        hit(x, y, wd, h, () -> {
            styleOpen = !styleWasOpen;
            styleFor = w;
        });
    }

    /** Menu des styles : une ligne par style avec son aperçu réel. */
    void stylePopover(GuiGraphics g, int mx, int my, float a) {
        if (!styleOpen || !(screen.selected instanceof Waypoint w) || styleFor != w || !screen.multi.isEmpty()) {
            styleOpen = false;
            return;
        }
        int n = styleCount();
        // shortcut: no scroll in this menu, rows shrink when there are many styles; a scroll if people make dozens
        float rh = Math.max(14, Math.min(22, (screen.wh - 40) / (n + 1))), pw = Math.max(styleW, 150), ph = (n + 1) * rh + 6;
        float px = Math.min(styleX, screen.wx + screen.ww - 8 - pw), py = styleY + styleH + 3;
        if (py + ph > screen.wy + screen.wh - 6) py = styleY - 3 - ph;
        if (py < screen.wy + 6) py = screen.wy + 6;
        Draw.glow(g, px, py + 3, pw, ph, 10, Draw.withAlpha(0x000000, 0.5f * a));
        Draw.rrect(g, px, py, pw, ph, 7, Draw.withAlpha(0x1A1A1A, 0.99f * a));
        Draw.ring(g, px, py, pw, ph, 7, Draw.withAlpha(0xFFFFFF, 0.12f * a));
        // registered before the rows: clicks are matched last-first, so the rows win and the gaps hit nothing below
        hit(px, py, pw, ph, () -> {});
        int saved = w.preset;
        String savedStyle = w.style;
        for (int i = 0; i < n; i++) {
            float ry = py + 3 + i * rh;
            w.preset = saved;
            w.style = savedStyle;
            boolean sel = styleIs(w, i), hv = WaypointsScreen.inside(mx, my, px + 3, ry, pw - 6, rh);
            screen.pointer |= hv;
            if (sel || hv) Draw.rrect(g, px + 3, ry, pw - 6, rh, 5, Draw.withAlpha(sel ? Theme.ROW_HOVER : Theme.ROW, a));
            float tx = px + 7, tw = 62, th = rh - 4;
            Draw.rrect(g, tx, ry + 2, tw, th, 4, Draw.withAlpha(0x2A2F38, a));
            g.enableScissor((int) tx + 1, (int) ry + 3, (int) (tx + tw - 1), (int) (ry + 2 + th - 1));
            setStyle(w, i);
            WaypointHud.drawLabel(g, Minecraft.getInstance().font, w, tx + tw / 2, ry + 2 + th / 2 + 6, 24, 0.55f);
            g.disableScissor();
            Draw.text(g, styleName(i), tx + tw + 8, ry + rh / 2 - 3.2f, 0.8f, Draw.withAlpha(sel ? Theme.TEXT : Theme.TEXT_DIM, a));
            if (sel) Draw.icon(g, Icons.CHECK, px + pw - 12, ry + rh / 2, 7, Draw.withAlpha(Theme.TEXT, a));
            final int k = i;
            hit(px + 3, ry, pw - 6, rh, () -> {
                setStyle(w, k);
                styleOpen = false;
                screen.changed();
            });
        }
        w.preset = saved;
        w.style = savedStyle;
        float ry = py + 3 + n * rh;
        boolean hv = WaypointsScreen.inside(mx, my, px + 3, ry, pw - 6, rh);
        screen.pointer |= hv;
        if (hv) Draw.rrect(g, px + 3, ry, pw - 6, rh, 5, Draw.withAlpha(Theme.ROW, a));
        Draw.icon(g, Icons.PENCIL, px + 12, ry + rh / 2, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
        Draw.text(g, "Make or edit styles…", px + 22, ry + rh / 2 - 3.2f, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
        hit(px + 3, ry, pw - 6, rh, () -> {
            styleOpen = false;
            WaypointStore.save();
            Minecraft.getInstance().setScreen(new LabelStyleScreen(screen));
        });
    }

    /** Slider en deux lignes (libellé + valeur, puis piste pleine largeur) pour les colonnes étroites. */
    void sliderStack(GuiGraphics g, String label, float v, DoubleConsumer set, float x, float y, float w, int mx, int my, float a) {
        sliderStack(g, label, v < 0.01f ? "None" : Math.round(v * 100) + "%", v, set, x, y, w, mx, my, a);
    }

    void sliderStack(GuiGraphics g, String label, String t, float v, DoubleConsumer set, float x, float y, float w, int mx, int my, float a) {
        Draw.text(g, label, x, y, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        Draw.text(g, t, x + w - Draw.width(t, 0.7f), y, 0.7f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float ty = y + 10;
        boolean hv = !inert && WaypointsScreen.inside(mx, my, x - 3, ty - 4, w + 6, 11);
        screen.pointer |= hv;
        Draw.rrect(g, x, ty + 1.5f, w, 2, 1, Draw.withAlpha(Theme.ROW_HOVER, a));
        Draw.rrect(g, x, ty + 1.5f, Math.max(0, (w - 8) * v + 4), 2, 1, Draw.withAlpha(Theme.accent(), a));
        float k = x + (w - 8) * v;
        Draw.rrect(g, k, ty - 1.5f, 8, 8, 4, Draw.withAlpha(hv ? 0xFFFFFF : 0xE6E4F0, a));
        hit(x - 3, ty - 4, w + 6, 11, () -> {
            screen.slide = set;
            screen.slideX = x + 4;
            screen.slideW = w - 8;
        });
    }

    /** Compact slider: label, thin track, value. Drag anywhere on it. */
    void slider(GuiGraphics g, String label, float v, DoubleConsumer set, float x, float y, float w, int mx, int my, float a) {
        float lw0 = 38, vw = 26, tx = x + lw0, tw = w - lw0 - vw;
        Draw.text(g, label, x, y + 2, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        boolean hv = WaypointsScreen.inside(mx, my, tx - 3, y - 2, tw + 6, 12);
        screen.pointer |= hv;
        Draw.rrect(g, tx, y + 4, tw, 2, 1, Draw.withAlpha(Theme.ROW_HOVER, a));
        Draw.rrect(g, tx, y + 4, tw * v, 2, 1, Draw.withAlpha(Theme.accent(), a));
        float k = tx + tw * v;
        Draw.rrect(g, k - 4, y + 1, 8, 8, 4, Draw.withAlpha(hv ? 0xFFFFFF : 0xE6E4F0, a));
        String t = v < 0.01f ? "None" : Math.round(v * 100) + "%";
        Draw.text(g, t, x + w - Draw.width(t, 0.7f), y + 2, 0.7f, Draw.withAlpha(Theme.TEXT_DIM, a));
        hit(tx - 3, y - 2, tw + 6, 12, () -> {
            screen.slide = set;
            screen.slideX = tx;
            screen.slideW = tw;
        });
    }

    static String dimName(String dim) {
        return switch (dim) {
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "End";
            default -> dim;
        };
    }

    /** Action button (primary = accent, danger = red). Remembered for the screen.click. */
    void action(GuiGraphics g, String label, float x, float y, float w, float h, boolean primary, boolean danger,
                        int mx, int my, float a, Runnable run) {
        boolean hv = WaypointsScreen.inside(mx, my, x, y, w, h);
        screen.pointer |= hv;
        // DA : principal = pilule blanche, texte noir ; secondaire = pilule grise au fin contour ; danger = rouge sombre
        int fill = primary ? (hv ? 0xDADADA : 0xFFFFFF) : danger ? (hv ? 0x8A2A2A : 0x4A2226) : hv ? 0x333333 : 0x272727;
        Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(fill, a));
        if (!primary) Draw.ring(g, x, y, w, h, h / 2, Draw.withAlpha(danger ? 0xE8473E : 0xFFFFFF, (danger ? 0.4f : 0.14f + 0.16f * (hv ? 1 : 0)) * a));
        float sc = Math.min(0.85f, (w - 8) / Math.max(1, Draw.width(label, 1f)));
        Draw.centered(g, label, x + w / 2, y + h / 2 - 3.3f, sc, Draw.withAlpha(primary ? 0x000000 : danger ? 0xFFC9C9 : Theme.TEXT, a));
        hit(x, y, w, h, run);
    }
}
