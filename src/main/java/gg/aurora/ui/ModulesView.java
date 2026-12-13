package gg.aurora.ui;

import gg.aurora.Boost;
import gg.aurora.Config;
import gg.aurora.Settings;
import gg.aurora.module.Module;
import gg.aurora.module.Modules;
import net.minecraft.client.gui.GuiGraphics;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.Minecraft;

/** Modules view of {@link ClickGuiScreen}: filters and search, module cards, performance card, settings drawer and the live panel. */
final class ModulesView {
    private final ClickGuiScreen screen;

    ModulesView(ClickGuiScreen screen) {
        this.screen = screen;
    }

    // ---------------------------------------------------------------- vue modules

    float toolbarY() {
        return screen.py + ClickGuiScreen.HEADER + 6;
    }

    void drawModules(GuiGraphics g, int mx, int my, float a) {
        float y = toolbarY();
        // filtres (segmenté) + recherche
        screen.filters.draw(g, screen.cx, y, 14, ClickGuiScreen.FILTERS, screen.filter, mx, my, screen.frameDt, a);
        screen.pointer |= screen.filters.hovered(mx, my);
        float fx = screen.cx + screen.filters.width(ClickGuiScreen.FILTERS, 0.75f) + 6;
        // onglet HUD : l'action principale de la page (éditer la disposition) vit dans la barre d'outils
        float actionW = 0;
        if (screen.tab == ClickGuiScreen.Tab.HUD && screen.query.isEmpty()) {
            actionW = 58;
            float ax = screen.cx + screen.cw - actionW;
            boolean ah = ClickGuiScreen.inside(mx, my, ax, y, actionW, 14);
            screen.pointer |= ah;
            float ae = screen.hv("edithud", ah).value;
            Draw.rrect(g, ax, y, actionW, 14, 4, Draw.withAlpha(Draw.lerpColor(Theme.accent(), 0xFFFFFF, 0.12f * ae), a));
            Draw.icon(g, Icons.MOVE, ax + 8, y + 7, 7, Draw.withAlpha(Theme.onAccent(), a));
            Draw.text(g, "Edit HUD", ax + 14, y + 3.6f, 0.78f, Draw.withAlpha(Theme.onAccent(), a));
            actionW += 6;
        }
        float sw = Math.max(60, screen.cx + screen.cw - actionW - fx), sx = fx;
        boolean sh = ClickGuiScreen.inside(mx, my, sx, y, sw, 14);
        screen.pointer |= sh;
        Draw.rrect(g, sx, y, sw, 14, 4, Draw.withAlpha(Theme.ROW, 0.95f * a));
        if (screen.searchFocus) Draw.ring(g, sx, y, sw, 14, 4, Draw.withAlpha(Theme.accent(), 0.7f * a));
        Draw.icon(g, Icons.SEARCH, sx + 8, y + 7, 6.5f, Draw.withAlpha(screen.searchFocus ? Theme.TEXT : Theme.TEXT_DIM, a));
        boolean caret = screen.searchFocus && (System.currentTimeMillis() / 530) % 2 == 0;
        if (screen.query.isEmpty()) Draw.text(g, "Search", sx + 14, y + 3.6f, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        else Draw.text(g, screen.query, sx + 14, y + 3.6f, 0.75f, Draw.withAlpha(Theme.TEXT, a));
        if (caret) Draw.rrect(g, sx + 14.5f + Draw.width(screen.query, 0.75f), y + 3, 0.7f, 8, 0.35f, Draw.withAlpha(0xFFFFFF, a));
        if (!screen.query.isEmpty()) {
            boolean xh = ClickGuiScreen.inside(mx, my, sx + sw - 13, y, 13, 14);
            Draw.centered(g, "×", sx + sw - 6.5f, y + 2.8f, 0.95f, Draw.withAlpha(xh ? Theme.TEXT : Theme.TEXT_DIM, a));
        }

        // réglages du module : page entière qui glisse par-dessus la grille
        screen.drawer.update(screen.frameDt, screen.selected != null ? 1 : 0);
        float d = Draw.clamp01(screen.drawer.value);
        screen.gridY = y + 20;
        screen.gridH = screen.py + screen.ph - ClickGuiScreen.FOOTER - 4 - screen.gridY;
        screen.drawerW = screen.cw;
        if (d < 0.99f) drawGrid(g, mx, my, screen.cx, screen.cw, a * (1 - d));
        if (d > 0.01f) {
            screen.drawerX = screen.cx + screen.cw * (1 - d) * 0.25f;
            g.enableScissor((int) screen.cx - 1, (int) screen.gridY - 2, (int) Math.ceil(screen.cx + screen.cw + 1), (int) Math.ceil(screen.gridY + screen.gridH + 2));
            drawDrawer(g, mx, my, screen.drawerX, screen.gridY - 1, screen.drawerW, screen.gridH + 1, a * Math.min(1, d * 1.5f));
            g.disableScissor();
        }
    }

    final List<Cell> cells = new ArrayList<>();
    float gridScroll, gridTarget, gridW;
    int gridCount, gridOn;

    void drawGrid(GuiGraphics g, int mx, int my, float x, float w, float a) {
        gridW = w;
        List<Module> mods = screen.visible();
        // 3 colonnes, 2 quand le tiroir est ouvert ; les cartes gardent une largeur lisible
        int cols = w > 300 ? 3 : 2;
        float cwid = (w - (cols - 1) * ClickGuiScreen.CARD_GAP) / cols;
        cells.clear();
        float cy = screen.gridY;
        String group = null;
        int col = 0;
        for (Module m : mods) {
            if (!java.util.Objects.equals(group, m.group)) {
                if (col != 0) cy += ClickGuiScreen.CARD_H + ClickGuiScreen.CARD_GAP;
                col = 0;
                group = m.group;
                if (cy > screen.gridY) cy += 3;
                cells.add(new Cell(null, group, x, cy, w));
                cy += 12;
            }
            cells.add(new Cell(m, null, x + col * (cwid + ClickGuiScreen.CARD_GAP), cy, cwid));
            col++;
            if (col == cols) {
                col = 0;
                cy += ClickGuiScreen.CARD_H + ClickGuiScreen.CARD_GAP;
            }
        }
        if (col != 0) cy += ClickGuiScreen.CARD_H + ClickGuiScreen.CARD_GAP;
        // Performance : la page montre ce qu'elle optimise ; carte de mesure sous les modules
        perfY = -1;
        if (screen.tab == ClickGuiScreen.Tab.OPTIMISATION && screen.query.isEmpty() && screen.filter == 0) {
            perfY = cy + 4;
            cy = perfY + 46 + ClickGuiScreen.CARD_GAP;
        }
        float maxScroll = Math.max(0, cy - screen.gridY - screen.gridH);
        gridTarget = Math.max(0, Math.min(maxScroll, gridTarget));
        gridScroll += (gridTarget - gridScroll) * (float) (1 - Math.exp(-screen.frameDt * 20));
        if (Math.abs(gridTarget - gridScroll) < 0.3f) gridScroll = gridTarget;
        Set<String> fav = ClickGuiScreen.favorites();
        g.enableScissor((int) x - 2, (int) screen.gridY - 2, (int) Math.ceil(x + w + 2), (int) Math.ceil(screen.gridY + screen.gridH));
        if (perfY >= 0) drawPerfCard(g, mx, my, x, perfY - gridScroll, w, a * screen.contentIn());
        int shown = 0;
        for (Cell c : cells) {
            float ry = c.y - gridScroll;
            if (ry + ClickGuiScreen.CARD_H < screen.gridY - 2 || ry > screen.gridY + screen.gridH) continue;
            // cascade d'entrée : 8 premières cartes décalées de 18 ms, le reste d'un coup
            float e = Settings.anim() ? Draw.easeOutCubic(((System.nanoTime() - screen.contentShownAt) / 1e9f * Settings.animFactor() - Math.min(shown, 8) * 0.018f) / 0.18f) : 1;
            shown++;
            float ca = a * e;
            ry += (1 - e) * 6 * screen.contentDir;
            if (c.m == null) {
                Draw.text(g, c.title.toUpperCase(Locale.ROOT), c.x + 1, ry + 2, 0.6f, Draw.withAlpha(Theme.TEXT_MUTED, ca));
                continue;
            }
            Module m = c.m;
            boolean h1 = ClickGuiScreen.inside(mx, my, c.x, ry, c.w, ClickGuiScreen.CARD_H) && my >= screen.gridY && my < screen.gridY + screen.gridH && !screen.presetOpen;
            screen.pointer |= h1;
            float hvv = screen.hv(m, h1).value;
            boolean sel = m == screen.selected;
            // carte : surface bg-2, survol +1 niveau, sélection = surface haute + anneau accent fin
            int bg = sel ? Theme.ROW_HOVER : Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, 0.6f * hvv);
            Draw.rrect(g, c.x, ry, c.w, ClickGuiScreen.CARD_H, 5, Draw.withAlpha(bg, 0.95f * ca));
            if (sel) Draw.ring(g, c.x, ry, c.w, ClickGuiScreen.CARD_H, 5, Draw.withAlpha(Theme.accent(), 0.55f * ca));
            Spring kn = screen.knobs.computeIfAbsent(m, mm -> Motion.knob(mm.enabled ? 1 : 0));
            kn.update(screen.frameDt, m.enabled ? 1 : 0);
            Draw.icon(g, m.icon, c.x + 10, ry + ClickGuiScreen.CARD_H / 2, 8, Draw.withAlpha(Draw.lerpColor(Theme.TEXT_DIM, Theme.accent(), Draw.clamp01(kn.value)), ca));
            boolean f = fav.contains(m.id);
            float starW = f || h1 ? 11 : 0;
            float maxName = c.w - 18 - 26 - starW;
            String name = m.name;
            while (Draw.width(name, 0.8f) > maxName && name.length() > 3) name = name.substring(0, name.length() - 2) + "…";
            Draw.text(g, name, c.x + 18, ry + 6.2f, 0.8f, Draw.withAlpha(Theme.TEXT, ca));
            if (f || h1) {
                boolean fh = ClickGuiScreen.inside(mx, my, c.x + c.w - 36, ry + 3, 11, 14);
                Draw.icon(g, f ? Icons.STAR_FILL : Icons.STAR, c.x + c.w - 31, ry + ClickGuiScreen.CARD_H / 2, 8, Draw.withAlpha(f ? 0xF5C84A : fh ? Theme.TEXT_DIM : Theme.TEXT_MUTED, ca));
            }
            Draw.toggle(g, c.x + c.w - 24, ry + (ClickGuiScreen.CARD_H - 10.5f) / 2, kn.value, kn.velocity, ca);
        }
        g.disableScissor();
        if (maxScroll > 0) {
            float bar = Math.max(14, screen.gridH * screen.gridH / (screen.gridH + maxScroll));
            Draw.rrect(g, x + w + 1.5f, screen.gridY + (screen.gridH - bar) * (gridScroll / maxScroll), 1.5f, bar, 0.75f, Draw.withAlpha(0xFFFFFF, 0.18f * a));
        }
        if (mods.isEmpty()) {
            String t = !screen.query.isEmpty() ? "No module matches \"" + screen.query + "\"" : screen.filter == 1 ? "No module enabled in " + screen.tab.label
                    : screen.filter == 2 ? "No favorites yet" : screen.filter == 3 ? "No heavy module in " + screen.tab.label : "No modules";
            String s = !screen.query.isEmpty() ? "Press Escape to clear the search" : screen.filter == 2 ? "Hover a module and click its star" : "Try another filter";
            Draw.centered(g, t, x + w / 2, screen.gridY + 28, 0.9f, Draw.withAlpha(Theme.TEXT, a));
            Draw.centered(g, s, x + w / 2, screen.gridY + 40, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
        gridCount = mods.size();
        gridOn = 0;
        for (Module m : mods) if (m.enabled) gridOn++;
    }

    float perfY = -1, benchX, benchY, benchW = 96;

    /** Mesure en direct (FPS, 1 % low) et lancement du benchmark : la screen.page Performance montre son effet. */
    void drawPerfCard(GuiGraphics g, int mx, int my, float x, float y, float w, float a) {
        Draw.rrect(g, x, y, w, 46, 6, Draw.withAlpha(Theme.ROW, 0.95f * a));
        int fps = Minecraft.getInstance().getFps(), low = gg.aurora.render.FrameStats.low1();
        Draw.text(g, "LIVE", x + 10, y + 6, 0.6f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        String f = String.valueOf(fps);
        Draw.text(g, f, x + 10, y + 13, 1.9f, Draw.withAlpha(Theme.TEXT, a));
        float fw = Draw.width(f, 1.9f);
        Draw.text(g, "FPS", x + 13 + fw, y + 23, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        if (low > 0) {
            String l = "1% low " + low;
            // rouge seulement quand les creux sont vraiment sous le rythme moyen (moins de 30 %)
            int lc = low < fps * 0.3f ? 0xF2545B : Theme.TEXT_DIM;
            Draw.text(g, l, x + 44 + fw, y + 23, 0.72f, Draw.withAlpha(lc, a));
        }
        Draw.text(g, "Boost: " + (Boost.active ? "on" : "off") + "  ·  cosmetics " + ClickGuiScreen.QUALITY[Math.max(0, Math.min(2, Settings.cosmeticQuality))],
                x + 10, y + 36, 0.62f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        benchX = x + w - benchW - 10;
        benchY = y + 15;
        boolean running = gg.aurora.Bench.running();
        boolean bh = !running && ClickGuiScreen.inside(mx, my, benchX, benchY, benchW, 16);
        screen.pointer |= bh;
        float be = screen.hv("bench", bh).value;
        Draw.rrect(g, benchX, benchY, benchW, 16, 4, Draw.withAlpha(Draw.lerpColor(Theme.ROW_HOVER, Theme.accent(), 0.25f * be), (running ? 0.5f : 1f) * a));
        Draw.centered(g, running ? "Benchmark running…" : "Run benchmark (~45 s)", benchX + benchW / 2, benchY + 4.4f, 0.75f, Draw.withAlpha(Theme.TEXT, a));
    }

    void drawDrawer(GuiGraphics g, int mx, int my, float x, float y, float w, float h, float a) {
        Module m = screen.selected;
        if (m == null) return;
        Draw.rrect(g, x, y, w, h, 7, Draw.withAlpha(Theme.TILE, 0.98f * a));
        // en-tête : icône, nom, coût ; à droite étoile, interrupteur, fermer
        Draw.icon(g, m.icon, x + 13, y + 12, 10, Draw.withAlpha(Theme.accent(), a));
        float maxName = w - 24 - 64;
        String name = m.name;
        while (Draw.width(name, 0.95f) > maxName && name.length() > 3) name = name.substring(0, name.length() - 2) + "…";
        Draw.text(g, name, x + 24, y + 5f, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        String meta = m.group + "  ·  ";
        Draw.text(g, meta, x + 24, y + 15f, 0.65f, Draw.withAlpha(Theme.TEXT_DIM, a));
        Draw.text(g, ClickGuiScreen.cost(m), x + 24 + Draw.width(meta, 0.65f), y + 15f, 0.65f, Draw.withAlpha(ClickGuiScreen.costColor(m), a));
        boolean xh = ClickGuiScreen.inside(mx, my, x + w - 17, y + 4, 13, 13);
        screen.pointer |= xh;
        Draw.rrect(g, x + w - 17, y + 4, 13, 13, 4, Draw.withAlpha(Theme.ROW_HOVER, (xh ? 0.95f : 0.5f) * a));
        Draw.centered(g, "×", x + w - 10.5f, y + 6.3f, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        Spring kn = screen.knobs.computeIfAbsent(m, mm -> Motion.knob(mm.enabled ? 1 : 0));
        Draw.toggle(g, x + w - 43, y + 5.5f, kn.value, kn.velocity, a);
        boolean f = ClickGuiScreen.favorites().contains(m.id);
        Draw.icon(g, f ? Icons.STAR_FILL : Icons.STAR, x + w - 53, y + 11, 9, Draw.withAlpha(f ? 0xF5C84A : Theme.TEXT_MUTED, a));
        screen.pointer |= ClickGuiScreen.inside(mx, my, x + w - 60, y + 3, 40, 16);
        if (m.conflict != null) Draw.text(g, "Duplicate: " + m.conflict, x + 8, y + 24, 0.64f, Draw.withAlpha(0xF2B84A, a));
        screen.detail.render(g, x + 2, y + 25, w - 4, h - 27, mx, my, a);
    }

    /** Live preview panel: module header, its settings, and nothing over the rest of the game view. */
    void drawLive(GuiGraphics g, int mx, int my) {
        Module m = screen.selected;
        float x = 8, y = 8, w = Math.min(ClickGuiScreen.LIVE_W, screen.width - 16), h = screen.height - 16;
        Draw.glow(g, x, y + 6, w, h, 16, Draw.withAlpha(0x000000, 0.3f));
        Draw.rrect(g, x, y, w, h, 9, Draw.withAlpha(Theme.PANEL, 0.94f));
        Draw.ring(g, x, y, w, h, 9, Draw.withAlpha(0xFFFFFF, 0.14f));
        Draw.icon(g, m.icon, x + 13, y + 12, 10, Draw.withAlpha(Theme.accent(), 1));
        String name = m.name;
        while (Draw.width(name, 0.95f) > w - 100 && name.length() > 3) name = name.substring(0, name.length() - 2) + "…";
        Draw.text(g, name, x + 24, y + 5f, 0.95f, Draw.withAlpha(Theme.TEXT, 1));
        Draw.text(g, "Live preview", x + 24, y + 15f, 0.65f, Draw.withAlpha(Theme.accent(), 1));
        Spring kn = screen.knobs.computeIfAbsent(m, mm -> Motion.knob(mm.enabled ? 1 : 0));
        kn.update(screen.frameDt, m.enabled ? 1 : 0);
        Draw.toggle(g, x + w - 75, y + 5.5f, kn.value, kn.velocity, 1);
        boolean dh = ClickGuiScreen.inside(mx, my, x + w - 42, y + 4, 36, 14);
        screen.pointer |= dh || ClickGuiScreen.inside(mx, my, x + w - 77, y + 3, 26, 16);
        Draw.rrect(g, x + w - 42, y + 4, 36, 14, 4, dh ? Draw.withAlpha(Theme.accent(), 1) : Draw.withAlpha(Theme.ROW_HOVER, 0.9f));
        Draw.centered(g, "Done", x + w - 24, y + 7.3f, 0.7f, Draw.withAlpha(Theme.TEXT, 1));
        screen.detail.render(g, x + 2, y + 25, w - 4, h - 27, mx, my, 1);
        String hint = "Drag on the game to look around  ·  Esc: back to the menu";
        float hw = Draw.width(hint, 0.7f) + 16, hx = x + w + (screen.width - x - w - hw) / 2;
        if (hx > x + w + 4) { // top of the view: the hotbar and chat own the bottom
            Draw.rrect(g, hx, 8, hw, 14, 5, Draw.withAlpha(Theme.PANEL, 0.9f));
            Draw.text(g, hint, hx + 8, 11, 0.7f, Draw.withAlpha(Theme.TEXT, 1));
        }
    }

    boolean liveClick(double mx, double my) {
        float x = 8, y = 8, w = Math.min(ClickGuiScreen.LIVE_W, screen.width - 16), h = screen.height - 16;
        if (!ClickGuiScreen.inside(mx, my, x, y, w, h)) {
            screen.liveDrag = true; // the rest of the screen is the game: dragging turns the camera
            return true;
        }
        if (ClickGuiScreen.inside(mx, my, x + w - 42, y + 4, 36, 14)) {
            screen.click(0.9f);
            Module m = screen.selected;
            screen.setLive(false);
            screen.select(m, false);
            return true;
        }
        if (ClickGuiScreen.inside(mx, my, x + w - 77, y + 3, 26, 16)) {
            screen.selected.toggle();
            screen.click(screen.selected.enabled ? 1.25f : 0.85f);
            Config.save();
            return true;
        }
        screen.detail.click(mx, my);
        return true;
    }

    static final class Cell {
        final Module m;
        final String title;
        final float x, y, w;

        Cell(Module m, String title, float x, float y, float w) {
            this.m = m;
            this.title = title;
            this.x = x;
            this.y = y;
            this.w = w;
        }
    }
}
