package gg.aurora.ui;

import static gg.aurora.ui.Draw.fit;
import static gg.aurora.ui.ModsScreen.AMBER;
import static gg.aurora.ui.ModsScreen.GREEN;
import static gg.aurora.ui.ModsScreen.RED;
import gg.aurora.HotLoader;
import gg.aurora.ModManager;
import gg.aurora.ModManager.Hit;
import gg.aurora.ModManager.Installed;
import gg.aurora.ModManager.Kind;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The rows of {@link ModsScreen} (one class per kind of line) and the small drawing helpers they share with its project page. */
final class ModsRows {
    private ModsRows() {}

    static List<String> wrap(String s, float scale, float max, int maxLines) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (Draw.width(next, scale) <= max || line.isEmpty()) {
                line.setLength(0);
                line.append(next);
            } else {
                out.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (!line.isEmpty()) out.add(line.toString());
        if (out.size() > maxLines) {
            List<String> cut = new ArrayList<>(out.subList(0, maxLines));
            cut.set(maxLines - 1, fit(cut.get(maxLines - 1) + " " + out.get(maxLines), scale, max));
            return cut;
        }
        for (int i = 0; i < out.size(); i++) out.set(i, fit(out.get(i), scale, max));
        return out;
    }

    /** Two lines of different widths: as many words as fit on the first, the rest cut with « … » on the second. */
    static String[] twoLines(String s, float scale, float w1, float w2) {
        String[] words = s.trim().split("\\s+");
        StringBuilder first = new StringBuilder();
        int i = 0;
        for (; i < words.length; i++) {
            String next = first.isEmpty() ? words[i] : first + " " + words[i];
            if (Draw.width(next, scale) > w1 && !first.isEmpty()) break;
            first.setLength(0);
            first.append(next);
        }
        String one = fit(first.toString(), scale, w1);
        if (i >= words.length) return new String[]{one};
        return new String[]{one, fit(String.join(" ", java.util.Arrays.copyOfRange(words, i, words.length)), scale, w2)};
    }

    static String downloads(long n) {
        if (n >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", n / 1e6);
        if (n >= 1_000) return String.format(Locale.ROOT, "%.0fk", n / 1e3);
        return Long.toString(n);
    }

    /** Small button drawn inside a row. */
    static void rowPill(Rows.Host h, GuiGraphics g, String l, float x, float y, float w, float bh, boolean primary, boolean on, boolean rowHover,
                                int mx, int my, float a) {
        boolean hov = on && rowHover && Rows.inside(mx, my, x, y, w, bh);
        if (hov) h.pointer();
        int fill = !on ? Theme.ROW : primary ? (hov ? 0xDADADA : 0xFFFFFF) : (hov ? 0x3A3A3A : Theme.ROW_HOVER);
        Draw.rrect(g, x, y, w, bh, bh / 2, Draw.withAlpha(fill, 0.95f * a));
        Draw.centered(g, l, x + w / 2, y + (bh - 6.2f) / 2, 0.75f, Draw.withAlpha(!on ? Theme.TEXT_MUTED : primary ? 0x000000 : Theme.TEXT, a));
    }

    /** List row: hover lifts the surface, a hairline separates rows. */
    static void listBase(Rows.Row r, GuiGraphics g, float x, float y, float w, float a) {
        float e = r.hover.value;
        if (e > 0.01f) Draw.rrect(g, x, y, w, r.height(), 6, Draw.withAlpha(Theme.ROW_HOVER, 0.75f * e * a));
        // liste à plat, comme les réglages : un filet sous chaque ligne
        Draw.rect(g, x + 6, y + r.height() - 0.6f, w - 12, 0.6f, Draw.withAlpha(0xFFFFFF, 0.06f * a));
    }

    // ================================================================ badges

    /**
     * Whether a store mod starts without a restart, as a small pill ending at {@code right}. Returns its width (0 when
     * there is nothing to say).
     */
    static float badge(GuiGraphics g, Hit h, float right, float y, float a, boolean compact) {
        if (h.installed()) return 0; // its button already says « Installed »
        String l;
        int col;
        String icon = null;
        switch (h.verdict) {
            case HOT -> {
                l = "No restart";
                col = GREEN;
                icon = Icons.BOLT;
            }
            case RESTART -> {
                l = "Restart";
                col = AMBER;
                icon = Icons.CLOCK;
            }
            case CHECKING -> {
                l = "Checking…";
                col = Theme.TEXT_MUTED;
            }
            case NONE -> {
                l = "No version";
                col = RED;
            }
            default -> {
                if (!ModManager.canCheck()) return 0;
                l = compact ? "?" : "Not checked";
                col = Theme.TEXT_MUTED;
            }
        }
        float sc = 0.68f;
        float w = Draw.width(l, sc) + 10 + (icon != null ? 9 : 0);
        float x = right - w;
        Draw.rrect(g, x, y, w, 12, 6, Draw.withAlpha(Draw.lerpColor(Theme.ROW, col, 0.16f), 0.95f * a));
        float tx = x + 5;
        if (icon != null) {
            Draw.icon(g, icon, tx + 3, y + 6, 6.5f, Draw.withAlpha(col, a));
            tx += 9;
        }
        Draw.text(g, l, tx, y + 3.6f, sc, Draw.withAlpha(col, a));
        return w;
    }

    /** A download under way: the bar fills, the percentage in the middle. */
    static void progressPill(GuiGraphics g, float p, float x, float y, float w, float h, float a) {
        Draw.rrect(g, x, y, w, h, 6, Draw.withAlpha(Theme.ROW, 0.95f * a));
        float f = Draw.clamp01(p);
        if (f > 0.01f) Draw.rrect(g, x, y, Math.max(h, w * f), h, 6, Draw.withAlpha(0x5A5A5A, 0.95f * a));
        Draw.centered(g, Math.round(f * 100) + "%", x + w / 2, y + (h - 6.2f) / 2, 0.75f, Draw.withAlpha(Theme.TEXT, a));
    }

    /** Installed mod: icon, name and state, then update, remove and its switch. */
    static final class InstalledRow extends Rows.Row {
        private final ModsScreen s;
        final Installed i;
        private final Spring knob;
        private float tx, ux, uw, rx, gx;
        float lastX, lastY, lastW;
        private boolean hasUpdate, hasSettings;

        InstalledRow(ModsScreen s, Installed i) {
            super(i.name, "");
            this.s = s;
            this.i = i;
            knob = Motion.knob(on() ? 1 : 0);
        }

        boolean under(double mx, double my) {
            return Rows.inside(mx, my, lastX, lastY, lastW, height()) && my >= s.wy && my < s.wy + s.wh;
        }

        private boolean on() {
            return i.enabled && !"Turns off at restart".equals(i.pending);
        }

        private boolean busy() {
            return i.working || i.pending != null && !"Turns off at restart".equals(i.pending);
        }

        @Override
        public float height() {
            return 26;
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            lastX = x;
            lastY = y;
            lastW = w;
            boolean hov = Rows.inside(mx, my, x, y, w, height()) && h.inView(my);
            hover.update(h.dt(), hov ? 1 : 0);
            listBase(this, g, x, y, w, a);
            float fa = i.enabled ? a : a * 0.5f;
            ModIcons.jar(g, i.path, i.name, x + 6, y + 4, 18, fa);

            float bx = x + w - 8;
            if (i.self()) {
                String note = "Updated by Paranoia";
                bx -= Draw.width(note, 0.75f);
                Draw.text(g, note, bx, y + 10, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            } else {
                bx -= 20;
                tx = bx;
                knob.update(h.dt(), on() ? 1 : 0);
                if (hov && !busy() && Rows.inside(mx, my, tx - 3, y + 3, 26, 20)) h.pointer();
                Draw.toggle(g, tx, y + (height() - 10.5f) / 2, knob.value, knob.velocity, busy() ? a * 0.45f : a);
                bx -= 6 + 15;
                rx = bx;
                boolean rh = hov && !busy() && Rows.inside(mx, my, rx, y + 5.5f, 15, 15);
                if (rh) h.pointer();
                // remove: only shows on hover, the row stays calm otherwise
                float hvv = hover.value;
                if (rh) Draw.rrect(g, rx, y + 5.5f, 15, 15, 5, Draw.withAlpha(Draw.lerpColor(Theme.TILE, RED, 0.4f), 0.95f * a));
                Draw.icon(g, Icons.TRASH, rx + 7.5f, y + 13, 7.5f, Draw.withAlpha(rh ? 0xFFFFFF : Theme.TEXT_DIM, (busy() ? 0.4f : 1f) * hvv * a));
                bx -= 4;
                // settings: always visible when the mod has a screen
                hasSettings = ModConfigs.has(i.modId) && i.loaded;
                if (hasSettings) {
                    bx -= 15;
                    gx = bx;
                    boolean gh = hov && Rows.inside(mx, my, gx, y + 5.5f, 15, 15);
                    if (gh) h.pointer();
                    if (gh) Draw.rrect(g, gx, y + 5.5f, 15, 15, 5, Draw.withAlpha(Theme.ROW_HOVER, a));
                    Draw.icon(g, Icons.GEAR, gx + 7.5f, y + 13, 8, Draw.withAlpha(gh ? Theme.TEXT : Theme.TEXT_DIM, a));
                    bx -= 4;
                }
                hasUpdate = i.update != null && i.pending == null && !i.working;
                if (hasUpdate) {
                    uw = Draw.width("Update", 0.75f) + 14;
                    bx -= uw;
                    ux = bx;
                    rowPill(h, g, "Update", ux, y + 5.5f, uw, 15, true, true, hov, mx, my, a);
                    bx -= 4;
                }
            }

            float max = bx - x - 40;
            Draw.text(g, fit(i.name, 0.9f, max), x + 30, y + 4.5f, 0.9f, Draw.withAlpha(i.enabled ? Theme.TEXT : Theme.TEXT_DIM, a));
            Draw.text(g, fit(status(), 0.75f, max), x + 30, y + 15, 0.75f, Draw.withAlpha(statusColor(), a));
        }

        private String status() {
            if (i.working) return "Working…";
            if (i.pending != null) return i.pending;
            String v = i.version.isEmpty() ? i.file : i.version;
            String why = ModManager.refused.get(i.path);
            if (!i.enabled) v += "  ·  Off";
            else if (!i.loaded) v += why != null ? "  ·  Restart needed: " + why : "  ·  Not running yet";
            else if (i.modId != null && HotLoader.LIVE.contains(i.modId)) v += "  ·  Loaded live";
            if (i.update != null) v += "  ·  " + i.update.versionNumber + " on Modrinth";
            return v;
        }

        private int statusColor() {
            if (i.pending != null || i.working) return AMBER;
            if (!i.loaded && i.enabled && ModManager.refused.containsKey(i.path)) return AMBER;
            return Theme.TEXT_MUTED;
        }

        @Override
        public boolean click(Rows.Host h, double mx, double my, float x, float y, float w) {
            if (hasSettings && Rows.inside(mx, my, gx, y + 5.5f, 15, 15)) {
                h.sound(1.1f);
                ModConfigs.open(i.modId, s);
                return true;
            }
            if (i.self() || i.working) return false;
            if (Rows.inside(mx, my, tx - 3, y + 3, 26, 20)) {
                if ("Turns off at restart".equals(i.pending)) {
                    h.sound(1.25f);
                    ModManager.undo(i);
                } else if (i.pending == null) {
                    h.sound(i.enabled ? 0.85f : 1.25f);
                    ModManager.toggle(i);
                }
                return true;
            }
            if (busy()) return false;
            if (Rows.inside(mx, my, rx, y + 5.5f, 15, 15)) {
                s.confirmRemove(i);
                return true;
            }
            if (hasUpdate && Rows.inside(mx, my, ux, y + 5.5f, uw, 15)) {
                s.confirmUpdate(i);
                return true;
            }
            return false;
        }
    }

    /** A mod the game runs (from the loader, libraries included): icon, name, version, what it is, and its settings. */
    static final class LibraryRow extends Rows.Row {
        private final ModsScreen s;
        private final net.fabricmc.loader.api.ModContainer m;
        private final String id, version, desc;
        private final boolean lib, settings;
        private float bx, bw;

        LibraryRow(ModsScreen s, net.fabricmc.loader.api.ModContainer m) {
            super(m.getMetadata().getName(), "");
            this.s = s;
            this.m = m;
            var meta = m.getMetadata();
            id = meta.getId();
            version = meta.getVersion().getFriendlyString();
            String d = meta.getDescription() == null ? "" : meta.getDescription().replaceAll("\\s+", " ").trim();
            desc = d.isEmpty() ? id : d;
            lib = ModsScreen.library(m);
            settings = ModConfigs.has(id);
        }

        @Override
        public float height() {
            return 32;
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            boolean hov = Rows.inside(mx, my, x, y, w, height()) && h.inView(my);
            hover.update(h.dt(), hov ? 1 : 0);
            listBase(this, g, x, y, w, a);
            ModIcons.mod(g, m, x + 7, y + 6, 20, lib ? a * 0.7f : a);

            float right = x + w - 8;
            if (settings) {
                bw = Draw.width("Settings", 0.75f) + 26;
                bx = right - bw;
                boolean bh = hov && Rows.inside(mx, my, bx, y + 8, bw, 16);
                if (bh) h.pointer();
                float e = s.hv(this, bh).value;
                Draw.rrect(g, bx, y + 8, bw, 16, 8, Draw.withAlpha(Draw.lerpColor(Theme.ROW_HOVER, Theme.tileHover(), e), 0.95f * a));
                Draw.icon(g, Icons.GEAR, bx + 9, y + 16, 7.5f, Draw.withAlpha(Draw.lerpColor(Theme.TEXT_DIM, Theme.accent(), e), a));
                Draw.text(g, "Settings", bx + 16, y + 13.2f, 0.75f, Draw.withAlpha(Theme.TEXT, a));
                right = bx - 8;
            } else if (lib) {
                String t = m.getContainingMod().isPresent() ? "Library" : "Built in";
                float tw = Draw.width(t, 0.75f);
                Draw.text(g, t, right - tw, y + 12.5f, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
                right -= tw + 8;
            }

            float tx = x + 35, max = right - tx;
            String name = fit(label, 0.9f, max * 0.7f);
            Draw.text(g, name, tx, y + 6, 0.9f, Draw.withAlpha(lib ? Theme.TEXT_DIM : Theme.TEXT, a));
            float nw = Draw.width(name, 0.9f);
            Draw.text(g, fit(version, 0.75f, max - nw - 8), tx + nw + 6, y + 7, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            Draw.text(g, fit(desc, 0.75f, max), tx, y + 18, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }

        @Override
        public boolean click(Rows.Host h, double mx, double my, float x, float y, float w) {
            if (!settings || !Rows.inside(mx, my, bx, y + 8, bw, 16)) return false;
            h.sound(1.1f);
            ModConfigs.open(id, s);
            return true;
        }
    }

    /** A row of store cards (2 or 3 columns). */
    static final class CardRow extends Rows.Row {
        private final ModsScreen s;
        final List<Hit> hits;
        private final int cols;
        private final float[] bx, bw;

        CardRow(ModsScreen s, List<Hit> hits, int cols) {
            super(hits.get(0).title, "");
            this.s = s;
            this.hits = hits;
            this.cols = cols;
            bx = new float[cols];
            bw = new float[cols];
        }

        @Override
        public float height() {
            return 70;
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            hover.update(h.dt(), 0);
            float gap = 6, cw = (w - gap * (cols - 1)) / cols;
            for (int k = 0; k < hits.size(); k++) {
                Hit hit = hits.get(k);
                float cx = x + k * (cw + gap);
                boolean hov = Rows.inside(mx, my, cx, y, cw, height()) && h.inView(my);
                float e = s.hv(hit, hov).value;
                boolean have = hit.installed();
                Draw.rrect(g, cx, y, cw, height(), 10, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, 0.8f * e), (0.7f + 0.2f * e) * a));
                ModIcons.remote(g, hit.iconUrl, hit.title, cx + 8, y + 8, 26, a);

                float badgeW = hit.kind == Kind.MOD ? badge(g, hit, cx + cw - 8, y + 8, a, true) : 0;
                float textW = cw - 50 - (badgeW > 0 ? badgeW + 4 : 0);
                Draw.text(g, fit(hit.title, 0.92f, textW), cx + 41, y + 9, 0.92f, Draw.withAlpha(have ? Theme.aurora() : Theme.TEXT, a));
                Draw.text(g, fit(hit.author + "  ·  " + downloads(hit.downloads), 0.75f, textW), cx + 41, y + 20.5f, 0.75f,
                        Draw.withAlpha(Theme.TEXT_MUTED, a));

                String state = hit.state != null ? hit.state : have ? "Installed" : null;
                boolean can = state == null;
                String label = can ? (hit.kind == Kind.MOD ? "Install" : "Download") : state;
                bw[k] = Math.max(52, Draw.width(label, 0.75f) + 16);
                bx[k] = cx + cw - 8 - bw[k];
                String[] desc = twoLines(hit.description, 0.75f, cw - 16, cw - 22 - bw[k]);
                for (int l = 0; l < desc.length; l++) {
                    Draw.text(g, desc[l], cx + 8, y + 40 + l * 9.5f, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
                }
                if (hit.progress >= 0 && hit.state != null && hit.state.startsWith("Downloading")) {
                    bw[k] = Math.max(bw[k], 64);
                    bx[k] = cx + cw - 8 - bw[k];
                    progressPill(g, hit.progress, bx[k], y + height() - 21, bw[k], 15, a);
                } else {
                    rowPill(h, g, label, bx[k], y + height() - 21, bw[k], 15, can, can, hov, mx, my, a);
                }
                if (hov && h.inView(my)) h.pointer();
            }
        }

        @Override
        public boolean click(Rows.Host h, double mx, double my, float x, float y, float w) {
            float gap = 6, cw = (w - gap * (cols - 1)) / cols;
            for (int k = 0; k < hits.size(); k++) {
                Hit hit = hits.get(k);
                if (hit.state == null && !hit.installed() && Rows.inside(mx, my, bx[k], y + height() - 21, bw[k], 15)) {
                    h.sound(1.15f);
                    ModManager.install(hit);
                    return true;
                }
                if (Rows.inside(mx, my, x + k * (cw + gap), y, cw, height())) {
                    h.sound(1.05f);
                    s.openDetail(hit);
                    return true;
                }
            }
            return false;
        }
    }

    /** A mod with a newer version: installed in red, new in green, on the right. */
    static final class UpdateRow extends Rows.Row {
        private final ModsScreen s;
        private final Installed i;
        private float bx, bw;

        UpdateRow(ModsScreen s, Installed i) {
            super(i.name, "");
            this.s = s;
            this.i = i;
        }

        @Override
        public float height() {
            return 26;
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            boolean hov = Rows.inside(mx, my, x, y, w, height()) && h.inView(my);
            hover.update(h.dt(), hov ? 1 : 0);
            listBase(this, g, x, y, w, a);
            ModIcons.jar(g, i.path, i.name, x + 6, y + 4, 18, a);
            ModManager.Remote r = i.update;
            boolean on = r != null && i.pending == null && !i.working;
            String label = i.working ? "Updating…" : "Update";
            bw = Draw.width(label, 0.75f) + 16;
            bx = x + w - 8 - bw;
            rowPill(h, g, label, bx, y + 5.5f, bw, 15, true, on, hov, mx, my, a);

            float vx = bx - 10;
            if (r != null) {
                String to = fit(r.versionNumber, 0.75f, 110), from = fit(i.version.isEmpty() ? "?" : i.version, 0.75f, 110);
                vx -= Draw.width(to, 0.75f);
                Draw.text(g, to, vx, y + 9.5f, 0.75f, Draw.withAlpha(GREEN, a));
                vx -= Draw.width("→", 0.75f) + 5;
                Draw.text(g, "→", vx, y + 9.5f, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
                vx -= Draw.width(from, 0.75f) + 5;
                Draw.text(g, from, vx, y + 9.5f, 0.75f, Draw.withAlpha(RED, a));
            }
            Draw.text(g, fit(i.name, 0.9f, vx - x - 40), x + 30, y + 9, 0.9f, Draw.withAlpha(Theme.TEXT, a));
        }

        @Override
        public boolean click(Rows.Host h, double mx, double my, float x, float y, float w) {
            if (i.update == null || i.pending != null || i.working || !Rows.inside(mx, my, bx, y + 5.5f, bw, 15)) return false;
            s.confirmUpdate(i);
            return true;
        }
    }

    /** A change waiting for the restart, with its undo. */
    static final class PendingRow extends Rows.Row {
        private final ModsScreen s;
        private final Installed i;
        private float bx, bw;

        PendingRow(ModsScreen s, Installed i) {
            super(i.name, "");
            this.s = s;
            this.i = i;
        }

        @Override
        public float height() {
            return 30;
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            boolean hov = Rows.inside(mx, my, x, y, w, height()) && h.inView(my);
            hover.update(h.dt(), hov ? 1 : 0);
            listBase(this, g, x, y, w, a);
            ModIcons.jar(g, i.path, i.name, x + 6, y + 5, 20, a);
            boolean can = ModManager.canUndo(i);
            String label = i.working ? "Working…" : can ? "Undo" : "At restart";
            bw = Math.max(60, Draw.width(label, 0.75f) + 16);
            bx = x + w - 8 - bw;
            rowPill(h, g, label, bx, y + 7.5f, bw, 15, false, can, hov, mx, my, a);
            float max = bx - x - 46;
            Draw.text(g, fit(i.name, 0.9f, max), x + 32, y + 5, 0.9f, Draw.withAlpha(Theme.TEXT, a));
            String p = i.pending == null ? "Taken back" : i.pending;
            String v = i.version.isEmpty() ? "" : i.version + "  ·  ";
            Draw.text(g, fit(v + p, 0.75f, max), x + 32, y + 16.5f, 0.75f, Draw.withAlpha(i.pending == null ? Theme.TEXT_MUTED : AMBER, a));
        }

        @Override
        public boolean click(Rows.Host h, double mx, double my, float x, float y, float w) {
            if (!ModManager.canUndo(i) || !Rows.inside(mx, my, bx, y + 7.5f, bw, 15)) return false;
            h.sound(1f);
            ModManager.undo(i);
            return true;
        }
    }
}
