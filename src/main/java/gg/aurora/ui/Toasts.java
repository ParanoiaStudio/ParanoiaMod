package gg.aurora.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.List;

/**
 * Notifications Paranoia : cartes plates en bas à droite, empilées vers le haut (la plus récente au plus près
 * du coin). Le haut de l'écran reste aux effets, à la barre de boss et aux toasts vanilla. Elles entrent par un
 * court glissement fondu, restent 5 s, puis s'effacent.
 */
public final class Toasts {
    private Toasts() {}

    private static final class Toast {
        final String icon, title, body;
        final boolean important;
        final long born = System.currentTimeMillis();
        final Spring show = Motion.panel(0);
        final Spring y = Motion.panel(0);
        boolean placed;

        Toast(String icon, String title, String body, boolean important) {
            this.icon = icon;
            this.title = title;
            this.body = body;
            this.important = important;
        }
    }

    private static final List<Toast> LIST = new ArrayList<>();
    private static long last = System.nanoTime();
    /** Largeur, hauteur sans / avec texte, marge au bord, écart entre cartes, durée d'affichage (s). */
    private static final float W = 200, H1 = 26, H2 = 36, M = 8, GAP = 5, LIFE = 5f;

    public static void push(String icon, String title, String body, boolean important) {
        Minecraft client = Minecraft.getInstance();
        if (client != null && !client.isSameThread()) { // social thread: the list is render-thread only
            client.execute(() -> push(icon, title, body, important));
            return;
        }
        if (LIST.size() >= 4) LIST.remove(0);
        LIST.add(new Toast(icon, title, body, important));
        if (important) Sfx.alert();
        else Sfx.toast();
    }

    public static void render(GuiGraphics g) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        if (LIST.isEmpty()) return;
        long ms = System.currentTimeMillis();
        LIST.removeIf(t -> ms - t.born > (LIFE + 1) * 1000);
        float gw = g.guiWidth(), x0 = gw - W - M;
        // écran étroit en jeu : la carte toucherait la barre d'action (+ main secondaire), on la remonte au-dessus
        boolean overHotbar = Minecraft.getInstance().level != null && x0 < gw / 2 + 91 + 30;
        float bottom = g.guiHeight() - (overHotbar ? 64 : M);
        int acc = Theme.accent();
        for (int i = LIST.size() - 1; i >= 0; i--) {
            Toast t = LIST.get(i);
            float age = (ms - t.born) / 1000f;
            t.show.update(dt, age < LIFE ? 1 : 0);
            float a = Draw.clamp01(t.show.value);
            boolean hasBody = t.body != null && !t.body.isBlank();
            float h = hasBody ? H2 : H1;
            if (!t.placed) {
                t.y.set(bottom - h);
                t.placed = true;
            }
            t.y.update(dt, bottom - h);
            float x = x0 + (1 - t.show.value) * 14, y = t.y.value;

            Draw.glow(g, x, y + 2, W, h, 8, Draw.withAlpha(0x000000, 0.5f * a));
            Draw.rrect(g, x, y, W, h, 7, Draw.withAlpha(Theme.PANEL, 0.96f * a));
            Draw.ring(g, x, y, W, h, 7, Draw.withAlpha(0xFFFFFF, 0.08f * a));
            // l'accent ne sert qu'à l'important : filet à gauche, icône et barre de temps
            if (t.important) Draw.rrect(g, x + 3, y + 7, 2, h - 14, 1, Draw.withAlpha(acc, a));
            Draw.icon(g, t.icon, x + 17, y + h / 2, 10,
                    Draw.withAlpha(t.important ? Theme.aurora() : Theme.TEXT_DIM, a));

            float tx = x + 30, maxW = x + W - 10 - tx;
            if (hasBody) {
                Draw.text(g, Draw.fit(t.title, 0.9f, maxW), tx, y + 8, 0.9f, Draw.withAlpha(Theme.TEXT, a));
                Draw.text(g, Draw.fit(t.body, 0.78f, maxW), tx, y + 20, 0.78f, Draw.withAlpha(Theme.TEXT_DIM, a));
            } else {
                Draw.text(g, Draw.fit(t.title, 0.9f, maxW), tx, y + h / 2 - 3.5f, 0.9f, Draw.withAlpha(Theme.TEXT, a));
            }

            // temps restant : filet fin au ras du bas, neutre sauf pour l'important
            float left = Draw.clamp01(1 - age / LIFE), bw = (W - 20) * left;
            if (bw > 1) Draw.rect(g, x + 10, y + h - 2.5f, bw, 1,
                    t.important ? Draw.withAlpha(acc, 0.9f * a) : Draw.withAlpha(0xFFFFFF, 0.16f * a));
            bottom -= (h + GAP) * a;
        }
    }
}
