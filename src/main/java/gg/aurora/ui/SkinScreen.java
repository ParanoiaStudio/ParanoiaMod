package gg.aurora.ui;

import gg.aurora.Config;
import gg.aurora.PlayerPages;
import gg.aurora.Settings;
import gg.aurora.Skins;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.entity.player.PlayerSkin;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Skins, à la manière d'Essential : à gauche les skins en pied (favoris, bibliothèque, historique Mojang), un clic
 * les porte ; à droite le skin porté en grand (glisser pour tourner, flèches pour passer au suivant) et son modèle.
 * « + Add Skin » importe un fichier, le skin d'un pseudo ou une image copiée. Les autres joueurs du mod le voient.
 */
public class SkinScreen extends SubScreen {
    private static final float HH = 22, GAP = 6, NAME_H = 13;
    private static final int FAV_COLOR = 0xFF7AB6;

    /** Zone cliquable construite au rendu ; les dernières ajoutées (boutons sur les cartes) passent devant. */
    private record Hit(float x, float y, float w, float h, Runnable action) {}

    private final List<Hit> hits = new ArrayList<>();
    private final Map<String, SkinPreview> cards = new HashMap<>();
    private final Map<String, Spring> hovers = new HashMap<>();
    private final SkinPreview big = new SkinPreview();
    private final RowPanel addPanel;
    private String username = "";
    private boolean addOpen;
    private final Spring addAnim = Motion.slide(0);
    private float scroll, scrollTarget, contentH;
    private float yaw = 25, yawVel;
    private boolean turning;
    private double lastDragX;
    private PlayerSkin account;
    /** Skin dont la poubelle a été cliquée une fois : un second clic dans les 3 s le supprime. */
    private String confirmDelete;
    private long confirmAt;
    // géométrie (calculée au rendu, réutilisée pour les clics)
    private float gx, gy, gw, gh, prevX, prevY, prevW, prevH, addX, addY, addW;

    public SkinScreen(Screen parent) {
        super(parent, "Skins");
        Skins.scan();
        PlayerPages.reportSkin();
        PlayerPages.refresh("me");
        addPanel = new RowPanel(() -> dt, new RowPanel.Callbacks() {
            public void pointer() {
                pointer = true;
            }

            public void sound(float pitch) {
                click(pitch);
            }

            public void changed() {
                Config.save();
            }
        });
        addPanel.setRows(List.of(
                new Rows.TextField("Username", "Minecraft name", 16, () -> username, v -> username = v.replaceAll("[^A-Za-z0-9_]", "")),
                new Rows.Button("Copy this player's skin", null, Icons.DOWNLOAD, () -> {
                    Skins.importPlayer(username);
                    addOpen = false;
                }),
                new Rows.Button("Import a PNG file", "64x64 or 64x32", Icons.FOLDER, () -> {
                    Skins.importDialog();
                    addOpen = false;
                }),
                new Rows.Button("Paste an image", "Ctrl+V works anywhere here", Icons.COPY, () -> {
                    Skins.importClipboard();
                    addOpen = false;
                })));
    }

    @Override
    protected float maxW() {
        return 600;
    }

    @Override
    protected float maxH() {
        return 340;
    }

    /** Skin du compte Mojang (sans le skin Paranoia). */
    private PlayerSkin account() {
        if (account == null) account = minecraft.getSkinManager().createLookup(minecraft.getGameProfile(), false).get();
        return account;
    }

    /** Ce que je porte en ce moment, tel que les autres joueurs du mod le voient. */
    private PlayerSkin wearing() {
        if (minecraft.player != null) return minecraft.player.getSkin();
        return Skins.mine(account());
    }

    /** Ordre des flèches : skin Mojang puis la bibliothèque. */
    private List<String> order() {
        List<String> o = new ArrayList<>();
        o.add("");
        o.addAll(Skins.library());
        return o;
    }

    private void wear(String name) {
        click(1.15f);
        if (name.isEmpty()) Skins.reset();
        else Skins.select(name);
    }

    private void step(int d) {
        List<String> o = order();
        int i = Math.max(0, o.indexOf(Settings.skin));
        wear(o.get(Math.floorMod(i + d, o.size())));
    }

    private float hv(String key, boolean on) {
        Spring s = hovers.computeIfAbsent(key, k -> Motion.hover(0));
        s.update(dt, on ? 1 : 0);
        return Draw.clamp01(s.value);
    }

    @Override
    protected void renderPage(GuiGraphics g, int mx, int my, float a) {
        hits.clear();
        float top = wy + 30, bottom = wy + wh - 8;
        float rw = Math.min(200, ww * 0.34f), rx = wx + ww - 8 - rw;
        float lx = wx + 8, lw = rx - GAP - lx;
        boolean overPopup = addOpen && inside(mx, my, addX, addY, addW, 136);
        int gmx = overPopup ? -1000 : mx, gmy = overPopup ? -1000 : my;

        grid(g, lx, top, lw, bottom - top, gmx, gmy, a);
        Draw.rect(g, rx - GAP / 2f, top, 0.8f, bottom - top, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        preview(g, rx, top, rw, bottom - top, gmx, gmy, a);

        // menu « + Add Skin », par-dessus la grille
        float open = addAnim.update(dt, addOpen ? 1 : 0);
        if (open > 0.01f) {
            float pa = a * Draw.clamp01(open), ph = 136 * Draw.clamp01(open);
            Draw.glow(g, addX, addY, addW, ph, 8, Draw.withAlpha(0x000000, 0.5f * pa));
            Draw.rect(g, addX, addY, addW, ph, Draw.withAlpha(Theme.PANEL, pa));
            Draw.ring(g, addX, addY, addW, ph, 4, Draw.withAlpha(0xFFFFFF, 0.12f * pa));
            g.enableScissor((int) addX, (int) addY, (int) (addX + addW), (int) (addY + ph));
            addPanel.render(g, addX, addY, addW, 136, mx, my, pa);
            g.disableScissor();
        }
    }

    // ===================================================================== grille

    private void grid(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a) {
        List<String> fav = Skins.favorites(), lib = Skins.library();
        PlayerPages.Page page = PlayerPages.get("me");
        List<PlayerPages.Skin> history = new ArrayList<>(page == null ? List.of() : page.skins());
        history.sort(Comparator.comparingLong(PlayerPages.Skin::seen).reversed());

        // en-tête : titre et nombre, « + Add Skin » à droite
        Draw.text(g, "Skins", x + 8, y + 7.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "[" + lib.size() + "]", x + 8 + Draw.width("Skins", 1f) + 5, y + 8.8f, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        Draw.rect(g, x, y + HH, w, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        float bh = 14, bw = Draw.width("+ Add Skin", 0.8f) + 14, bx = x + w - 4 - bw, by = y + 4;
        boolean bhv = inside(mx, my, bx, by, bw, bh);
        float be = hv("add", bhv || addOpen);
        pointer |= bhv;
        Draw.rrect(g, bx, by, bw, bh, bh / 2, Draw.withAlpha(Draw.lerpColor(0xFFFFFF, 0xDADADA, be), a));
        Draw.centered(g, "+ Add Skin", bx + bw / 2, by + 3.8f, 0.8f, Draw.withAlpha(0x000000, a));
        hits.add(new Hit(bx, by, bw, bh, () -> {
            click(1.05f);
            addOpen = !addOpen;
        }));
        addW = Math.min(200, w - 8);
        addX = bx + bw - addW;
        addY = by + bh + 4;

        // grille défilante
        gx = x;
        gy = y + HH + 4;
        gw = w;
        gh = y + h - gy;
        scroll += (scrollTarget - scroll) * Math.min(1, dt * 14);
        int cols = Math.max(3, (int) ((gw - 8 + GAP) / (62 + GAP)));
        float cw = (gw - 8 - (cols - 1) * GAP) / cols, ch = cw * 1.32f, rowStep = ch + NAME_H + GAP;
        g.enableScissor((int) gx, (int) gy, (int) (gx + gw), (int) (gy + gh));
        float cy = gy + 4 - scroll;

        if (!fav.isEmpty()) {
            cy = section(g, "Favorites", cy, a);
            for (int i = 0; i < fav.size(); i++) {
                String n = fav.get(i);
                float cx = gx + 4 + (i % cols) * (cw + GAP), yy = cy + (i / cols) * rowStep;
                card(g, "f:" + n, n, Skins.of(n), n, null, cx, yy, cw, ch, mx, my, a);
            }
            cy += ((fav.size() + cols - 1) / cols) * rowStep + 4;
        }

        cy = section(g, "Library", cy, a);
        int n = lib.size() + 1;
        for (int i = 0; i < n; i++) {
            float cx = gx + 4 + (i % cols) * (cw + GAP), yy = cy + (i / cols) * rowStep;
            if (i == 0) card(g, "lib:", "Mojang skin", account(), "", null, cx, yy, cw, ch, mx, my, a);
            else card(g, "lib:" + lib.get(i - 1), lib.get(i - 1), Skins.of(lib.get(i - 1)), lib.get(i - 1), null, cx, yy, cw, ch, mx, my, a);
        }
        cy += ((n + cols - 1) / cols) * rowStep + 4;

        cy = section(g, "Mojang history", cy, a);
        if (page == null || history.isEmpty()) {
            String msg = page == null ? "Loading…" : page.error() != null ? page.error() : "Your Mojang skins show up here once you change them";
            Draw.centered(g, msg, gx + gw / 2, cy + 4, 0.78f, Draw.withAlpha(Theme.TEXT_DIM, a));
            cy += 20;
        } else {
            for (int i = 0; i < history.size(); i++) {
                PlayerPages.Skin s = history.get(i);
                float cx = gx + 4 + (i % cols) * (cw + GAP), yy = cy + (i / cols) * rowStep;
                card(g, "h:" + s.url(), date(s.seen()), PlayerPages.skinOf(s), null, s, cx, yy, cw, ch, mx, my, a);
            }
            cy += ((history.size() + cols - 1) / cols) * rowStep;
        }
        g.disableScissor();

        contentH = cy + scroll - (gy + 4);
        scrollTarget = Math.max(0, Math.min(scrollTarget, contentH - gh + 8));
        if (contentH > gh) {
            // barre de défilement fine
            float th = Math.max(16, gh * gh / contentH), ty = gy + (gh - th) * (scroll / Math.max(1, contentH - gh + 8));
            Draw.rect(g, gx + gw - 2, ty, 2, th, Draw.withAlpha(0xFFFFFF, 0.18f * a));
        }
    }

    private static String date(long ms) {
        return ms <= 0 ? "Old skin" : java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)
                .format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()));
    }

    /** Titre de section centré entre deux filets. Renvoie le haut de la première ligne de cartes. */
    private float section(GuiGraphics g, String title, float y, float a) {
        float tw = Draw.width(title, 0.85f), cx = gx + gw / 2;
        Draw.rect(g, gx + 8, y + 4.5f, cx - tw / 2 - 8 - (gx + 8), 0.8f, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        Draw.rect(g, cx + tw / 2 + 8, y + 4.5f, gx + gw - 8 - (cx + tw / 2 + 8), 0.8f, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        Draw.centered(g, title, cx, y + 1, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
        return y + 16;
    }

    /**
     * Carte d'un skin en pied. name : skin de la bibliothèque ("" = skin Mojang), null pour un skin de l'historique
     * (hist). Un clic le porte ; au survol, cœur (favori) et poubelle pour la bibliothèque.
     */
    private void card(GuiGraphics g, String key, String label, PlayerSkin skin, String name, PlayerPages.Skin hist,
                      float x, float y, float w, float h, int mx, int my, float a) {
        if (y + h + NAME_H < gy || y > gy + gh) return; // hors de la vue
        boolean inView = my >= gy && my < gy + gh;
        boolean over = inView && inside(mx, my, x, y, w, h + NAME_H);
        float e = hv(key, over);
        boolean worn = name != null && name.equals(Settings.skin);
        pointer |= over && !worn;
        Draw.rect(g, x, y, w, h, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, Math.max(e, worn ? 1 : 0)), a));
        // socle en dégradé sous les pieds, comme une vitrine
        Draw.rect(g, x, y + h - 3, w, 3, Draw.withAlpha(0xFFFFFF, (worn ? 0.55f : 0.1f + 0.2f * e) * a));
        if (skin != null && a > 0.6f) {
            SkinPreview p = cards.computeIfAbsent(key, k -> new SkinPreview());
            p.draw(g, skin, 20 + 25 * e, 0, time() * 20, x + 2, y + 3 - 2 * e, x + w - 2, y + h - 4 - 2 * e);
        } else if (skin == null) {
            float ang = (System.currentTimeMillis() % 1000) / 1000f * 6.283f;
            for (int d = 0; d < 8; d++) {
                float aa = ang + d * 0.785f;
                Draw.rect(g, x + w / 2 + (float) Math.cos(aa) * 7 - 1, y + h / 2 + (float) Math.sin(aa) * 7 - 1, 2, 2,
                        Draw.withAlpha(0xFFFFFF, a * (0.15f + 0.85f * d / 8f)));
            }
        }
        if (worn) {
            Draw.rect(g, x, y, w, 1, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            Draw.rect(g, x, y + h - 1, w, 1, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            Draw.rect(g, x, y + 1, 1, h - 2, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            Draw.rect(g, x + w - 1, y + 1, 1, h - 2, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            // pastille « porté » en haut à gauche
            Draw.rect(g, x + 3, y + 3, 11, 11, Draw.withAlpha(Theme.accent(), a));
            Draw.icon(g, Icons.ARMOR, x + 8.5f, y + 8.5f, 7, Draw.withAlpha(0xFFFFFF, a));
        }
        String lab = label;
        float ns = 0.78f;
        if (Draw.width(lab, ns) > w) {
            while (lab.length() > 1 && Draw.width(lab + "…", ns) > w) lab = lab.substring(0, lab.length() - 1);
            lab += "…";
        }
        Draw.text(g, lab, x, y + h + 3.5f, ns, Draw.withAlpha(worn ? Theme.TEXT : Theme.TEXT_DIM, a));

        if (inView) {
            float cx = Math.max(x, gx), cy = Math.max(y, gy), cb = Math.min(y + h + NAME_H, gy + gh);
            hits.add(new Hit(cx, cy, w, cb - cy, () -> {
                if (hist != null) {
                    click(1.15f);
                    Skins.importHistory(hist.url(), "slim".equals(hist.model()));
                } else if (!worn) {
                    wear(name);
                }
            }));
        }
        // cœur (favori) et poubelle : bibliothèque seulement, hors skin Mojang
        if (name == null || name.isEmpty()) return;
        boolean fav = Skins.favorite(name);
        boolean armed = name.equals(confirmDelete) && System.currentTimeMillis() - confirmAt < 3000;
        float s = 12;
        if (fav || e > 0.02f) {
            float hx = x + w - s - 2, hy = y + 2;
            boolean hh = inView && inside(mx, my, hx, hy, s, s);
            pointer |= hh;
            Draw.icon(g, fav ? Icons.HEART_FILL : Icons.HEART, hx + s / 2, hy + s / 2, 8,
                    Draw.withAlpha(fav || hh ? FAV_COLOR : 0xFFFFFF, (fav ? 1 : e) * a));
            if (inView) hits.add(new Hit(hx, hy, s, s, () -> {
                click(fav ? 0.9f : 1.25f);
                Skins.toggleFavorite(name);
            }));
        }
        if (e > 0.02f || armed) {
            float tx = x + w - s - 2, ty = y + h - s - 5;
            boolean th = inView && inside(mx, my, tx, ty, s, s);
            pointer |= th;
            Draw.rrect(g, tx, ty, s, s, s / 2, Draw.withAlpha(armed ? 0xE5252A : th ? 0x3A3D45 : 0x1C1E23, (armed ? 0.95f : 0.85f * e) * a));
            Draw.icon(g, Icons.TRASH, tx + s / 2, ty + s / 2, 7, Draw.withAlpha(0xFFFFFF, (armed ? 1 : e) * a));
            if (armed) {
                String tip = "Click again to delete";
                float tw = Draw.width(tip, 0.7f) + 8;
                Draw.rect(g, x + w / 2 - tw / 2, y + h / 2 - 6, tw, 12, Draw.withAlpha(0x0A0A0A, 0.95f * a));
                Draw.centered(g, tip, x + w / 2, y + h / 2 - 3, 0.7f, Draw.withAlpha(Theme.TEXT, a));
            }
            if (inView) hits.add(new Hit(tx, ty, s, s, () -> {
                if (armed) {
                    confirmDelete = null;
                    click(0.8f);
                    Skins.delete(name);
                } else {
                    confirmDelete = name;
                    confirmAt = System.currentTimeMillis();
                    click(1f);
                }
            }));
        }
    }

    // ===================================================================== aperçu

    private void preview(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a) {
        // en-tête : < nom >
        float bh = 14, hy = y + 4;
        String name = Settings.skin.isEmpty() ? "Mojang skin" : Settings.skin;
        for (int d = -1; d <= 1; d += 2) {
            float ax = d < 0 ? x + 4 : x + w - 4 - bh;
            boolean ah = inside(mx, my, ax, hy, bh, bh);
            float e = hv("arrow" + d, ah);
            pointer |= ah;
            Draw.rect(g, ax, hy, bh, bh, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e), a));
            Draw.centered(g, d < 0 ? "‹" : "›", ax + bh / 2, hy + 2.5f, 1f, Draw.withAlpha(ah ? Theme.TEXT : Theme.TEXT_DIM, a));
            int dir = d;
            hits.add(new Hit(ax, hy, bh, bh, () -> step(dir)));
        }
        float ns = Math.min(1f, (w - 2 * bh - 20) / Math.max(1, Draw.width(name, 1f)));
        Draw.centered(g, name, x + w / 2, y + 11 - 4 * ns, ns, Draw.withAlpha(Theme.TEXT, a));
        Draw.rect(g, x, y + HH, w, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));

        // le skin porté, en grand
        boolean paranoia = !Settings.skin.isEmpty();
        float foot = paranoia ? 44 : 22;
        prevX = x;
        prevY = y + HH + 4;
        prevW = w;
        prevH = y + h - foot - prevY;
        if (!turning) {
            yawVel += (14 - yawVel) * Math.min(1, dt * 2);
            yaw += yawVel * dt;
        }
        if (a > 0.6f) big.draw(g, wearing(), yaw, 0, time() * 20, prevX + 8, prevY + 4, prevX + prevW - 8, prevY + prevH);
        if (inside(mx, my, prevX, prevY, prevW, prevH)) pointer = true;

        // modèle Classic / Slim (skins Paranoia seulement : le skin Mojang garde celui du compte)
        float fy = y + h - foot + 4;
        if (paranoia) {
            String[] opts = {"Classic", "Slim"};
            float sw = (w - 16) / 2, sx = x + 8;
            Draw.rect(g, sx, fy, w - 16, 16, Draw.withAlpha(Theme.ROW, a));
            for (int i = 0; i < 2; i++) {
                boolean on = (i == 1) == Settings.skinSlim;
                boolean oh = inside(mx, my, sx + i * sw, fy, sw, 16);
                pointer |= oh && !on;
                if (on) Draw.rect(g, sx + i * sw + 1, fy + 1, sw - 2, 14, Draw.withAlpha(0xFFFFFF, 0.9f * a));
                Draw.centered(g, opts[i], sx + i * sw + sw / 2, fy + 4.5f, 0.8f,
                        Draw.withAlpha(on ? 0x000000 : oh ? Theme.TEXT : Theme.TEXT_DIM, a));
                boolean slim = i == 1;
                hits.add(new Hit(sx + i * sw, fy, sw, 16, () -> {
                    if (slim != Settings.skinSlim) {
                        click(1.05f);
                        Skins.setSlim(slim);
                    }
                }));
            }
            fy += 22;
        }
        String sub = !paranoia ? "Your account skin, seen by everyone"
                : Settings.skinMojang && Skins.onAccount() ? "On your Minecraft account: seen by everyone"
                : Settings.skinMojang ? (minecraft.getConnection() != null && !minecraft.isLocalServer()
                        ? "Everyone sees it after you leave this server" : "Sending to your Minecraft account…")
                : Settings.shareSkin ? "Seen by players with the mod" : "Sharing is off (Settings › Social)";
        Draw.centered(g, sub, x + w / 2, fy + 2, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
    }

    // ===================================================================== entrées

    @Override
    protected boolean clickPage(double mx, double my) {
        // menu ouvert : un clic ailleurs le referme seulement (comme une liste déroulante)
        if (addOpen) {
            if (inside(mx, my, addX, addY, addW, 136)) addPanel.click(mx, my);
            else addOpen = false;
            return true;
        }
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (inside(mx, my, h.x(), h.y(), h.w(), h.h())) {
                h.action().run();
                return true;
            }
        }
        if (inside(mx, my, prevX, prevY, prevW, prevH)) {
            turning = true;
            lastDragX = mx;
            yawVel = 0;
            return true;
        }
        return false;
    }

    @Override
    protected boolean onDragged(MouseButtonEvent event, double dx, double dy) {
        if (turning) {
            yaw += (float) (event.x() - lastDragX) * 1.2f;
            lastDragX = event.x();
            return true;
        }
        return addPanel.drag(event.x(), event.y()) || super.onDragged(event, dx, dy);
    }

    @Override
    protected boolean onReleased(MouseButtonEvent event) {
        turning = false;
        if (addPanel.release()) Config.save();
        return super.onReleased(event);
    }

    @Override
    protected boolean onScrolled(double mx, double my, double sx, double sy) {
        if (addOpen && inside(mx, my, addX, addY, addW, 136)) {
            addPanel.scroll(mx, my, sy);
            return true;
        }
        if (inside(mx, my, gx, gy, gw, gh)) scrollTarget = Math.max(0, scrollTarget - (float) sy * 30);
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (addOpen && event.isAllowedChatCharacter() && addPanel.charTyped(event.codepointAsString())) return true;
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        boolean typing = addOpen && addPanel.focused() != null;
        if (typing && event.key() == GLFW.GLFW_KEY_ENTER && !username.isBlank()) {
            Skins.importPlayer(username);
            addOpen = false;
            return true;
        }
        if (typing && addPanel.keyPressed(event.key(), event.modifiers())) return true;
        if (addOpen && event.key() == GLFW.GLFW_KEY_ESCAPE) {
            addOpen = false;
            return true;
        }
        if (!typing && event.key() == GLFW.GLFW_KEY_V && (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0) {
            Skins.importClipboard();
            return true;
        }
        if (!typing && (event.key() == GLFW.GLFW_KEY_LEFT || event.key() == GLFW.GLFW_KEY_RIGHT)) {
            step(event.key() == GLFW.GLFW_KEY_LEFT ? -1 : 1);
            return true;
        }
        return super.keyPressed(event);
    }
}
