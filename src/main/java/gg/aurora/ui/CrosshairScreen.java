package gg.aurora.ui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import gg.aurora.Config;
import gg.aurora.Settings;
import gg.aurora.module.Module;
import gg.aurora.module.VisualModules;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

/**
 * Éditeur du module Draw Crosshair : grille de dessin à gauche, onglets à droite. Shape (miroir, taille,
 * rotation, décalage), Target (forme et couleur en visant une cible), Colors, Settings, Templates (formes
 * et dessins prêts), Presets (8 emplacements enregistrés). Annuler / rétablir sur tous les dessins.
 */
public class CrosshairScreen extends Screen {
    private static final String[] TABS = {"Shape", "Target", "Colors", "Settings", "Templates", "Presets"};
    private static final int SHAPE = 0, TARGET = 1, COLORS = 2, SETTINGS = 3, TEMPLATES = 4, PRESETS = 5;
    private static final int[] PALETTE = {0xFFFFFFFF, 0xFF000000, 0xFFFF3B3B, 0xFF3DDC84, 0xFF3FB8FF, 0xFFFFD23F, 0xFFB98CFF, 0xFFFF6EC7};
    private static final int SLOTS = 8;
    /** Onglet et crayon gardés d'une ouverture à l'autre (session). */
    private static int tab;
    private static int pencil = 0xFFFFFFFF;
    private static int[][] templateThumbs;

    private final Screen parent;
    private final Module m = VisualModules.CROSSHAIR;
    private long last = System.nanoTime();
    private float dt, open;
    private boolean pointer, painting, erasing, dirty, pending;
    private final Spring knob = Motion.knob(m.enabled ? 1 : 0);
    private final Map<String, Spring> knobs = new HashMap<>();

    private record Hit(float x, float y, float w, float h, Runnable action) {}

    private final List<Hit> hits = new ArrayList<>();
    private float gx, gy, cell;
    private float rpX, rpY, rpW, rpH;
    private double clickX;
    private final float[] slotX = new float[SLOTS], slotY = new float[SLOTS];
    private float slotS;

    /** Curseur maison en cours de glisser. */
    private record Drag(float x, float w, double min, double max, double step, DoubleConsumer set) {
        void at(double mx) {
            double f = Math.max(0, Math.min(1, (mx - x) / w));
            double v = Math.round((min + f * (max - min)) / step) * step;
            set.accept(Math.max(min, Math.min(max, v)));
        }
    }

    private Drag drag;

    /** État des deux dessins ; opts n'est rempli que par Reset (qui remet aussi les réglages). */
    private record Snap(int mainSize, int[] main, int tgtSize, int[] tgt, Map<String, Double> opts) {}

    private final ArrayDeque<Snap> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    /** État avant le trait en cours : empilé au premier pixel changé (un clic sans effet n'encombre pas l'historique). */
    private Snap stroke;

    private final int[][] slots = new int[SLOTS][], slotThumbs = new int[SLOTS][];

    private final RowPanel panel = new RowPanel(() -> dt, new RowPanel.Callbacks() {
        @Override
        public void pointer() {
            pointer = true;
        }

        @Override
        public void sound(float pitch) {
            click(pitch);
        }

        @Override
        public void changed() {
            Config.save();
        }
    });

    public CrosshairScreen(Screen parent) {
        super(Component.literal("Crosshair"));
        this.parent = parent;
        CrosshairArt.MAIN.ensureLoaded();
        CrosshairArt.TARGET.ensureLoaded();
        for (int i = 0; i < SLOTS; i++) {
            slots[i] = CrosshairArt.read(CrosshairArt.presetFile(i));
            if (slots[i] != null) slotThumbs[i] = thumb(slots[i]);
        }
        if (templateThumbs == null) {
            templateThumbs = new int[CrosshairArt.Presets.NAMES.length][];
            for (int i = 0; i < templateThumbs.length; i++) templateThumbs[i] = CrosshairArt.Presets.pixel(i, 15);
        }
        showTab(tab);
    }

    // ===================================================================== état

    private CrosshairArt art() {
        return tab == TARGET ? CrosshairArt.TARGET : CrosshairArt.MAIN;
    }

    private void showTab(int i) {
        tab = i;
        drag = null;
        panel.setRows(i == COLORS ? colorRows() : i == SETTINGS ? settingRows() : List.of());
    }

    private List<Rows.Row> colorRows() {
        return List.of(
                new Rows.ColorRow("Pencil", () -> pencil & 0xFFFFFF, v -> pencil = 0xFF000000 | v),
                new Rows.ColorRow("Built-in shape color", () -> (int) m.opt("color", 0xFFFFFF), v -> m.set("color", v & 0xFFFFFF)),
                new Rows.ColorRow("Color on target", () -> (int) m.opt("targetColor", 0xFF4A5A), v -> m.set("targetColor", v & 0xFFFFFF)));
    }

    private List<Rows.Row> settingRows() {
        return List.of(
                new Rows.Choice("Grid", new String[]{"15×15", "31×31", "63×63"},
                        () -> CrosshairArt.MAIN.size < 24 ? 0 : CrosshairArt.MAIN.size < 48 ? 1 : 2, i -> {
                    remember(false);
                    CrosshairArt.MAIN.resize(CrosshairArt.SIZES[i]);
                    CrosshairArt.TARGET.resize(CrosshairArt.SIZES[i]);
                    touched();
                }),
                new Rows.Toggle("Dynamic", "Spreads when running and hitting", () -> m.flag("dynamic", false), v -> m.set("dynamic", v)),
                new Rows.Toggle("Attack cooldown", "Small bar under the crosshair", () -> m.flag("cooldown", true), v -> m.set("cooldown", v)),
                new Rows.Toggle("Outline", "Dark edge on built-in shapes", () -> m.flag("outline", true), v -> m.set("outline", v)),
                new Rows.Slider("Shape length", "Built-in shapes only", 1, 12, 0.5, () -> m.opt("size", 4), v -> m.set("size", v),
                        v -> String.format(Locale.ROOT, "%.1f", v)),
                new Rows.Slider("Shape gap", null, 0, 8, 0.5, () -> m.opt("gap", 2), v -> m.set("gap", v),
                        v -> String.format(Locale.ROOT, "%.1f", v)),
                new Rows.Slider("Shape thickness", null, 0.5, 3, 0.25, () -> m.opt("thick", 1), v -> m.set("thick", v),
                        v -> String.format(Locale.ROOT, "%.2f", v)),
                new Rows.KeyBind("Shortcut", "Press once: on · again: off · Delete: none", () -> m.key, v -> {
                    m.key = v;
                    Config.save();
                }));
    }

    /** Un dessin a changé : il part au GPU à la prochaine image et sera enregistré à la fermeture. */
    private void touched() {
        dirty = pending = true;
    }

    private Snap snap(boolean withOpts) {
        CrosshairArt a = CrosshairArt.MAIN, t = CrosshairArt.TARGET;
        return new Snap(a.size, a.pixels.clone(), t.size, t.pixels.clone(), withOpts ? new HashMap<>(m.opts) : null);
    }

    private void remember(boolean withOpts) {
        undo.push(snap(withOpts));
        if (undo.size() > 100) undo.removeLast();
        redo.clear();
    }

    private void restore(Snap s) {
        CrosshairArt.MAIN.size = s.mainSize();
        CrosshairArt.MAIN.pixels = s.main().clone();
        CrosshairArt.TARGET.size = s.tgtSize();
        CrosshairArt.TARGET.pixels = s.tgt().clone();
        if (s.opts() != null) {
            m.opts.clear();
            m.opts.putAll(s.opts());
            Config.save();
            showTab(tab);
        }
        touched();
    }

    private void undo() {
        if (undo.isEmpty()) return;
        Snap s = undo.pop();
        redo.push(snap(s.opts() != null));
        restore(s);
    }

    private void redo() {
        if (redo.isEmpty()) return;
        Snap s = redo.pop();
        undo.push(snap(s.opts() != null));
        restore(s);
    }

    private void resetAll() {
        remember(true);
        CrosshairArt.MAIN.reset();
        CrosshairArt.TARGET.reset();
        m.opts.clear();
        Config.save();
        showTab(tab);
        touched();
    }

    private void useDrawing(int size, int[] px) {
        remember(false);
        CrosshairArt.MAIN.size = size;
        CrosshairArt.MAIN.pixels = px;
        m.set("style", VisualModules.CUSTOM);
        touched();
    }

    // ===================================================================== rendu

    private void click(float pitch) {
        if (Settings.sounds) minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.3f));
    }

    private static boolean in(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        long now = System.nanoTime();
        dt = Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        open = Settings.anim() ? Math.min(1, open + dt * 6) : 1;
        float a = open;
        hits.clear();
        pointer = false;
        if (pending) {
            pending = false;
            CrosshairArt.MAIN.upload();
            CrosshairArt.TARGET.upload();
        }
        g.fill(0, 0, width, height, Draw.withAlpha(0x000000, 0.55f * a));

        float pw = Math.min(width - 16, 560), ph = Math.min(height - 16, 320);
        float px = (width - pw) / 2, py = (height - ph) / 2 + (1 - Draw.easeOutCubic(a)) * 10;
        Draw.glow(g, px, py + 4, pw, ph, 18, Draw.withAlpha(0x000000, 0.5f * a));
        Draw.glass(g, px, py, pw, ph, 12, Draw.withAlpha(Theme.PANEL, 0.97f * a), Draw.withAlpha(0xFFFFFF, 0.12f * a));
        float pad = 10;

        // ---- onglets + on/off du module
        float tx = px + pad, ty = py + pad;
        for (int i = 0; i < TABS.length; i++) {
            float tw = Draw.width(TABS[i], 1f) + 16;
            boolean sel = tab == i, hv = in(mx, my, tx, ty, tw, 18);
            pointer |= hv;
            if (sel || hv) Draw.rrect(g, tx, ty, tw, 18, 6, Draw.withAlpha(sel ? 0x2E2E2E : 0x1F1F1F, a));
            Draw.text(g, TABS[i], tx + 8, ty + 5, 1f, Draw.withAlpha(sel ? Theme.TEXT : Theme.TEXT_DIM, a));
            int idx = i;
            hits.add(new Hit(tx, ty, tw, 18, () -> {
                showTab(idx);
                click(1.1f);
            }));
            tx += tw + 4;
        }
        knob.update(dt, m.enabled ? 1 : 0);
        float kx = px + pw - pad - 20;
        Draw.toggle(g, kx, ty + 3.75f, knob.value, knob.velocity, a);
        pointer |= in(mx, my, kx - 4, ty, 28, 18);
        hits.add(new Hit(kx - 4, ty, 28, 18, () -> {
            m.toggle();
            Config.save();
            click(m.enabled ? 1.25f : 0.85f);
        }));

        // ---- pied : annuler / rétablir, réinitialiser, terminer
        float fy = py + ph - pad - 18;
        float ux = px + pad;
        ux += textButton(g, mx, my, "Undo", ux, fy, !undo.isEmpty(), this::undo, a) + 12;
        ux += textButton(g, mx, my, "Redo", ux, fy, !redo.isEmpty(), this::redo, a) + 16;
        Draw.text(g, "Left click draws · right click erases", ux, fy + 6, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float dw = 64, dx = px + pw - pad - dw;
        button(g, mx, my, "Done", dx, fy, dw, 18, true, this::onClose, a);
        float rw0 = Draw.width("Reset", 1f);
        textButton(g, mx, my, "Reset", dx - 14 - rw0, fy, true, this::resetAll, a);

        // ---- grille à gauche, onglet à droite
        float top = ty + 18 + 10, bottom = fy - 10, rh = bottom - top;
        float gs = Math.min(rh, pw * 0.46f);
        grid(g, mx, my, px + pad, top, gs, a);
        float rx = px + pad + gs + 14, rw = px + pw - pad - rx;
        switch (tab) {
            case SHAPE -> shapeTab(g, mx, my, rx, top, rw, rh, a);
            case TARGET -> targetTab(g, mx, my, rx, top, rw, rh, a);
            case COLORS -> colorsTab(g, mx, my, rx, top, rw, rh, a);
            case SETTINGS -> panelAt(g, mx, my, rx, top, rw, rh, a);
            case TEMPLATES -> templatesTab(g, mx, my, rx, top, rw, rh, a);
            default -> presetsTab(g, mx, my, rx, top, rw, rh, a);
        }
        if (pointer) g.requestCursor(CursorTypes.POINTING_HAND);
    }

    private void grid(GuiGraphics g, int mx, int my, float x, float y, float gs, float a) {
        CrosshairArt art = art();
        int n = art.size;
        // Target montre le viseur principal en fantôme pour caler la forme de visée dessus
        int[] ghost = tab == TARGET && CrosshairArt.MAIN.size == n ? CrosshairArt.MAIN.pixels : null;
        cell = gs / n;
        gx = x;
        gy = y;
        Draw.rrect(g, x - 2, y - 2, gs + 4, gs + 4, 4, Draw.withAlpha(0x000000, 0.45f * a));
        float gap = cell >= 7 ? 0.5f : 0;
        int mid = n / 2;
        for (int cy = 0; cy < n; cy++) {
            for (int cx = 0; cx < n; cx++) {
                int c = art.pixels[cy * n + cx];
                int col;
                if ((c >>> 24) > 0) col = c;
                else if (ghost != null && (ghost[cy * n + cx] >>> 24) > 0) col = 0xFF3A3A3A;
                // repère du centre : une ligne en grille impaire, deux en grille paire (ancien dessin)
                else col = cx == mid || cy == mid || n % 2 == 0 && (cx == mid - 1 || cy == mid - 1) ? 0xFF262626 : 0xFF1A1A1A;
                Draw.rect(g, x + cx * cell + gap, y + cy * cell + gap, cell - 2 * gap, cell - 2 * gap, Draw.withAlpha(col & 0xFFFFFF, (col >>> 24) / 255f * a));
            }
        }
        if (in(mx, my, x, y, n * cell, n * cell)) {
            int hx = (int) ((mx - x) / cell), hy = (int) ((my - y) / cell);
            Draw.ring(g, x + hx * cell, y + hy * cell, cell, cell, 0, Draw.withAlpha(0xFFFFFF, 0.8f * a));
            pointer = true;
            if (painting) paint(hx, hy);
        }
    }

    /** Aperçu taille réelle, dans une boîte (la rotation et le décalage n'en sortent pas). */
    private void preview(GuiGraphics g, float x, float y, float w, float h, boolean aim, String caption, float a) {
        Draw.rrect(g, x, y, w, h, 8, Draw.withAlpha(0x000000, 0.3f * a));
        g.enableScissor((int) x, (int) y, (int) (x + w), (int) (y + h));
        VisualModules.previewCrosshair(g, x + w / 2, y + h / 2, aim);
        g.disableScissor();
        Draw.text(g, caption, x + 8, y + h - 12, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    private void shapeTab(GuiGraphics g, int mx, int my, float x, float y, float w, float h, float a) {
        float pv = Math.max(40, h - 127);
        boolean drawing = m.opt("style", 2) == VisualModules.CUSTOM;
        preview(g, x, y, w, pv, false, drawing ? "Real size" : "Built-in shape in use · draw in the grid to switch", a);
        y += pv + 10;
        float bw = (w - 8) / 2;
        button(g, mx, my, "Clear", x, y, bw, 18, false, () -> {
            remember(false);
            art().pixels = new int[art().size * art().size];
            touched();
        }, a);
        button(g, mx, my, "Flip", x + bw + 8, y, bw, 18, false, () -> {
            remember(false);
            CrosshairArt art = art();
            int n = art.size;
            int[] out = new int[n * n];
            for (int i = 0; i < out.length; i++) out[i] = art.pixels[(i / n) * n + (n - 1 - i % n)];
            art.pixels = out;
            touched();
        }, a);
        y += 28;
        Draw.text(g, "Mirror", x, y, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        y += 11;
        segmented(g, mx, my, x, y, w, new String[]{"Off", "Left/right", "Up/down", "Both"}, (int) m.opt("mirror", 3), i -> m.set("mirror", i), a);
        y += 28;
        float cw = (w - 14) / 2;
        double ds = m.opt("drawSize", 16);
        slider(g, mx, my, x, y, cw, "Size", String.format(Locale.ROOT, "%.1fx", ds / 16), 0.5, 4, 0.1, ds / 16, v -> m.set("drawSize", v * 16), a);
        double rot = m.opt("rot", 0);
        slider(g, mx, my, x + cw + 14, y, cw, "Rotation", Math.round(rot) + "°", 0, 355, 5, rot, v -> m.set("rot", v), a);
        y += 28;
        double ox = m.opt("ox", 0), oy = m.opt("oy", 0);
        slider(g, mx, my, x, y, cw, "Move X", Math.round(ox) + " px", -20, 20, 1, ox, v -> m.set("ox", v), a);
        slider(g, mx, my, x + cw + 14, y, cw, "Move Y", Math.round(oy) + " px", -20, 20, 1, oy, v -> m.set("oy", v), a);
    }

    private void targetTab(GuiGraphics g, int mx, int my, float x, float y, float w, float h, float a) {
        float pv = Math.max(40, h - 104);
        preview(g, x, y, w, pv, true, "Aiming at a target", a);
        y += pv + 8;
        toggleRow(g, mx, my, x, y, w, "Use this shape", "tShape", false, a);
        y += 22;
        toggleRow(g, mx, my, x, y, w, "Change color", "onTarget", true, a);
        y += 26;
        segmented(g, mx, my, x, y, w, new String[]{"Players", "All entities"}, (int) m.opt("tMode", 1), i -> m.set("tMode", i), a);
        y += 26;
        float bw = (w - 8) / 2;
        button(g, mx, my, "Clear", x, y, bw, 18, false, () -> {
            remember(false);
            CrosshairArt.TARGET.pixels = new int[CrosshairArt.TARGET.size * CrosshairArt.TARGET.size];
            touched();
        }, a);
        button(g, mx, my, "Copy main", x + bw + 8, y, bw, 18, false, () -> {
            remember(false);
            CrosshairArt.TARGET.size = CrosshairArt.MAIN.size;
            CrosshairArt.TARGET.pixels = CrosshairArt.MAIN.pixels.clone();
            m.set("tShape", true);
            touched();
        }, a);
    }

    private void colorsTab(GuiGraphics g, int mx, int my, float x, float y, float w, float h, float a) {
        Draw.text(g, "Pencil", x, y, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        float s = 16, sy = y + 11;
        for (int i = 0; i < PALETTE.length; i++) {
            float sx = x + i * (s + 6);
            boolean sel = pencil == PALETTE[i], hv = in(mx, my, sx, sy, s, s);
            pointer |= hv;
            Draw.rrect(g, sx, sy, s, s, 4, Draw.withAlpha(PALETTE[i] & 0xFFFFFF, a));
            Draw.ring(g, sx, sy, s, s, 4, Draw.withAlpha(sel ? Theme.accent() : 0xFFFFFF, (sel ? 1f : hv ? 0.5f : 0.2f) * a));
            int col = PALETTE[i];
            hits.add(new Hit(sx, sy, s, s, () -> {
                pencil = col;
                click(1.3f);
            }));
        }
        float top = sy + s + 8;
        panelAt(g, mx, my, x, top, w, y + h - top, a);
    }

    private void panelAt(GuiGraphics g, int mx, int my, float x, float y, float w, float h, float a) {
        rpX = x - 6;
        rpY = y;
        rpW = w + 12;
        rpH = h;
        panel.render(g, rpX, rpY, rpW, rpH, mx, my, a);
    }

    private void templatesTab(GuiGraphics g, int mx, int my, float x, float y, float w, float h, float a) {
        float bottom = y + h;
        float t = (w - 7 * 5) / 8;
        int style = (int) m.opt("style", 2);
        Draw.text(g, "Built-in shapes", x, y, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        y += 11;
        for (int i = 0; i < VisualModules.CUSTOM; i++) {
            float tx = x + i * (t + 5);
            boolean sel = style == i, hv = in(mx, my, tx, y, t, t);
            pointer |= hv;
            Draw.rrect(g, tx, y, t, t, 6, Draw.withAlpha(hv ? 0x2A2A2A : 0x1F1F1F, a));
            if (sel) Draw.ring(g, tx, y, t, t, 6, Draw.withAlpha(Theme.accent(), a));
            VisualModules.drawCrosshairShape(g, tx + t / 2, y + t / 2, i, Draw.withAlpha(0xFFFFFF, a), t / 40f);
            int idx = i;
            hits.add(new Hit(tx, y, t, t, () -> {
                m.set("style", idx);
                Config.save();
                click(1.1f);
            }));
        }
        y += t + 12;
        Draw.text(g, "Drawings (load into the grid)", x, y, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        y += 11;
        for (int i = 0; i < templateThumbs.length; i++) {
            float tx = x + (i % 8) * (t + 5), ty = y + (i / 8) * (t + 5);
            boolean hv = in(mx, my, tx, ty, t, t);
            pointer |= hv;
            Draw.rrect(g, tx, ty, t, t, 6, Draw.withAlpha(hv ? 0x2A2A2A : 0x1F1F1F, a));
            drawThumb(g, templateThumbs[i], tx + 3, ty + 3, t - 6, a);
            int idx = i;
            hits.add(new Hit(tx, ty, t, t, () -> {
                int n = CrosshairArt.MAIN.size;
                useDrawing(n, CrosshairArt.Presets.pixel(idx, n));
                click(1.2f);
            }));
        }
        // le modèle choisi se voit tout de suite, en taille réelle
        float py = y + 2 * (t + 5) + 5;
        if (bottom - py >= 30) preview(g, x, py, w, bottom - py, false, "Real size", a);
    }

    private void presetsTab(GuiGraphics g, int mx, int my, float x, float y, float w, float h, float a) {
        Draw.text(g, "Your presets", x, y, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        Draw.text(g, "Empty slot: saves the drawing · right click: delete", x, y + 11, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        y += 26;
        slotS = Math.min((w - 3 * 8) / 4, (h - 26 - 8) / 2);
        for (int i = 0; i < SLOTS; i++) {
            float sx = x + (i % 4) * (slotS + 8), sy = y + (i / 4) * (slotS + 8);
            slotX[i] = sx;
            slotY[i] = sy;
            boolean hv = in(mx, my, sx, sy, slotS, slotS);
            pointer |= hv;
            Draw.rrect(g, sx, sy, slotS, slotS, 8, Draw.withAlpha(hv ? 0x2A2A2A : 0x1C1C1C, a));
            int idx = i;
            if (slots[i] == null) {
                Draw.centered(g, "Save here", sx + slotS / 2, sy + slotS / 2 - 3.5f, 0.85f, Draw.withAlpha(hv ? Theme.TEXT : Theme.TEXT_MUTED, a));
                hits.add(new Hit(sx, sy, slotS, slotS, () -> {
                    CrosshairArt.write(CrosshairArt.presetFile(idx), CrosshairArt.MAIN.size, CrosshairArt.MAIN.pixels);
                    slots[idx] = CrosshairArt.MAIN.pixels.clone();
                    slotThumbs[idx] = thumb(slots[idx]);
                    click(1.3f);
                }));
            } else {
                drawThumb(g, slotThumbs[i], sx + 6, sy + 6, slotS - 12, a);
                if (hv) Draw.ring(g, sx, sy, slotS, slotS, 8, Draw.withAlpha(0xFFFFFF, 0.4f * a));
                hits.add(new Hit(sx, sy, slotS, slotS, () -> {
                    useDrawing((int) Math.sqrt(slots[idx].length), slots[idx].clone());
                    click(1.2f);
                }));
            }
        }
    }

    // ===================================================================== composants

    private void button(GuiGraphics g, int mx, int my, String label, float x, float y, float w, float h, boolean primary, Runnable action, float a) {
        boolean hv = in(mx, my, x, y, w, h);
        pointer |= hv;
        int bg = primary ? Theme.accent() : hv ? 0x2E2E2E : 0x232323;
        if (primary && hv) bg = Draw.lerpColor(bg, 0xFFFFFF, 0.1f);
        Draw.rrect(g, x, y, w, h, 6, Draw.withAlpha(bg, a));
        Draw.centered(g, label, x + w / 2, y + h / 2 - 4, 1f, Draw.withAlpha(primary ? Theme.onAccent() : Theme.TEXT, a));
        hits.add(new Hit(x, y, w, h, () -> {
            action.run();
            click(1.1f);
        }));
    }

    /** Bouton texte seul (pied de page) ; renvoie sa largeur. */
    private float textButton(GuiGraphics g, int mx, int my, String label, float x, float y, boolean enabled, Runnable action, float a) {
        float w = Draw.width(label, 1f);
        boolean hv = enabled && in(mx, my, x - 3, y, w + 6, 18);
        pointer |= hv;
        Draw.text(g, label, x, y + 5, 1f, Draw.withAlpha(!enabled ? 0x555555 : hv ? Theme.TEXT : Theme.TEXT_DIM, a));
        if (enabled) hits.add(new Hit(x - 3, y, w + 6, 18, () -> {
            action.run();
            click(1.1f);
        }));
        return w;
    }

    private void segmented(GuiGraphics g, int mx, int my, float x, float y, float w, String[] opts, int sel, IntConsumer set, float a) {
        float h = 18, sw = (w - 4) / opts.length;
        Draw.rrect(g, x, y, w, h, 7, Draw.withAlpha(0x000000, 0.35f * a));
        for (int i = 0; i < opts.length; i++) {
            float sx = x + 2 + i * sw;
            boolean hv = in(mx, my, sx, y + 2, sw, h - 4);
            pointer |= hv;
            if (i == sel) Draw.rrect(g, sx, y + 2, sw, h - 4, 5, Draw.withAlpha(0x2E2E2E, a));
            Draw.centered(g, opts[i], sx + sw / 2, y + 5.5f, 0.9f, Draw.withAlpha(i == sel || hv ? Theme.TEXT : Theme.TEXT_DIM, a));
            int idx = i;
            hits.add(new Hit(sx, y + 2, sw, h - 4, () -> {
                set.accept(idx);
                Config.save();
                click(1.1f);
            }));
        }
    }

    private void toggleRow(GuiGraphics g, int mx, int my, float x, float y, float w, String label, String key, boolean def, float a) {
        boolean on = m.flag(key, def), hv = in(mx, my, x, y, w, 20);
        pointer |= hv;
        Spring k = knobs.computeIfAbsent(key, s -> Motion.knob(on ? 1 : 0));
        k.update(dt, on ? 1 : 0);
        Draw.text(g, label, x, y + 6, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.toggle(g, x + w - 20, y + 4.75f, k.value, k.velocity, a);
        hits.add(new Hit(x, y, w, 20, () -> {
            m.set(key, !on);
            Config.save();
            click(on ? 0.85f : 1.25f);
        }));
    }

    private void slider(GuiGraphics g, int mx, int my, float x, float y, float w, String label, String value,
                        double min, double max, double step, double cur, DoubleConsumer set, float a) {
        Draw.text(g, label, x, y, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, value, x + w - Draw.width(value, 0.95f), y, 0.95f, Draw.withAlpha(Theme.TEXT_DIM, a));
        float ty = y + 14, f = Draw.clamp01((float) ((cur - min) / (max - min)));
        Draw.rrect(g, x, ty, w, 3, 1.5f, Draw.withAlpha(0xFFFFFF, 0.10f * a));
        boolean hv = in(mx, my, x - 4, y, w + 8, 22), active = drag != null && drag.x() == x && drag.w() == w;
        pointer |= hv;
        float ks = 8 + (active ? 2 : hv ? 1 : 0);
        // la barre s'arrête sous le bord du bouton : le rendu GUI peut la poser par-dessus
        if (w * f - ks / 2 > 1) Draw.rrect(g, x, ty, w * f - ks / 2 + 1, 3, 1.5f, Draw.withAlpha(Theme.accent(), a));
        Draw.rrect(g, x + w * f - ks / 2, ty + 1.5f - ks / 2, ks, ks, ks / 2, Draw.withAlpha(0xFFFFFF, a));
        hits.add(new Hit(x - 4, y, w + 8, 22, () -> {
            drag = new Drag(x, w, min, max, step, set);
            drag.at(clickX);
        }));
    }

    /** Miniature d'au plus 16 cases de côté : chaque case prend le premier pixel visible de son bloc (les traits fins restent). */
    private static int[] thumb(int[] p) {
        int n = (int) Math.sqrt(p.length), s = n;
        while (s > 16) s /= 2;
        int[] t = new int[s * s];
        for (int i = 0; i < p.length; i++) {
            int k = (i / n * s / n) * s + (i % n) * s / n;
            if ((t[k] >>> 24) == 0) t[k] = p[i];
        }
        return t;
    }

    private static void drawThumb(GuiGraphics g, int[] t, float x, float y, float s, float a) {
        int n = (int) Math.sqrt(t.length);
        float ps = s / n;
        for (int k = 0; k < t.length; k++) {
            if ((t[k] >>> 24) == 0) continue;
            Draw.rect(g, x + (k % n) * ps, y + (k / n) * ps, ps, ps, Draw.withAlpha(t[k] & 0xFFFFFF, (t[k] >>> 24) / 255f * a));
        }
    }

    // ===================================================================== dessin

    private void paint(int x, int y) {
        int n = art().size, c = erasing ? 0 : pencil, mode = (int) m.opt("mirror", 3);
        set(x, y, c);
        if (mode == 1 || mode == 3) set(n - 1 - x, y, c);
        if (mode == 2 || mode == 3) set(x, n - 1 - y, c);
        if (mode == 3) set(n - 1 - x, n - 1 - y, c);
    }

    private void set(int x, int y, int c) {
        CrosshairArt art = art();
        int n = art.size;
        if (x < 0 || y < 0 || x >= n || y >= n || art.pixels[y * n + x] == c) return;
        if (stroke != null) {
            undo.push(stroke);
            if (undo.size() > 100) undo.removeLast();
            redo.clear();
            stroke = null;
        }
        art.pixels[y * n + x] = c;
        touched();
    }

    // ===================================================================== entrées

    private boolean panelTab() {
        return tab == COLORS || tab == SETTINGS;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean dbl) {
        double mx = event.x(), my = event.y();
        clickX = mx;
        if (panelTab() && in(mx, my, rpX, rpY, rpW, rpH)) {
            panel.click(mx, my);
            return true;
        }
        int n = art().size;
        if (in(mx, my, gx, gy, n * cell, n * cell)) {
            stroke = snap(false);
            painting = true;
            erasing = event.button() == 1;
            // dessiner sur le viseur principal en fait le viseur actif
            if (tab != TARGET && !erasing) m.set("style", VisualModules.CUSTOM);
            paint((int) ((mx - gx) / cell), (int) ((my - gy) / cell));
            return true;
        }
        if (event.button() == 1 && tab == PRESETS) {
            for (int i = 0; i < SLOTS; i++) {
                if (slots[i] != null && in(mx, my, slotX[i], slotY[i], slotS, slotS)) {
                    try {
                        Files.deleteIfExists(CrosshairArt.presetFile(i));
                    } catch (Exception ignored) {
                        // fichier verrouillé : l'emplacement reste plein
                        return true;
                    }
                    slots[i] = slotThumbs[i] = null;
                    click(0.8f);
                    return true;
                }
            }
        }
        if (event.button() != 0) return true;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (in(mx, my, h.x(), h.y(), h.w(), h.h())) {
                h.action().run();
                return true;
            }
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (drag != null) {
            drag.at(event.x());
            return true;
        }
        if (panelTab() && panel.drag(event.x(), event.y())) return true;
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        painting = erasing = false;
        stroke = null;
        if (drag != null) {
            drag = null;
            Config.save();
        }
        panel.release();
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (panelTab()) panel.scroll(mx, my, sy);
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (event.isAllowedChatCharacter() && panel.charTyped(event.codepointAsString())) return true;
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if ((panel.focused() != null || Rows.KeyBind.listening != null) && panel.keyPressed(key, event.modifiers())) return true;
        boolean ctrl = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0, shift = (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0;
        if (ctrl && (key == GLFW.GLFW_KEY_Y || key == GLFW.GLFW_KEY_Z && shift)) {
            redo();
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_Z) {
            undo();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        if (dirty) {
            CrosshairArt.MAIN.save();
            CrosshairArt.TARGET.save();
        }
        Config.save();
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return parent == null || parent.isPauseScreen();
    }
}
