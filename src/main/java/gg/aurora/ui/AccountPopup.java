package gg.aurora.ui;

import com.mojang.authlib.GameProfile;
import gg.aurora.Accounts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.PlayerSkin;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Fenêtre « Your Accounts » du menu principal : un clic sur un compte le prend, « ••• » propose de le retirer,
 * « Add Account » ouvre la connexion Microsoft par code. Dessinée par l'écran titre, par-dessus son fond.
 */
final class AccountPopup {
    private record Hit(float x, float y, float w, float h, Runnable action) {}

    private final List<Hit> hits = new ArrayList<>();
    private final Map<String, Float> hover = new HashMap<>();
    private final Map<String, Supplier<PlayerSkin>> heads = new HashMap<>();
    private boolean open, loginView;
    private float o;
    /** Compte dont le menu « ••• » est ouvert. */
    private String menuFor;
    private float px, py, pw, ph;

    boolean isOpen() {
        return open || o > 0.02f;
    }

    void show() {
        open = true;
        loginView = false;
        menuFor = null;
    }

    void close() {
        if (loginView && Accounts.login != null && !Accounts.login.failed) Accounts.cancelLogin();
        open = false;
        loginView = false;
    }

    /** Tête d'un compte : skin du profil Mojang, lu une fois en tâche de fond ; skin par défaut en attendant. */
    private PlayerSkin head(Accounts.Account a) {
        Minecraft mc = Minecraft.getInstance();
        Supplier<PlayerSkin> s = heads.get(a.uuid);
        if (s == null) {
            var id = a.id();
            heads.put(a.uuid, () -> DefaultPlayerSkin.get(id));
            Thread.ofVirtual().name("Paranoia account head").start(() -> {
                try {
                    var res = mc.services().sessionService().fetchProfile(id, false);
                    GameProfile gp = res != null ? res.profile() : null;
                    if (gp != null) mc.execute(() -> heads.put(a.uuid, mc.getSkinManager().createLookup(gp, false)));
                } catch (RuntimeException ignored) {
                }
            });
            s = heads.get(a.uuid);
        }
        return s.get();
    }

    private float hv(String key, boolean on, float dt) {
        float v = Draw.smooth(hover.getOrDefault(key, 0f), on ? 1 : 0, 18, dt);
        hover.put(key, v);
        return v;
    }

    private static boolean in(float mx, float my, float x, float y, float w, float h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    /** Dessine la fenêtre ; renvoie vrai quand la souris est sur un élément cliquable. */
    boolean render(GuiGraphics g, float w, float h, int mx, int my, float dt) {
        o = Draw.smooth(o, open ? 1 : 0, 14, dt);
        hits.clear();
        if (o <= 0.02f) return false;
        if (loginView && Accounts.login == null && !Accounts.starting) loginView = false;
        float a = Draw.clamp01(o);
        Draw.rect(g, 0, 0, w, h, Draw.withAlpha(Theme.BG, 0.6f * a));

        List<Accounts.Account> list = Accounts.all();
        pw = 240;
        ph = loginView ? 150 : 34 + list.size() * 26 + 6 + 22 + 16;
        px = (w - pw) / 2;
        py = (h - ph) / 2 + (1 - a) * 8;
        Draw.glow(g, px, py + 4, pw, ph, 16, Draw.withAlpha(0x000000, 0.7f * a));
        Draw.rrect(g, px, py, pw, ph, 12, Draw.withAlpha(Theme.PANEL, 0.98f * a));
        Draw.ring(g, px, py, pw, ph, 12, Draw.withAlpha(0xFFFFFF, 0.1f * a));

        boolean pointer = loginView ? renderLogin(g, mx, my, dt, a) : renderList(g, list, mx, my, dt, a);
        for (Hit hit : hits) pointer |= in(mx, my, hit.x(), hit.y(), hit.w(), hit.h());
        return pointer;
    }

    private void heading(GuiGraphics g, String s, float a) {
        Draw.centered(g, Draw.title(s), px + pw / 2, py + 14 + 15.5f * 0.36f, 0.36f, Draw.withAlpha(Theme.TEXT, a));
    }

    private boolean renderList(GuiGraphics g, List<Accounts.Account> list, int mx, int my, float dt, float a) {
        heading(g, "Your Accounts", a);
        float x = px + 12, rw = pw - 24, y = py + 34;
        String busy = Accounts.switching;
        for (Accounts.Account acc : list) {
            boolean active = Accounts.active(acc), menu = acc.uuid.equals(menuFor) && Accounts.removable(acc);
            float dotsX = x + rw - 22;
            boolean overDots = !active && Accounts.removable(acc) && in(mx, my, dotsX, y, 22, 22);
            float e = hv("row" + acc.uuid, in(mx, my, x, y, rw, 22) && !overDots, dt);
            Draw.rrect(g, x, y, rw, 22, 6, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, active ? 0 : e), a));
            if (active) Draw.ring(g, x, y, rw, 22, 6, Draw.withAlpha(Theme.aurora(), 0.55f * a));
            PlayerFaceRenderer.draw(g, head(acc), Math.round(x + 6), Math.round(y + 5), 12);
            Draw.text(g, Draw.fit(acc.name, 1f, rw - 60), x + 24, y + 7.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
            if (acc.uuid.equals(busy)) {
                int n = 1 + (int) (System.currentTimeMillis() / 300 % 3);
                Draw.text(g, ".".repeat(n), x + rw - 18, y + 7, 1f, Draw.withAlpha(Theme.TEXT_DIM, a));
            } else if (active) {
                Draw.icon(g, Icons.CHECK, x + rw - 11, y + 11, 9, Draw.withAlpha(Theme.aurora(), a));
            } else if (menu) {
                String label = "Remove";
                float lw = Draw.width(label, 0.85f) + 14, lx = x + rw - lw - 4;
                float re = hv("remove" + acc.uuid, in(mx, my, lx, y + 4, lw, 14), dt);
                Draw.rrect(g, lx, y + 4, lw, 14, 7, Draw.withAlpha(0xE5484D, (0.7f + 0.3f * re) * a));
                Draw.centered(g, label, lx + lw / 2, y + 7.5f, 0.85f, Draw.withAlpha(0xFFFFFF, a));
                hits.add(new Hit(lx, y + 4, lw, 14, () -> {
                    Accounts.remove(acc);
                    menuFor = null;
                }));
            } else if (Accounts.removable(acc)) {
                float de = hv("dots" + acc.uuid, overDots, dt);
                if (de > 0.01f) Draw.rrect(g, dotsX + 2, y + 4, 18, 14, 7, Draw.withAlpha(0xFFFFFF, 0.12f * de * a));
                for (int i = 0; i < 3; i++) Draw.rrect(g, dotsX + 7 + i * 3.2f, y + 10, 2, 2, 1, Draw.withAlpha(Draw.lerpColor(Theme.TEXT_DIM, Theme.TEXT, de), a));
                hits.add(new Hit(dotsX, y, 22, 22, () -> menuFor = acc.uuid));
            }
            if (!active && busy == null) hits.add(new Hit(x, y, rw, 22, () -> {
                menuFor = null;
                Accounts.use(acc);
            }));
            y += 26;
        }
        y += 6;
        float bw = 130, bx = px + (pw - bw) / 2;
        button(g, "add", "Add Account", bx, y, bw, true, mx, my, dt, a, () -> {
            menuFor = null;
            loginView = true;
            Accounts.addAccount();
        });
        return false;
    }

    private boolean renderLogin(GuiGraphics g, int mx, int my, float dt, float a) {
        heading(g, "Add Account", a);
        float cx = px + pw / 2, y = py + 36;
        Accounts.Login l = Accounts.login;
        if (l == null || Accounts.starting) {
            Draw.centered(g, "Getting a sign-in code…", cx, y + 30, 1f, Draw.withAlpha(Theme.TEXT_DIM, a));
            button(g, "cancel", "Cancel", cx - 45, py + ph - 34, 90, false, mx, my, dt, a, this::back);
            return false;
        }
        if (l.failed) {
            for (String line : wrap(l.status, pw - 32)) {
                Draw.centered(g, line, cx, y + 12, 1f, Draw.withAlpha(0xFF8A8D, a));
                y += 11;
            }
            float by = py + ph - 34;
            button(g, "retry", "Try again", cx - 94, by, 90, true, mx, my, dt, a, Accounts::addAccount);
            button(g, "back", "Back", cx + 4, by, 90, false, mx, my, dt, a, this::back);
            return false;
        }
        Draw.centered(g, "Open microsoft.com/link and enter this code:", cx, y, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        float cw = 130, ch = 26, cy = y + 13;
        float ce = hv("code", in(mx, my, cx - cw / 2, cy, cw, ch), dt);
        Draw.rrect(g, cx - cw / 2, cy, cw, ch, 8, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, ce), a));
        Draw.centered(g, Draw.title(l.code), cx, cy + (ch - 22.5f * 0.42f) / 2 + 15.5f * 0.42f, 0.42f, Draw.withAlpha(Theme.TEXT, a));
        hits.add(new Hit(cx - cw / 2, cy, cw, ch, () -> copy(l)));
        Draw.centered(g, l.status, cx, cy + ch + 9, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float by = py + ph - 34;
        button(g, "openlink", "Copy code & open page", cx - 108, by, 140, true, mx, my, dt, a, () -> {
            copy(l);
            Util.getPlatform().openUri(l.url);
        });
        button(g, "cancel", "Cancel", cx + 38, by, 70, false, mx, my, dt, a, this::back);
        return false;
    }

    private void back() {
        Accounts.cancelLogin();
        loginView = false;
    }

    private static void copy(Accounts.Login l) {
        Minecraft.getInstance().keyboardHandler.setClipboard(l.code);
        gg.aurora.ui.Toasts.push(Icons.COPY, "Code copied", l.code, false);
    }

    private void button(GuiGraphics g, String key, String label, float x, float y, float w, boolean primary, int mx, int my, float dt, float a, Runnable action) {
        float h = 22, e = hv(key, in(mx, my, x, y, w, h), dt);
        if (primary) {
            int c = Draw.lerpColor(Theme.accent(), 0xFFFFFF, 0.12f * e);
            Draw.rrect(g, x, y, w, h, 6, Draw.withAlpha(c, a));
            Draw.centered(g, label, x + w / 2, y + 7.5f, 1f, Draw.withAlpha(Theme.onAccent(), a));
        } else {
            Draw.rrect(g, x, y, w, h, 6, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e), a));
            Draw.centered(g, label, x + w / 2, y + 7.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
        }
        hits.add(new Hit(x, y, w, h, action));
    }

    private static List<String> wrap(String s, float max) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (Draw.width(next, 1f) > max && !line.isEmpty()) {
                out.add(line.toString());
                line = new StringBuilder(word);
            } else line = new StringBuilder(next);
        }
        if (!line.isEmpty()) out.add(line.toString());
        return out;
    }

    /** Toujours consommé quand la fenêtre est ouverte ; un clic hors de la fenêtre la referme. */
    boolean click(double mx, double my) {
        if (!open) return isOpen();
        for (Hit hit : hits) {
            if (in((float) mx, (float) my, hit.x(), hit.y(), hit.w(), hit.h())) {
                Sfx.click(1f);
                hit.action().run();
                return true;
            }
        }
        if (!in((float) mx, (float) my, px, py, pw, ph)) close();
        else menuFor = null;
        return true;
    }

    void key(int key) {
        if (!open || key != GLFW.GLFW_KEY_ESCAPE) return;
        if (menuFor != null) menuFor = null;
        else if (loginView) back();
        else close();
    }
}
