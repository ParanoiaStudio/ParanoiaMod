package gg.aurora.ui;

import gg.aurora.PlayerPages;
import gg.aurora.Settings;
import gg.aurora.SkinLookup;
import gg.aurora.Skins;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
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
 * Skins, à la manière d'Essential : à gauche les skins en pied (favoris, bibliothèque, historique), un clic les
 * porte sans les déplacer ; à droite le skin porté en grand (glisser pour tourner, flèches pour passer au suivant) et
 * son modèle. « + Add Skin » ouvre une fenêtre par-dessus la page : pseudo avec aperçu de la tête, historique complet
 * de ses skins (laby.net), fichier PNG ou image copiée. Le crayon d'une carte renomme le skin.
 */
public class SkinScreen extends SubScreen {
    private static final float HH = 22, GAP = 6, NAME_H = 13;
    private static final int FAV_COLOR = 0xFF7AB6, ERROR_COLOR = 0xFF7A7A;
    /** Fenêtre ouverte par-dessus la page. */
    private static final int NONE = 0, ADD = 1, RENAME = 2;

    /** Zone cliquable construite au rendu ; les dernières ajoutées (boutons sur les cartes) passent devant. */
    private record Hit(float x, float y, float w, float h, Runnable action) {}

    private final List<Hit> hits = new ArrayList<>(), modalHits = new ArrayList<>();
    private final Map<String, SkinPreview> cards = new HashMap<>();
    private final Map<String, Spring> hovers = new HashMap<>();
    private final SkinPreview big = new SkinPreview();
    private float scroll, scrollTarget, contentH;
    private float yaw = 25, yawVel;
    private boolean turning;
    private double lastDragX;
    private PlayerSkin account;
    /** Skin dont la poubelle a été cliquée une fois : un second clic dans les 3 s le supprime. */
    private String confirmDelete;
    private long confirmAt;
    // géométrie (calculée au rendu, réutilisée pour les clics)
    private float gx, gy, gw, gh, prevX, prevY, prevW, prevH;

    // fenêtre par-dessus la page
    private int modal, shownModal;
    private final Spring modalAnim = Motion.panel(0);
    private float mX, mY, mW, mH;
    private final RowPanel userPanel, renamePanel;
    private final Rows.TextField userField, renameField;
    /** Pseudo tapé ; la recherche part quand il ne bouge plus depuis 400 ms (lookedUp). */
    private String username = "", lookedUp = "";
    private long typedAt;
    private boolean historyOpen;
    private float hScroll, hScrollTarget, hContentH, hx, hy, hw, hh;
    /** Skin en cours de renommage, et le nom tapé. */
    private String renaming, renameTo = "";

    public SkinScreen(Screen parent) {
        super(parent, "Skins");
        Skins.scan();
        PlayerPages.reportSkin();
        PlayerPages.refresh("me");
        userPanel = panel();
        userField = new Rows.TextField("Username", "Minecraft name", 16, () -> username, v -> {
            String n = v.replaceAll("[^A-Za-z0-9_]", "");
            if (!n.equals(username)) {
                username = n;
                typedAt = System.currentTimeMillis();
                historyOpen = false;
                hScroll = hScrollTarget = 0;
            }
        });
        userPanel.setRows(List.of(userField));
        renamePanel = panel();
        renameField = new Rows.TextField("Name", "Skin name", 32, () -> renameTo, v -> renameTo = v);
        renamePanel.setRows(List.of(renameField));
    }

    private RowPanel panel() {
        return new RowPanel(() -> dt, new RowPanel.Callbacks() {
            public void pointer() {
                pointer = true;
            }

            public void sound(float pitch) {
                click(pitch);
            }

            public void changed() {
            }
        });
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
        // fenêtre ouverte : la page dessous ne réagit plus à la souris
        int gmx = modal != NONE ? -1000 : mx, gmy = modal != NONE ? -1000 : my;

        grid(g, lx, top, lw, bottom - top, gmx, gmy, a);
        Draw.rect(g, rx - GAP / 2f, top, 0.8f, bottom - top, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        preview(g, rx, top, rw, bottom - top, gmx, gmy, a);

        float open = Draw.clamp01(modalAnim.update(dt, modal != NONE ? 1 : 0));
        if (open > 0.01f) modal(g, mx, my, a * open, open);
        else modalHits.clear();
    }

    // ===================================================================== grille

    private void grid(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a) {
        List<String> fav = Skins.favorites(), lib = Skins.library();

        // en-tête : titre et nombre, « + Add Skin » à droite
        Draw.text(g, "Skins", x + 8, y + 7.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "[" + lib.size() + "]", x + 8 + Draw.width("Skins", 1f) + 5, y + 8.8f, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        Draw.rect(g, x, y + HH, w, 0.8f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        float bh = 14, bw = Draw.width("+ Add Skin", 0.8f) + 14, bx = x + w - 4 - bw, by = y + 4;
        boolean bhv = inside(mx, my, bx, by, bw, bh);
        float be = hv("add", bhv || modal == ADD);
        pointer |= bhv;
        Draw.rrect(g, bx, by, bw, bh, bh / 2, Draw.withAlpha(Draw.lerpColor(0xFFFFFF, 0xDADADA, be), a));
        Draw.centered(g, "+ Add Skin", bx + bw / 2, by + 3.8f, 0.8f, Draw.withAlpha(0x000000, a));
        hits.add(new Hit(bx, by, bw, bh, this::openAdd));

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
                card(g, "f:" + n, Skins.label(n), Skins.of(n), true, n, null, cx, yy, cw, ch, mx, my, a);
            }
            cy += ((fav.size() + cols - 1) / cols) * rowStep + 4;
        }

        cy = section(g, "Library", cy, a);
        int n = lib.size() + 1;
        for (int i = 0; i < n; i++) {
            float cx = gx + 4 + (i % cols) * (cw + GAP), yy = cy + (i / cols) * rowStep;
            if (i == 0) card(g, "lib:", "Mojang skin", account(), true, "", null, cx, yy, cw, ch, mx, my, a);
            else {
                String s = lib.get(i - 1);
                card(g, "lib:" + s, Skins.label(s), Skins.of(s), true, s, null, cx, yy, cw, ch, mx, my, a);
            }
        }
        cy += ((n + cols - 1) / cols) * rowStep + 4;

        cy = section(g, "Skin history", cy, a);
        cy = myHistory(g, cols, cw, ch, rowStep, cy, mx, my, a);
        g.disableScissor();

        contentH = cy + scroll - (gy + 4);
        scrollTarget = Math.max(0, Math.min(scrollTarget, contentH - gh + 8));
        if (contentH > gh) {
            // barre de défilement fine
            float th = Math.max(16, gh * gh / contentH), ty = gy + (gh - th) * (scroll / Math.max(1, contentH - gh + 8));
            Draw.rect(g, gx + gw - 2, ty, 2, th, Draw.withAlpha(0xFFFFFF, 0.18f * a));
        }
    }

    /**
     * Mon historique de skins : celui de laby.net (tous les skins vus sur le compte), sinon celui que le serveur
     * Paranoia a noté depuis l'installation du mod. Renvoie le bas de la section.
     */
    private float myHistory(GuiGraphics g, int cols, float cw, float ch, float rowStep, float cy, int mx, int my, float a) {
        String me = minecraft.getUser().getName();
        SkinLookup.History lab = SkinLookup.history(minecraft.getUser().getProfileId().toString().replace("-", ""));
        if (lab != null && lab.state == SkinLookup.State.FOUND && !lab.skins.isEmpty()) {
            List<SkinLookup.Past> list = lab.skins;
            for (int i = 0; i < list.size(); i++) {
                SkinLookup.Past s = list.get(i);
                float cx = gx + 4 + (i % cols) * (cw + GAP), yy = cy + (i / cols) * rowStep;
                if (yy + ch + NAME_H < gy || yy > gy + gh) continue; // hors de la vue : pas de téléchargement
                card(g, "lh:" + s.hash(), s.active() ? "Current" : date(s.first()), s.tex().skin(), !s.tex().failed(), null,
                        () -> pick(me, s), cx, yy, cw, ch, mx, my, a);
            }
            return cy + ((list.size() + cols - 1) / cols) * rowStep;
        }
        PlayerPages.Page page = PlayerPages.get("me");
        List<PlayerPages.Skin> history = new ArrayList<>(page == null ? List.of() : page.skins());
        history.sort(Comparator.comparingLong(PlayerPages.Skin::seen).reversed());
        boolean labLoading = lab != null && lab.state == SkinLookup.State.LOADING;
        if (history.isEmpty()) {
            String msg = labLoading || page == null ? "Loading…" : page.error() != null ? page.error()
                    : "Your Mojang skins show up here once you change them";
            Draw.centered(g, msg, gx + gw / 2, cy + 4, 0.78f, Draw.withAlpha(Theme.TEXT_DIM, a));
            return cy + 20;
        }
        for (int i = 0; i < history.size(); i++) {
            PlayerPages.Skin s = history.get(i);
            float cx = gx + 4 + (i % cols) * (cw + GAP), yy = cy + (i / cols) * rowStep;
            card(g, "h:" + s.url(), date(s.seen()), PlayerPages.skinOf(s), true, null, () -> {
                click(1.15f);
                Skins.importHistory(s.url(), "slim".equals(s.model()));
            }, cx, yy, cw, ch, mx, my, a);
        }
        return cy + ((history.size() + cols - 1) / cols) * rowStep;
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

    /** Huit points qui tournent : ça charge. */
    private static void spinner(GuiGraphics g, float cx, float cy, float r, float a) {
        float ang = (System.currentTimeMillis() % 1000) / 1000f * 6.283f;
        for (int d = 0; d < 8; d++) {
            float aa = ang + d * 0.785f;
            Draw.rect(g, cx + (float) Math.cos(aa) * r - 1, cy + (float) Math.sin(aa) * r - 1, 2, 2,
                    Draw.withAlpha(0xFFFFFF, a * (0.15f + 0.85f * d / 8f)));
        }
    }

    /** Coupe un texte trop long avec « … ». */
    private static String fit(String s, float w, float scale) {
        if (Draw.width(s, scale) <= w) return s;
        while (s.length() > 1 && Draw.width(s + "…", scale) > w) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    /**
     * Carte d'un skin en pied. name : skin de la bibliothèque ("" = skin Mojang), null pour un skin de l'historique
     * (pick : ce que fait le clic). loading : la texture arrive (sinon, sans texture, le skin est indisponible).
     * Un clic le porte ; au survol, cœur (favori), crayon (renommer) et poubelle pour la bibliothèque.
     */
    private void card(GuiGraphics g, String key, String label, PlayerSkin skin, boolean loading, String name, Runnable pick,
                      float x, float y, float w, float h, int mx, int my, float a) {
        if (y + h + NAME_H < gy || y > gy + gh) return; // hors de la vue
        boolean inView = my >= gy && my < gy + gh;
        boolean over = inView && inside(mx, my, x, y, w, h + NAME_H);
        float e = hv(key, over);
        boolean worn = name != null && name.equals(Settings.skin);
        boolean usable = skin != null || name != null;
        pointer |= over && !worn && usable;
        Draw.rect(g, x, y, w, h, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, Math.max(e, worn ? 1 : 0)), a));
        // socle en dégradé sous les pieds, comme une vitrine
        Draw.rect(g, x, y + h - 3, w, 3, Draw.withAlpha(0xFFFFFF, (worn ? 0.55f : 0.1f + 0.2f * e) * a));
        if (skin != null && a > 0.6f) {
            SkinPreview p = cards.computeIfAbsent(key, k -> new SkinPreview());
            p.draw(g, skin, 20 + 25 * e, 0, time() * 20, x + 2, y + 3 - 2 * e, x + w - 2, y + h - 4 - 2 * e);
        } else if (skin == null && loading) {
            spinner(g, x + w / 2, y + h / 2, 7, a);
        } else if (skin == null) {
            Draw.centered(g, "Unavailable", x + w / 2, y + h / 2 - 3, 0.7f, Draw.withAlpha(Theme.TEXT_MUTED, a));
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
        Draw.text(g, fit(label, w, 0.78f), x, y + h + 3.5f, 0.78f, Draw.withAlpha(worn ? Theme.TEXT : Theme.TEXT_DIM, a));

        if (inView) {
            float cx = Math.max(x, gx), cy = Math.max(y, gy), cb = Math.min(y + h + NAME_H, gy + gh);
            hits.add(new Hit(cx, cy, w, cb - cy, () -> {
                if (pick != null) {
                    if (skin != null) pick.run();
                } else if (!worn) {
                    wear(name);
                }
            }));
        }
        // cœur (favori), crayon et poubelle : bibliothèque seulement, hors skin Mojang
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
        if (e > 0.02f) {
            float px = x + 2, py = y + h - s - 5;
            boolean ph = inView && inside(mx, my, px, py, s, s);
            pointer |= ph;
            Draw.rrect(g, px, py, s, s, s / 2, Draw.withAlpha(ph ? 0x3A3D45 : 0x1C1E23, 0.85f * e * a));
            Draw.icon(g, Icons.PENCIL, px + s / 2, py + s / 2, 7, Draw.withAlpha(0xFFFFFF, e * a));
            if (inView) hits.add(new Hit(px, py, s, s, () -> openRename(name)));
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
        String name = Settings.skin.isEmpty() ? "Mojang skin" : Skins.label(Settings.skin);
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

    // ===================================================================== fenêtre par-dessus la page

    private void openAdd() {
        click(1.05f);
        modal = shownModal = ADD;
        typedAt = 0; // le pseudo déjà tapé se recherche tout de suite
        userPanel.focus(userField);
    }

    private void openRename(String name) {
        click(1.05f);
        renaming = name;
        renameTo = Skins.label(name);
        modal = shownModal = RENAME;
        renamePanel.focus(renameField);
    }

    private void closeModal() {
        click(0.9f);
        modal = NONE;
        userPanel.focus(null);
        renamePanel.focus(null);
    }

    private void saveRename() {
        if (renaming != null) Skins.rename(renaming, renameTo);
        renaming = null;
        closeModal();
    }

    /** Ajoute un skin trouvé (actuel ou passé) à la bibliothèque et le porte. */
    private void pick(String player, SkinLookup.Past s) {
        int[] px = s.tex().pixels();
        if (px == null) return; // encore en chargement
        click(1.15f);
        String when = s.active() || s.first() <= 0 ? "" : " · " + java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.ENGLISH)
                .format(java.time.Instant.ofEpochMilli(s.first()).atZone(java.time.ZoneId.systemDefault()));
        Skins.importPixels(player, player + when, px, s.tex().slim);
        modal = NONE;
    }

    private void addCurrent(SkinLookup.Player p) {
        if (p == null || p.state != SkinLookup.State.FOUND || p.current.pixels() == null) return;
        click(1.15f);
        Skins.importPixels(p.name, p.name, p.current.pixels(), p.current.slim);
        modal = NONE;
    }

    /** Joueur recherché pour le pseudo tapé, ou null (rien de tapé, ou la frappe continue). */
    private SkinLookup.Player looked() {
        if (!username.equals(lookedUp) && System.currentTimeMillis() - typedAt > 400) lookedUp = username;
        return username.isEmpty() || !username.equals(lookedUp) ? null : SkinLookup.player(username);
    }

    private void modal(GuiGraphics g, int mx, int my, float a, float open) {
        modalHits.clear();
        // voile sur la page, puis la fenêtre centrée (même dessin que les réglages d'un module)
        Draw.rrect(g, wx, wy, ww, wh, 10, Draw.withAlpha(0x0A0A0A, 0.55f * a));
        boolean add = shownModal == ADD;
        mW = Math.min(add ? 330 : 240, ww - 24);
        mH = add ? Math.min(wh - 16, 300) : 116;
        mX = wx + (ww - mW) / 2;
        mY = wy + (wh - mH) / 2 + (1 - open) * 16;
        Draw.glow(g, mX, mY + 6, mW, mH, 18, Draw.withAlpha(0x000000, 0.6f * a));
        Draw.glass(g, mX, mY, mW, mH, 10, Draw.withAlpha(Theme.PANEL, 0.97f * a), Draw.withAlpha(0xFFFFFF, 0.4f * a));
        Draw.text(g, add ? "Add a skin" : "Rename skin", mX + 12, mY + 11, 1.1f, Draw.withAlpha(Theme.TEXT, a));
        boolean ch = inside(mx, my, mX + mW - 24, mY + 8, 16, 16);
        pointer |= ch;
        Draw.rrect(g, mX + mW - 24, mY + 8, 16, 16, 8, Draw.withAlpha(ch ? Theme.tileHover() : Theme.ROW, a));
        Draw.centered(g, "×", mX + mW - 16, mY + 11.5f, 1.1f, Draw.withAlpha(Theme.TEXT, a));
        modalHits.add(new Hit(mX + mW - 24, mY + 8, 16, 16, this::closeModal));
        Draw.rrect(g, mX + 10, mY + 31, mW - 20, 0.8f, 0.4f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        if (add) addBody(g, mx, my, a, open);
        else renameBody(g, mx, my, a);
    }

    private void renameBody(GuiGraphics g, int mx, int my, float a) {
        renamePanel.render(g, mX + 4, mY + 32, mW - 8, 52, mx, my, a);
        float by = mY + mH - 26, bw = 64;
        ghost(g, mx, my, "Cancel", null, mX + mW - 10 - bw * 2 - 6, by, bw, this::closeModal, a);
        primary(g, mx, my, "Save", mX + mW - 10 - bw, by, bw, true, this::saveRename, a);
    }

    private void addBody(GuiGraphics g, int mx, int my, float a, float open) {
        userPanel.render(g, mX + 4, mY + 32, mW - 8, 52, mx, my, a);
        SkinLookup.Player p = looked();
        boolean known = p != null && (p.state == SkinLookup.State.FOUND || p.state == SkinLookup.State.NO_SKIN);

        // le joueur : tête, nom, état, et l'action principale
        float sx = mX + 10, sy = mY + 86, sw = mW - 20, sh = 40;
        Draw.rrect(g, sx, sy, sw, sh, 6, Draw.withAlpha(Theme.ROW, 0.9f * a));
        float hs = 28, hxx = sx + 6, hyy = sy + 6;
        PlayerSkin head = p != null && p.state == SkinLookup.State.FOUND ? p.current.skin() : null;
        if (head != null) PlayerFaceRenderer.draw(g, head, Math.round(hxx), Math.round(hyy), Math.round(hs));
        else {
            Draw.rrect(g, hxx, hyy, hs, hs, 4, Draw.withAlpha(Theme.ROW_HOVER, a));
            boolean busy = !username.isEmpty() && (p == null || p.state == SkinLookup.State.LOADING
                    || p.state == SkinLookup.State.FOUND && !p.current.failed());
            if (busy) spinner(g, hxx + hs / 2, hyy + hs / 2, 6, a);
        }
        String title, status;
        int statusColor = Theme.TEXT_DIM;
        if (username.isEmpty()) {
            title = "Type a Minecraft username";
            status = "Their head shows up here";
        } else if (p == null || p.state == SkinLookup.State.LOADING) {
            title = username;
            status = "Looking up…";
        } else {
            title = p.name != null ? p.name : username;
            switch (p.state) {
                case NOT_FOUND -> {
                    status = "No player with this name";
                    statusColor = ERROR_COLOR;
                }
                case NO_SKIN -> status = "Uses a default skin";
                case ERROR -> {
                    status = p.error != null ? p.error : "Could not be reached";
                    statusColor = ERROR_COLOR;
                }
                default -> status = p.current.failed() ? "Skin could not be downloaded"
                        : "Current skin · " + (p.current.slim ? "Slim" : "Classic");
            }
        }
        float tx = hxx + hs + 8, bw = 64, tw = sw - (tx - sx) - bw - 14;
        Draw.text(g, fit(title, tw, 1f), tx, sy + 9, 1f, Draw.withAlpha(username.isEmpty() ? Theme.TEXT_DIM : Theme.TEXT, a));
        Draw.text(g, fit(status, tw, 0.75f), tx, sy + 22, 0.75f, Draw.withAlpha(statusColor, a));
        boolean ready = p != null && p.state == SkinLookup.State.FOUND && p.current.pixels() != null;
        SkinLookup.Player fp = p;
        primary(g, mx, my, "Add skin", sx + sw - bw - 6, sy + (sh - 16) / 2, bw, ready, () -> addCurrent(fp), a);

        // historique et lien NameMC
        float ay = sy + sh + 6, aw = (sw - 6) / 2;
        if (known) {
            String name = p.name;
            ghost(g, mx, my, historyOpen ? "Hide skin history" : "Skin history", Icons.CLOCK, sx, ay, aw, () -> {
                click(1.05f);
                historyOpen = !historyOpen;
                hScroll = hScrollTarget = 0;
            }, a);
            ghost(g, mx, my, "Open on NameMC", Icons.GLOBE, sx + aw + 6, ay, aw,
                    () -> {
                        click(1.05f);
                        net.minecraft.util.Util.getPlatform().openUri(SkinLookup.nameMc(name));
                    }, a);
        }

        // zone de l'historique
        hx = sx;
        hy = ay + 22;
        hw = sw;
        hh = mY + mH - 32 - hy;
        if (known && historyOpen) history(g, p, mx, my, a, open);
        else if (known) {
            Draw.centered(g, fit("See every skin " + p.name + " has worn, and add any of them", sw, 0.75f), sx + sw / 2, hy + hh / 2 - 3, 0.75f,
                    Draw.withAlpha(Theme.TEXT_MUTED, a));
        }

        // autres sources, en pied
        float fy = mY + mH - 24;
        Draw.rrect(g, mX + 10, fy - 4, mW - 20, 0.8f, 0.4f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        ghost(g, mx, my, "Import a PNG file", Icons.FOLDER, sx, fy, aw, () -> {
            click(1f);
            Skins.importDialog();
            modal = NONE;
        }, a);
        ghost(g, mx, my, "Paste an image", Icons.COPY, sx + aw + 6, fy, aw, () -> {
            click(1f);
            Skins.importClipboard();
            modal = NONE;
        }, a);
    }

    /** Tous les skins passés du joueur, en vignettes cliquables (le plus récent d'abord). */
    private void history(GuiGraphics g, SkinLookup.Player p, int mx, int my, float a, float open) {
        SkinLookup.History h = SkinLookup.history(p.id);
        String msg = null;
        int color = Theme.TEXT_DIM;
        if (h == null || h.state == SkinLookup.State.LOADING) msg = "Loading skin history…";
        else if (h.state == SkinLookup.State.ERROR) {
            msg = h.error != null ? h.error : "laby.net could not be reached";
            color = ERROR_COLOR;
        } else if (h.state == SkinLookup.State.NOT_FOUND || h.skins.isEmpty()) msg = "No skins on record for " + p.name;
        if (msg != null) {
            if (h == null || h.state == SkinLookup.State.LOADING) spinner(g, hx + hw / 2, hy + hh / 2 - 10, 6, a);
            Draw.centered(g, msg, hx + hw / 2, hy + hh / 2 + 2, 0.75f, Draw.withAlpha(color, a));
            return;
        }
        List<SkinLookup.Past> list = h.skins;
        int cols = Math.max(4, (int) ((hw + GAP) / (52 + GAP)));
        float cw = (hw - (cols - 1) * GAP) / cols, ch = cw * 1.32f, step = ch + 11 + GAP;
        hScroll += (hScrollTarget - hScroll) * Math.min(1, dt * 14);
        hContentH = ((list.size() + cols - 1) / cols) * step - GAP;
        hScrollTarget = Math.max(0, Math.min(hScrollTarget, hContentH - hh));
        boolean inView = my >= hy && my < hy + hh;
        g.enableScissor((int) hx, (int) hy, (int) (hx + hw), (int) (hy + hh));
        for (int i = 0; i < list.size(); i++) {
            SkinLookup.Past s = list.get(i);
            float x = hx + (i % cols) * (cw + GAP), y = hy + (i / cols) * step - hScroll;
            if (y + ch + 11 < hy || y > hy + hh) continue; // hors de la vue : pas de téléchargement
            boolean over = inView && inside(mx, my, x, y, cw, ch + 11);
            float e = hv("mh:" + s.hash(), over);
            PlayerSkin skin = s.tex().skin();
            pointer |= over && skin != null;
            Draw.rect(g, x, y, cw, ch, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e), a));
            Draw.rect(g, x, y + ch - 3, cw, 3, Draw.withAlpha(0xFFFFFF, (0.1f + 0.2f * e) * a));
            if (skin != null && open > 0.9f) {
                cards.computeIfAbsent("mh:" + s.hash(), k -> new SkinPreview())
                        .draw(g, skin, 20 + 25 * e, 0, time() * 20, x + 2, y + 3 - 2 * e, x + cw - 2, y + ch - 4 - 2 * e);
            } else if (skin == null && !s.tex().failed()) spinner(g, x + cw / 2, y + ch / 2, 6, a);
            else if (skin == null) Draw.centered(g, "Unavailable", x + cw / 2, y + ch / 2 - 3, 0.65f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            Draw.text(g, fit(s.active() ? "Current" : date(s.first()), cw, 0.7f), x, y + ch + 3, 0.7f,
                    Draw.withAlpha(over ? Theme.TEXT : Theme.TEXT_DIM, a));
            if (inView && skin != null) {
                float cy = Math.max(y, hy), cb = Math.min(y + ch + 11, hy + hh);
                modalHits.add(new Hit(x, cy, cw, cb - cy, () -> pick(p.name, s)));
            }
        }
        g.disableScissor();
        if (hContentH > hh) {
            float th = Math.max(14, hh * hh / hContentH), ty = hy + (hh - th) * (hScroll / Math.max(1, hContentH - hh));
            Draw.rect(g, hx + hw + 3, ty, 2, th, Draw.withAlpha(0xFFFFFF, 0.18f * a));
        }
    }

    /** Action principale (couleur d'accent) ; grisée tant qu'elle n'est pas possible. */
    private void primary(GuiGraphics g, int mx, int my, String label, float x, float y, float w, boolean enabled, Runnable run, float a) {
        boolean hv = enabled && inside(mx, my, x, y, w, 16);
        pointer |= hv;
        int bg = !enabled ? Theme.ROW_HOVER : hv ? Draw.lerpColor(Theme.accent(), 0xFFFFFF, 0.12f) : Theme.accent();
        Draw.rrect(g, x, y, w, 16, 4, Draw.withAlpha(bg, a));
        Draw.centered(g, label, x + w / 2, y + 4.4f, 0.8f, Draw.withAlpha(enabled ? Theme.onAccent() : Theme.TEXT_MUTED, a));
        if (enabled) modalHits.add(new Hit(x, y, w, 16, run));
    }

    /** Action secondaire : fond de ligne, icône facultative. */
    private void ghost(GuiGraphics g, int mx, int my, String label, String icon, float x, float y, float w, Runnable run, float a) {
        boolean hv = inside(mx, my, x, y, w, 16);
        pointer |= hv;
        Draw.rrect(g, x, y, w, 16, 4, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, a));
        float lw = Draw.width(label, 0.78f) + (icon != null ? 12 : 0), lx = x + (w - lw) / 2;
        if (icon != null) Draw.icon(g, icon, lx + 4, y + 8, 8, Draw.withAlpha(Theme.TEXT_DIM, a));
        Draw.text(g, label, lx + (icon != null ? 12 : 0), y + 4.4f, 0.78f, Draw.withAlpha(Theme.TEXT, a));
        modalHits.add(new Hit(x, y, w, 16, run));
    }

    // ===================================================================== entrées

    @Override
    public boolean typing() {
        return modal == ADD && userPanel.focused() != null || modal == RENAME && renamePanel.focused() != null;
    }

    @Override
    public boolean consumesEscape() {
        return modal != NONE;
    }

    @Override
    protected boolean clickPage(double mx, double my) {
        // fenêtre ouverte : un clic à côté la referme seulement
        if (modal != NONE) {
            if (!inside(mx, my, mX, mY, mW, mH)) {
                closeModal();
                return true;
            }
            for (int i = modalHits.size() - 1; i >= 0; i--) {
                Hit h = modalHits.get(i);
                if (inside(mx, my, h.x(), h.y(), h.w(), h.h())) {
                    h.action().run();
                    return true;
                }
            }
            (modal == ADD ? userPanel : renamePanel).click(mx, my);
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
        return super.onDragged(event, dx, dy);
    }

    @Override
    protected boolean onReleased(MouseButtonEvent event) {
        turning = false;
        return super.onReleased(event);
    }

    @Override
    protected boolean onScrolled(double mx, double my, double sx, double sy) {
        if (modal != NONE) {
            if (modal == ADD && historyOpen && inside(mx, my, hx, hy, hw, hh)) hScrollTarget = Math.max(0, hScrollTarget - (float) sy * 30);
            return true;
        }
        if (inside(mx, my, gx, gy, gw, gh)) scrollTarget = Math.max(0, scrollTarget - (float) sy * 30);
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (modal != NONE) {
            if (event.isAllowedChatCharacter()) (modal == ADD ? userPanel : renamePanel).charTyped(event.codepointAsString());
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        boolean ctrl = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
        if (modal != NONE) {
            RowPanel panel = modal == ADD ? userPanel : renamePanel;
            if (key == GLFW.GLFW_KEY_ESCAPE) closeModal();
            else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (modal == RENAME) saveRename();
                else addCurrent(looked());
            } else if (panel.focused() != null) panel.keyPressed(key, event.modifiers());
            else if (modal == ADD && key == GLFW.GLFW_KEY_V && ctrl) {
                Skins.importClipboard();
                modal = NONE;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_V && ctrl) {
            Skins.importClipboard();
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT) {
            step(key == GLFW.GLFW_KEY_LEFT ? -1 : 1);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void removed() {
        super.removed();
        SkinLookup.releaseTextures();
    }
}
