package gg.aurora.ui;

import gg.aurora.Config;
import gg.aurora.Settings;
import gg.aurora.nametag.NameStyler;
import gg.aurora.nametag.NametagStyle;
import gg.aurora.nametag.NametagSync;
import net.minecraft.client.gui.GuiGraphics;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;

/** Nametag page of {@link WardrobeScreen}: gradient presets, color stops, settings rows, color picker and hex input. */
final class NametagEditor {
    private final WardrobeScreen screen;

    NametagEditor(WardrobeScreen screen) {
        this.screen = screen;
        nameRows = new RowPanel(() -> screen.dt, new RowPanel.Callbacks() {
            public void pointer() {
                screen.pointer = true;
            }

            public void sound(float pitch) {
                screen.click(pitch);
            }

            public void changed() {
                styleChanged();
            }
        });
        nameRows.gap = 3;
        nameRows.setRows(List.of(
                new Rows.Choice("", WardrobeScreen.MODE_SHORT, () -> NametagStyle.own().modeIndex(),
                        i -> Settings.nametagMode = NametagStyle.MODES[i]),
                new Rows.Slider("Speed", null, 0.1, 4.0, 0.1, () -> Settings.nametagSpeed, v -> Settings.nametagSpeed = (float) v,
                        v -> String.format(Locale.ROOT, "%.1fx", v)),
                new Rows.Toggle("Logo", null, () -> Settings.nametagLogo, v -> Settings.nametagLogo = v),
                new Rows.Toggle("On", null, () -> Settings.nametagEnabled, v -> Settings.nametagEnabled = v)));
        picker.setColor(colors()[0]);
    }

    // éditeur de nametag
    final ColorPicker picker = new ColorPicker();
    int stop;
    final RowPanel nameRows;
    final List<float[]> presetRects = new ArrayList<>();
    final List<float[]> chipRects = new ArrayList<>();
    float addX = -1, addY, delX = -1, delY;
    final Spring stopSlide = Motion.slide(0);

    /** Hex code being typed for the selected nametag color, or null. */
    String hexDraft;
    final float[] hexRect = new float[4];

    int[] colors() {
        return NametagStyle.parseColors(Settings.nametagColors);
    }

    void setColors(int[] c) {
        Settings.nametagColors = NametagStyle.toCsv(c);
        styleChanged();
    }

    void styleChanged() {
        Config.save();
        NametagSync.markDirty();
    }

    void selectStop(int i) {
        int[] c = colors();
        stop = Math.max(0, Math.min(c.length - 1, i));
        picker.setColor(c[stop]);
    }

    void draw(GuiGraphics g, int mx, int my, float a, float t, float top, float bottom, float rx, float rw) {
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
        String name = Minecraft.getInstance().getUser().getName();
        var comp = net.minecraft.network.chat.Component.empty();
        if (Settings.nametagLogo) comp.append(NameStyler.logo());
        comp.append(Settings.nametagEnabled
                ? NameStyler.gradient(name, style, net.minecraft.network.chat.Style.EMPTY, NameStyler.time())
                : net.minecraft.network.chat.Component.literal(name));
        float sc = Math.min(2f, (screen.pw - 24) / Math.max(1, Draw.width(comp, 1f)));
        float nw = Draw.width(comp, sc), nh = 9 * sc;
        float ncx = screen.px + screen.pw / 2, ncy = screen.py + 14;
        Draw.glow(g, ncx - nw / 2, ncy - nh / 2, nw, nh, 14, Draw.withAlpha(style.colorAt(0.5f, NameStyler.time()), 0.18f * a));
        Draw.rect(g, ncx - nw / 2 - 5, ncy - nh / 2 - 3, nw + 10, nh + 4, Draw.withAlpha(0x000000, 0.35f * a));
        Draw.text(g, comp, ncx - nw / 2, ncy - nh / 2, sc, Draw.withAlpha(0xFFFFFF, a));

        float pkY = screen.py + 32, pkH = screen.ph - 32 - 24;
        picker.render(g, screen.px + 10, pkY, screen.pw - 20, pkH, a);
        float ib = screen.py + screen.ph - 16;
        Draw.rect(g, screen.px + 10, ib, 14, 14, Draw.withAlpha(cols[stop], a));
        String lead = "Color " + (stop + 1) + "  ";
        Draw.text(g, lead, screen.px + 30, ib + 3.5f, 0.85f, Draw.withAlpha(Theme.TEXT, a));
        // the code can be typed: click it, type #RRGGBB, Enter
        String hx = hexDraft != null ? hexDraft : picker.hex();
        float hxX = screen.px + 30 + Draw.width(lead, 0.85f) - 3, hxW = Math.max(Draw.width("#DDDDDD", 0.85f), Draw.width(hx, 0.85f)) + 6;
        hexRect[0] = hxX; hexRect[1] = ib; hexRect[2] = hxW; hexRect[3] = 14;
        boolean hxHv = SubScreen.inside(mx, my, hxX, ib, hxW, 14);
        if (hxHv) screen.pointer = true;
        if (hexDraft != null || hxHv) {
            Draw.glass(g, hxX, ib, hxW, 14, 4, Draw.withAlpha(0x000000, 0.3f * a), Draw.withAlpha(0xFFFFFF, (hexDraft != null ? 0.7f : 0.25f) * a));
        }
        boolean bad = hexDraft != null && !hexDraft.isEmpty() && Rows.ColorRow.parseHex(hexDraft) == null;
        if (hexDraft != null && hexDraft.isEmpty()) Draw.text(g, "#RRGGBB", hxX + 3, ib + 3.5f, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        else Draw.text(g, hx, hxX + 3, ib + 3.5f, 0.85f, Draw.withAlpha(bad ? 0xFF8A80 : Theme.TEXT, a));
        if (hexDraft != null && (System.currentTimeMillis() / 530) % 2 == 0) {
            Draw.rect(g, hxX + 3.5f + Draw.width(hx, 0.85f), ib + 2.5f, 0.8f, 9, Draw.withAlpha(0xFFFFFF, a));
        }
        if (SubScreen.inside(mx, my, screen.px + 8, pkY - 2, screen.pw - 16, pkH + 4)) screen.pointer = true;

        // ---- centre : préréglages, couleurs, réglages
        Draw.text(g, "Presets", rx + 8, top + 2, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
        presetRects.clear();
        float pwid = (rw - 15) / 2, phei = 15;
        for (int i = 0; i < NametagStyle.PRESETS.length; i++) {
            NametagStyle.Preset pr = NametagStyle.PRESETS[i];
            float x = rx + 5 + (i % 2) * (pwid + 5), y = top + 12 + (i / 2) * (phei + 3);
            boolean hv = SubScreen.inside(mx, my, x, y, pwid, phei);
            boolean cur = pr.colors().equalsIgnoreCase(Settings.nametagColors);
            if (hv) screen.pointer = true;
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
            if (cur) WardrobeScreen.frame(g, x, y, pwid, phei, Draw.withAlpha(0xFFFFFF, 0.85f * a));
            presetRects.add(new float[]{x, y, pwid, phei});
        }

        float cy = top + 12 + 4 * (phei + 3) + 6;
        Draw.text(g, "Colors", rx + 8, cy, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
        cy += 10;
        chipRects.clear();
        float cs = 18;
        stopSlide.update(screen.dt, stop);
        for (int i = 0; i < cols.length; i++) {
            float x = rx + 8 + i * (cs + 6);
            boolean hv = SubScreen.inside(mx, my, x, cy, cs, cs);
            if (hv) screen.pointer = true;
            Draw.rect(g, x, cy, cs, cs, Draw.withAlpha(cols[i], a));
            chipRects.add(new float[]{x, cy, cs, cs});
        }
        float selX = rx + 8 + stopSlide.value * (cs + 6);
        WardrobeScreen.frame(g, selX - 2.5f, cy - 2.5f, cs + 5, cs + 5, Draw.withAlpha(0xFFFFFF, 0.95f * a));
        float bx = rx + 8 + cols.length * (cs + 6);
        addX = delX = -1;
        if (cols.length < 4) {
            addX = bx;
            addY = cy;
            boolean hv = SubScreen.inside(mx, my, bx, cy, cs, cs);
            if (hv) screen.pointer = true;
            Draw.rect(g, bx, cy, cs, cs, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
            Draw.centered(g, "+", bx + cs / 2, cy + 3.5f, 1.1f, Draw.withAlpha(Theme.TEXT, a));
            bx += cs + 6;
        }
        if (cols.length > 1) {
            delX = bx;
            delY = cy;
            boolean hv = SubScreen.inside(mx, my, bx, cy, cs, cs);
            if (hv) screen.pointer = true;
            Draw.rect(g, bx, cy, cs, cs, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
            Draw.centered(g, "\u2212", bx + cs / 2, cy + 3.5f, 1.1f, Draw.withAlpha(Theme.TEXT, a));
        }
        cy += cs + 6;
        nameRows.render(g, rx, cy, rw, bottom - cy, mx, my, a);
    }

    boolean click(double mx, double my) {
        if (SubScreen.inside(mx, my, hexRect[0], hexRect[1], hexRect[2], hexRect[3])) {
            hexDraft = "";
            screen.click(1.1f);
            return true;
        }
        hexDraft = null;
        if (picker.click(mx, my)) return true;
        for (int i = 0; i < presetRects.size(); i++) {
            float[] r = presetRects.get(i);
            if (SubScreen.inside(mx, my, r[0], r[1], r[2], r[3])) {
                screen.click(1.15f);
                setColors(NametagStyle.parseColors(NametagStyle.PRESETS[i].colors()));
                selectStop(0);
                return true;
            }
        }
        for (int i = 0; i < chipRects.size(); i++) {
            float[] r = chipRects.get(i);
            if (SubScreen.inside(mx, my, r[0], r[1], r[2], r[3])) {
                screen.click(1.05f);
                selectStop(i);
                return true;
            }
        }
        int[] cols = colors();
        if (addX >= 0 && SubScreen.inside(mx, my, addX, addY, 18, 18)) {
            int[] n = java.util.Arrays.copyOf(cols, cols.length + 1);
            n[n.length - 1] = cols[cols.length - 1];
            screen.click(1.2f);
            setColors(n);
            selectStop(n.length - 1);
            return true;
        }
        if (delX >= 0 && SubScreen.inside(mx, my, delX, delY, 18, 18)) {
            int[] n = new int[cols.length - 1];
            for (int i = 0, k = 0; i < cols.length; i++) if (i != stop) n[k++] = cols[i];
            screen.click(0.85f);
            setColors(n);
            selectStop(Math.min(stop, n.length - 1));
            return true;
        }
        return nameRows.click(mx, my);
    }

    /** Typed hex code: applied to the selected nametag color as soon as it is valid. */
    void typeHex(String add) {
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
}
