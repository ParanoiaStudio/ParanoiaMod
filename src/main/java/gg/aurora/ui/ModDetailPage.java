package gg.aurora.ui;

import static gg.aurora.ui.Draw.fit;
import static gg.aurora.ui.ModsRows.*;
import static gg.aurora.ui.ModsScreen.AMBER;
import static gg.aurora.ui.ModsScreen.GREEN;
import static gg.aurora.ui.ModsScreen.RED;
import gg.aurora.ModManager;
import gg.aurora.ModManager.Hit;
import gg.aurora.ModManager.Kind;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.List;

/** The Modrinth project page that {@link ModsScreen} opens over its store: header, pictures, description, versions. */
final class ModDetailPage {
    private final ModsScreen s;
    /** The project shown, or null when the page is closed. */
    Hit detail;

    private final Spring detailOpen = Motion.slide(0);
    private final Spring detailSpring = new Spring(0, 260, 1f);
    float detailScroll;
    private float detailMax;
    private int galleryAt;
    private final List<ModsScreen.Btn> detailButtons = new ArrayList<>();
    private List<String> bodyLines = List.of();
    private String bodyKey;
    private float dpx, dpy, dpw, dph;

    void open(Hit h) {
        detail = h;
        detailScroll = 0;
        detailSpring.set(0);
        detailOpen.set(0);
        galleryAt = 0;
        bodyKey = null;
        ModManager.details(h);
        if (h.verdict == ModManager.Verdict.UNKNOWN) ModManager.recheck(h);
    }

    void draw(GuiGraphics g, int mx, int my, float a) {
        detailButtons.clear();
        Hit h = detail;
        if (h == null) return;
        ModManager.Details d = ModManager.details(h);
        float o = Draw.clamp01(detailOpen.update(s.dt, 1));
        float da = a * o;
        dpx = s.wx + ModsScreen.RAIL + 6;
        dpy = s.wy + 6 + (1 - o) * 8;
        dpw = s.ww - ModsScreen.RAIL - 12;
        dph = s.wh - 12;
        Draw.glow(g, dpx, dpy + 3, dpw, dph, 14, Draw.withAlpha(0x000000, 0.55f * da));
        Draw.rrect(g, dpx, dpy, dpw, dph, 8, Draw.withAlpha(Theme.PANEL, da));
        Draw.ring(g, dpx, dpy, dpw, dph, 8, Draw.withAlpha(0xFFFFFF, 0.1f * da));

        // header: back, icon, name, numbers, what it takes to run it, install
        float x = dpx + 12, right = dpx + dpw - 12;
        float backW = Draw.width("Back", 0.8f) + 26;
        detailPill(g, "Back", Icons.ARROW_LEFT, x, dpy + 8, backW, 16, false, mx, my, da, () -> detail = null);
        float pageW = Draw.width("Modrinth page", 0.8f) + 18;
        String slug = h.slug != null ? h.slug : h.projectId;
        String kindPath = h.kind == Kind.MOD ? "mod" : h.kind == Kind.SHADER ? "shader" : "resourcepack";
        detailPill(g, "Modrinth page", null, right - pageW, dpy + 8, pageW, 16, false, mx, my, da,
                () -> net.minecraft.util.Util.getPlatform().openUri("https://modrinth.com/" + kindPath + "/" + slug));

        float hy = dpy + 32;
        ModIcons.remote(g, h.iconUrl, h.title, x, hy, 40, da);
        float tx = x + 50;
        boolean have = h.installed();
        String state = h.state != null ? h.state : have ? "Installed" : null;
        float iw = Math.max(86, Draw.width(state == null ? "Install" : state, 0.85f) + 24);
        float ix = right - iw;
        if (h.progress >= 0 && h.state != null && h.state.startsWith("Downloading")) {
            progressPill(g, h.progress, ix, hy + 4, iw, 20, da);
            Draw.centered(g, fit(h.state, 0.68f, iw + 40), ix + iw / 2, hy + 28, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, da));
        } else {
            String label = state != null ? state : h.kind == Kind.MOD ? "Install" : "Download";
            detailPill(g, label, state == null ? Icons.DOWNLOAD : null, ix, hy + 4, iw, 20, state == null, mx, my, da, state == null ? () -> ModManager.install(h) : null);
            if (state == null && h.latest != null) {
                Draw.centered(g, fit(h.latest.versionNumber, 0.68f, iw + 20), ix + iw / 2, hy + 28, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, da));
            }
        }
        float titleW = ix - 10 - tx;
        Draw.text(g, fit(h.title, 1.25f, titleW), tx, hy + 2, 1.25f, Draw.withAlpha(have ? Theme.aurora() : Theme.TEXT, da));
        String meta = "by " + h.author + "  ·  " + downloads(h.downloads) + " downloads" + (h.follows > 0 ? "  ·  " + downloads(h.follows) + " followers" : "")
                + (d.license != null && !d.license.isEmpty() ? "  ·  " + d.license : "");
        Draw.text(g, fit(meta, 0.75f, titleW), tx, hy + 17, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, da));
        if (h.kind == Kind.MOD) badge(g, h, tx + Math.max(40, Draw.width(verdictLabel(h), 0.68f) + 20), hy + 28, da, false);

        // scrolled part: verdict note, pictures, description, versions
        float top = hy + 50, bottom = dpy + dph - 8, w = dpw - 24;
        Draw.rect(g, x, top - 4, w, 0.6f, Draw.withAlpha(0xFFFFFF, 0.07f * da));
        detailScroll = Math.max(0, Math.min(detailMax, detailScroll));
        detailSpring.update(s.dt, detailScroll);
        float sy0 = top + 4 - detailSpring.value;
        float y = sy0;
        g.enableScissor((int) Math.floor(dpx + 2), (int) Math.floor(top), (int) Math.ceil(dpx + dpw - 2), (int) Math.ceil(bottom));
        int smx = my >= top && my <= bottom ? mx : -10000, smy = my >= top && my <= bottom ? my : -10000;

        if (h.kind == Kind.MOD && !have && h.verdictWhy != null && !h.verdictWhy.isBlank()
                && (h.verdict == ModManager.Verdict.RESTART || h.verdict == ModManager.Verdict.HOT || h.verdict == ModManager.Verdict.NONE)) {
            int col = h.verdict == ModManager.Verdict.HOT ? GREEN : h.verdict == ModManager.Verdict.RESTART ? AMBER : RED;
            List<String> why = new ArrayList<>();
            for (String part : h.verdictWhy.split("; ")) why.addAll(wrap(part, 0.75f, w - 20, 3));
            if (why.size() > 6) why = new ArrayList<>(why.subList(0, 6));
            float bh = 8 + why.size() * 9.5f + 4;
            Draw.rrect(g, x, y, w, bh, 6, Draw.withAlpha(Draw.lerpColor(Theme.ROW, col, 0.1f), 0.9f * da));
            Draw.rect(g, x, y + 3, 2, bh - 6, Draw.withAlpha(col, 0.9f * da));
            for (int i = 0; i < why.size(); i++) Draw.text(g, why.get(i), x + 10, y + 6 + i * 9.5f, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, da));
            y += bh + 10;
        }

        List<String> gallery = d.gallery;
        if (!gallery.isEmpty()) {
            float ph = Math.min(120, (w - 16) / 3 * 9 / 16 * 1.0f + 10), pw = ph * 16 / 9;
            int fit = Math.max(1, (int) ((w + 8) / (pw + 8)));
            galleryAt = Math.max(0, Math.min(galleryAt, Math.max(0, gallery.size() - fit)));
            for (int i = 0; i < fit && galleryAt + i < gallery.size(); i++) {
                ModIcons.picture(g, gallery.get(galleryAt + i), x + i * (pw + 8), y, pw, ph, da);
            }
            if (gallery.size() > fit) {
                float aw = 18;
                if (galleryAt > 0) detailPill(g, "‹", null, x - 2, y + ph / 2 - 9, aw, 18, false, smx, smy, da, () -> galleryAt = Math.max(0, galleryAt - fit));
                if (galleryAt + fit < gallery.size()) detailPill(g, "›", null, x + w - aw + 2, y + ph / 2 - 9, aw, 18, false, smx, smy, da, () -> galleryAt += fit);
                Draw.text(g, (galleryAt + 1) + "–" + Math.min(gallery.size(), galleryAt + fit) + " of " + gallery.size(), x, y + ph + 4, 0.68f,
                        Draw.withAlpha(Theme.TEXT_MUTED, da));
                y += 10;
            }
            y += ph + 12;
        }

        Draw.text(g, "About", x, y, 0.95f, Draw.withAlpha(Theme.TEXT, da));
        y += 14;
        String body = d.body.isEmpty() ? (d.loaded ? h.description : "Loading the description…") : d.body;
        String key = System.identityHashCode(body) + "|" + (int) w;
        if (!key.equals(bodyKey)) {
            List<String> lines = new ArrayList<>();
            for (String para : body.split("\n")) {
                if (para.isBlank()) lines.add("");
                else lines.addAll(wrap(para.trim(), 0.8f, w, 400));
            }
            bodyLines = lines;
            bodyKey = key;
        }
        for (String l : bodyLines) {
            if (y > top - 12 && y < bottom + 2) Draw.text(g, l, x, y, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, da));
            y += l.isEmpty() ? 5 : 10;
        }
        y += 12;

        Draw.text(g, "Versions", x, y, 0.95f, Draw.withAlpha(Theme.TEXT, da));
        Draw.text(g, "Fabric  ·  this game is " + ModManager.gameVersion(), x + Draw.width("Versions", 0.95f) + 8, y + 1.5f, 0.7f, Draw.withAlpha(Theme.TEXT_MUTED, da));
        y += 15;
        if (!d.loaded) {
            Draw.text(g, "Loading versions…", x, y, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, da));
            y += 14;
        } else if (d.failed) {
            Draw.text(g, "Could not reach Modrinth", x, y, 0.8f, Draw.withAlpha(RED, da));
            y += 14;
        }
        for (ModManager.Version v : d.versions) {
            float rh = 24;
            if (y > top - rh && y < bottom) {
                boolean hov = Rows.inside(smx, smy, x, y, w, rh);
                if (hov) Draw.rrect(g, x - 4, y, w + 8, rh, 6, Draw.withAlpha(Theme.ROW_HOVER, 0.7f * da));
                int tcol = "release".equals(v.type) ? GREEN : "beta".equals(v.type) ? AMBER : RED;
                Draw.text(g, fit(v.name, 0.82f, w * 0.55f), x + 2, y + 4, 0.82f, Draw.withAlpha(v.fits ? Theme.TEXT : Theme.TEXT_MUTED, da));
                String games = v.gameVersions.isEmpty() ? "" : String.join(", ", v.gameVersions.subList(Math.max(0, v.gameVersions.size() - 3), v.gameVersions.size()))
                        + (v.gameVersions.size() > 3 ? " +" + (v.gameVersions.size() - 3) : "");
                float vx = x + 2;
                Draw.text(g, v.type, vx, y + 14.5f, 0.68f, Draw.withAlpha(tcol, da));
                vx += Draw.width(v.type, 0.68f) + 6;
                Draw.text(g, fit(v.number + "  ·  " + v.date + "  ·  " + games, 0.68f, w * 0.7f), vx, y + 14.5f, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, da));
                float bw2 = 64;
                if (!v.fits) {
                    Draw.text(g, "Not for " + ModManager.gameVersion(), right - Draw.width("Not for " + ModManager.gameVersion(), 0.7f), y + 9, 0.7f,
                            Draw.withAlpha(Theme.TEXT_MUTED, da));
                } else if (h.state == null && !have && h.kind == Kind.MOD) {
                    detailPill(g, "Install", null, right - bw2, y + 4, bw2, 16, false, smx, smy, da, () -> ModManager.installVersion(h, v.remote));
                }
            }
            y += rh + 2;
        }
        g.disableScissor();
        detailMax = Math.max(0, y + detailSpring.value - sy0 - (bottom - top) + 12);
        if (detailMax > 0) {
            float barH = Math.max(18, (bottom - top) * (bottom - top) / (bottom - top + detailMax));
            Draw.rrect(g, dpx + dpw - 5, top + (bottom - top - barH) * (detailSpring.value / detailMax), 2, barH, 1, Draw.withAlpha(0xFFFFFF, 0.25f * da));
        }
    }

    private static String verdictLabel(Hit h) {
        return switch (h.verdict) {
            case HOT -> "No restart";
            case RESTART -> "Restart";
            case CHECKING -> "Checking…";
            case NONE -> "No version";
            default -> "Not checked";
        };
    }

    /** A button on the project page; {@code run} null draws it inert. */
    private void detailPill(GuiGraphics g, String label, String icon, float x, float y, float w, float h, boolean primary, int mx, int my, float a, Runnable run) {
        boolean on = run != null;
        boolean hov = on && SubScreen.inside(mx, my, x, y, w, h);
        s.pointer |= hov;
        float e = s.hv("dp" + label + (int) y, hov).value;
        int fill = !on ? Theme.ROW : primary ? Draw.lerpColor(0xFFFFFF, 0xDADADA, e) : Draw.lerpColor(Theme.ROW_HOVER, 0x3A3A3A, e);
        Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(fill, 0.95f * a));
        int fg = !on ? Theme.TEXT_MUTED : primary ? 0x000000 : Theme.TEXT;
        float sc = h >= 20 ? 0.85f : 0.8f;
        float lw = Draw.width(label, sc) + (icon != null ? 12 : 0);
        float lx = x + (w - lw) / 2;
        if (icon != null) {
            Draw.icon(g, icon, lx + 4, y + h / 2, 7.5f, Draw.withAlpha(fg, a));
            lx += 12;
        }
        Draw.text(g, label, lx, y + (h - 8 * sc) / 2 + 0.6f, sc, Draw.withAlpha(fg, a));
        if (on) detailButtons.add(new ModsScreen.Btn(x, y, w, h, primary ? 1.15f : 1f, run));
    }

    boolean click(double mx, double my) {
        for (ModsScreen.Btn b : detailButtons) {
            if (SubScreen.inside(mx, my, b.x(), b.y(), b.w(), b.h())) {
                s.click(b.pitch());
                b.run().run();
                return true;
            }
        }
        if (!SubScreen.inside(mx, my, dpx, dpy, dpw, dph) && !SubScreen.inside(mx, my, s.wx, s.wy, ModsScreen.RAIL, s.wh)) {
            s.click(0.9f);
            detail = null;
            return true;
        }
        if (SubScreen.inside(mx, my, s.wx, s.wy, ModsScreen.RAIL, s.wh)) {
            detail = null;
            return s.clickPage(mx, my);
        }
        return true;
    }

    ModDetailPage(ModsScreen s) {
        this.s = s;
    }
}
