package gg.aurora.ui;

import static gg.aurora.ui.Draw.fit;
import net.minecraft.client.gui.GuiGraphics;

/** Rows of the {@link ProfileScreen} edit drawer: the list of editable parts, group titles, and visual pickers (tiles, colour swatches). */
final class ProfileEditRows {
    private ProfileEditRows() {}

    /** Entrée de la liste : icône, nom, valeur actuelle, chevron. */
    static final class Nav extends Rows.Row {
        private final ProfileScreen s;
        final String key, icon;
        final java.util.function.Supplier<String> value;

        Nav(ProfileScreen s, String key, String icon, java.util.function.Supplier<String> value) {
            super(ProfileScreen.targetName(key), null);
            this.s = s;
            this.key = key;
            this.icon = icon;
            this.value = value;
        }

        @Override
        public float height() {
            return 24;
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            boolean on = Rows.inside(mx, my, x, y, w, 24) && h.inView(my);
            hover.update(h.dt(), on ? 1 : 0);
            if (on) {
                h.pointer();
                s.navHover = key;
            }
            float k = hover.value;
            Draw.rrect(g, x, y, w, 24, 6, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, k), 0.9f * a));
            Draw.icon(g, icon, x + 12, y + 12, 9, Draw.withAlpha(Draw.lerpColor(Theme.TEXT_DIM, Theme.TEXT, k), a));
            Draw.text(g, label, x + 24, y + 8, 0.95f, Draw.withAlpha(Theme.TEXT, a));
            String v = value == null ? null : value.get();
            float vr = x + w - 16 + 2 * k;
            Draw.text(g, "›", vr + 4, y + 7, 1f, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (v != null && !v.isEmpty()) {
                float room = vr - (x + 30 + Draw.width(label, 0.95f)) - 4;
                String fv = fit(v, 0.78f, room);
                Draw.text(g, fv, vr - Draw.width(fv, 0.78f), y + 8.6f, 0.78f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            }
        }

        @Override
        public boolean click(Rows.Host h, double mx, double my, float x, float y, float w) {
            s.pendingSelect = key;
            return true;
        }
    }

    /** Titre de groupe dans la liste. */
    static final class Group extends Rows.Row {
        Group(String label) {
            super(label, null);
        }

        @Override
        public float height() {
            return 14;
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            hover.update(h.dt(), 0);
            Draw.text(g, label, x + 2, y + 5, 0.78f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        }
    }

    /** Dessin d'une vignette de choix. */
    interface Paint {
        void at(GuiGraphics g, int i, float x, float y, float w, float h, float a);
    }

    /**
     * Choix visuel : une grille de vignettes qui montrent le résultat (cadre, style de carte, thème…), au lieu d'une
     * liste de noms à faire défiler.
     */
    static final class Tiles extends Rows.Row {
        final String[] names;
        final java.util.function.IntSupplier get;
        final java.util.function.IntConsumer set;
        final float minW, th;
        final Paint paint;
        final Spring[] hovers;
        float lastW = ProfileScreen.DRAWER_W - 16;

        Tiles(String label, String[] names, float minW, float th, java.util.function.IntSupplier get, java.util.function.IntConsumer set, Paint paint) {
            super(label, null);
            this.names = names;
            this.minW = minW;
            this.th = th;
            this.get = get;
            this.set = set;
            this.paint = paint;
            hovers = new Spring[names.length];
            for (int i = 0; i < hovers.length; i++) hovers[i] = Motion.hover(0);
        }

        int cols(float w) {
            return Math.max(1, Math.min(names.length, (int) ((w + 6) / (minW + 6))));
        }

        @Override
        public float height() {
            int c = cols(lastW), r = (names.length + c - 1) / c;
            return 18 + r * (th + 6);
        }

        private float[] cell(int i, float x, float y, float w) {
            int c = cols(w);
            float tw = (w - (c - 1) * 6) / c;
            return new float[]{x + (i % c) * (tw + 6), y + 18 + (i / c) * (th + 6), tw};
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            lastW = w;
            hover.update(h.dt(), 0);
            Draw.text(g, label, x + 2, y + 5, 0.78f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            int sel = get.getAsInt();
            for (int i = 0; i < names.length; i++) {
                float[] c = cell(i, x, y, w);
                float cx = c[0], cy = c[1], tw = c[2];
                boolean on = Rows.inside(mx, my, cx, cy, tw, th) && h.inView(my);
                if (on) h.pointer();
                hovers[i].update(h.dt(), on ? 1 : 0);
                float k = hovers[i].value;
                boolean s = i == sel;
                Draw.rrect(g, cx, cy, tw, th, 7, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, k), 0.95f * a));
                float ph = th - 15;
                g.enableScissor((int) cx + 1, (int) cy + 1, (int) (cx + tw - 1), (int) (cy + ph));
                paint.at(g, i, cx + 3, cy + 3, tw - 6, ph - 4, a);
                g.disableScissor();
                String n = fit(names[i], 0.75f, tw - 6);
                Draw.centered(g, n, cx + tw / 2, cy + th - 11, 0.75f, Draw.withAlpha(s ? Theme.TEXT : Theme.TEXT_DIM, a));
                Draw.ring(g, cx, cy, tw, th, 7, Draw.withAlpha(0xFFFFFF, (s ? 0.9f : 0.06f + 0.14f * k) * a));
            }
        }

        @Override
        public boolean click(Rows.Host h, double mx, double my, float x, float y, float w) {
            for (int i = 0; i < names.length; i++) {
                float[] c = cell(i, x, y, w);
                if (Rows.inside(mx, my, c[0], c[1], c[2], th)) {
                    set.accept(i);
                    h.sound(1.1f);
                    h.changed();
                    return true;
                }
            }
            return false;
        }
    }

    /** Pastilles de couleur prêtes à l'emploi ; -1 = couleur par défaut. Le réglage fin reste dans « Custom ». */
    static final class Palette extends Rows.Row {
        final int[] colors;
        final java.util.function.IntSupplier get;
        final java.util.function.IntConsumer set;
        final Spring[] grow;
        float lastW = ProfileScreen.DRAWER_W - 16;
        static final float S = 16, G = 7;

        Palette(String label, int[] colors, java.util.function.IntSupplier get, java.util.function.IntConsumer set) {
            super(label, null);
            this.colors = colors;
            this.get = get;
            this.set = set;
            grow = new Spring[colors.length];
            for (int i = 0; i < grow.length; i++) grow[i] = Motion.knob(0);
        }

        int cols(float w) {
            return Math.max(1, (int) ((w - 4 + G) / (S + G)));
        }

        @Override
        public float height() {
            int c = cols(lastW);
            return 18 + ((colors.length + c - 1) / c) * (S + G);
        }

        @Override
        public void draw(Rows.Host h, GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
            lastW = w;
            hover.update(h.dt(), 0);
            Draw.text(g, label, x + 2, y + 5, 0.78f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            int cur = get.getAsInt(), c = cols(w);
            for (int i = 0; i < colors.length; i++) {
                float gx = x + 4 + (i % c) * (S + G), gy = y + 20 + (i / c) * (S + G);
                boolean on = Rows.inside(mx, my, gx - 2, gy - 2, S + 4, S + 4) && h.inView(my);
                if (on) h.pointer();
                boolean sel = colors[i] == cur || colors[i] < 0 && cur < 0;
                grow[i].update(h.dt(), sel ? 1 : on ? 0.5f : 0);
                float e = grow[i].value, ss = S + 2 * e, ox = gx + S / 2 - ss / 2, oy = gy + S / 2 - ss / 2;
                if (colors[i] < 0) {
                    // « par défaut » : pastille vide barrée
                    Draw.ring(g, ox, oy, ss, ss, ss / 2, Draw.withAlpha(0xFFFFFF, 0.5f * a));
                    Draw.centered(g, "/", gx + S / 2, gy + 4, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
                } else {
                    Draw.rrect(g, ox, oy, ss, ss, ss / 2, Draw.withAlpha(colors[i], a));
                }
                if (sel) Draw.ring(g, ox - 2.5f, oy - 2.5f, ss + 5, ss + 5, (ss + 5) / 2, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            }
        }

        @Override
        public boolean click(Rows.Host h, double mx, double my, float x, float y, float w) {
            int c = cols(w);
            for (int i = 0; i < colors.length; i++) {
                float gx = x + 4 + (i % c) * (S + G), gy = y + 20 + (i / c) * (S + G);
                if (Rows.inside(mx, my, gx - 2, gy - 2, S + 4, S + 4)) {
                    set.accept(colors[i]);
                    h.sound(1.15f);
                    h.changed();
                    return true;
                }
            }
            return false;
        }
    }
}
