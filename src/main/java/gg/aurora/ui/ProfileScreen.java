package gg.aurora.ui;

import static gg.aurora.ui.Draw.fit;
import static gg.aurora.ui.ProfileEditRows.*;
import gg.aurora.Config;
import gg.aurora.PlayerPages;
import gg.aurora.PlayerPages.Anim;
import gg.aurora.PlayerPages.Badge;
import gg.aurora.PlayerPages.Look;
import gg.aurora.PlayerPages.Page;
import gg.aurora.cosmetic.Cosmetics;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.entity.player.PlayerSkin;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Page de joueur : bannière en haut, colonne d'identité (avatar, bulle de statut, pseudo, Discord, amis / vues /
 * likes, bio, liens), colonne de contenu (cases « à la une », onglets Images / Skins / Badges / Stats).
 * Sa propre page s'édite dans un tiroir avec aperçu en direct et se lie à Discord sans passer par les réglages.
 */
public class ProfileScreen extends SubScreen {
    static final float DRAWER_W = 206;
    private static final DateTimeFormatter SINCE = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    private final String key;
    private Page page;
    private final Spring yaw = new Spring(200, 90, 0.9f);
    private final Spring scroll = new Spring(0, 260, 1f);
    private final Spring drawer = Motion.panel(0);
    private float scrollTarget, bodyY, bodyH, skinX, skinY, skinW, skinH;
    private boolean draggingSkin;
    private int pose = -1;
    private PlayerSkin shownSkin;
    private PlayerPages.Skin historySkin;
    private final List<Object[]> hits = new ArrayList<>();
    private final long openedAt = System.currentTimeMillis();
    private String flash, tip;
    private boolean flashError;
    private float flashAt = -10;

    private boolean editing;
    private String bio = "", caption = "", status = "";
    private boolean showDiscord, privateMode;
    private int bgType = 1, bg1 = -1, bg2 = -1, frame = 1, titleIdx, showcase = 15, accent = -1, cardStyle, cardAlpha = 55, radius = 1, nameColor = -1, layout, font;
    /** Onglet : -1 pas encore choisi, 0 images, 1 skins, 2 badges, 3 stats, 4 groupe. */
    private int tab = -1;
    private final Spring lscroll = new Spring(0, 260, 1f);
    private float ltarget, leftEdge, lastPoll;
    private boolean polling;
    /** Apparence affichée à cette image (page ou brouillon d'édition). */
    private Look cur = PlayerPages.defaultLook();

    /** Accent de la page (choisi par le joueur), sinon celui du thème du client. */
    private int acc() {
        return cur != null && cur.accent() >= 0 ? cur.accent() : Theme.accent();
    }
    private final Map<String, String> links = new LinkedHashMap<>();
    private final RowPanel editPanel;
    private final SkinPreview skinPreview = new SkinPreview();

    public ProfileScreen(Screen parent, String userKey) {
        super(parent, "Profile");
        this.key = userKey;
        editPanel = new RowPanel(() -> dt, new RowPanel.Callbacks() {
            public void pointer() {
                pointer = true;
            }

            public void sound(float pitch) {
                click(pitch);
            }

            public void changed() {}
        });
    }

    /** Ma page. */
    public ProfileScreen(Screen parent) {
        this(parent, "me");
    }

    public static ProfileScreen open(Screen parent, UUID id) {
        return new ProfileScreen(parent, id.toString());
    }

    @Override
    protected float maxW() {
        return 720;
    }

    @Override
    protected float maxH() {
        return 370;
    }

    @Override
    public boolean typing() {
        return editing && editPanel.focused() != null;
    }

    @Override
    public boolean consumesEscape() {
        return editing;
    }

    private void hit(float x, float y, float w, float h, Runnable r) {
        if (editing && !chromeDraw) return;
        hits.add(new Object[]{x, y, w, h, r});
    }

    private void say(String t, boolean err) {
        flash = t;
        flashError = err;
        flashAt = time();
    }

    private boolean mine() {
        return PlayerPages.mine(page) || "me".equals(key) && page != null && !page.failed();
    }

    private Look look() {
        if (!editing || page == null) return page == null || page.look() == null ? PlayerPages.defaultLook() : page.look();
        String title = titleIdx <= 0 || titleIdx > page.badges().size() ? null : page.badges().get(titleIdx - 1).id();
        return new Look(PlayerPages.BG_TYPES[bgType], bg1, bg2, page.look() == null ? null : page.look().background(),
                PlayerPages.FRAMES[frame], title, status, new LinkedHashMap<>(links), privateMode, showcase, accent, cardStyle, cardAlpha, radius,
                nameColor, layout, font);
    }


    @Override
    protected void renderPage(GuiGraphics g, int mx, int my, float a) {
        hits.clear();
        targets.clear();
        tip = null;
        if (page == null) page = PlayerPages.get(key);
        if (page == null || page.failed()) {
            backButton(g, mx, my, a);
            String msg = page == null ? "Loading profile…" : page.error();
            Draw.centered(g, Draw.title(page == null ? "Profile" : "Profile unavailable"), wx + ww / 2, wy + wh / 2 - 22 + 15.5f * 0.42f, 0.42f, Draw.withAlpha(Theme.TEXT, a));
            Draw.centered(g, msg, wx + ww / 2, wy + wh / 2 + 2, 0.95f, Draw.withAlpha(page == null ? Theme.TEXT_DIM : 0xF07878, a));
            if (page != null) {
                float bw = Draw.width("Retry", 0.9f) + 28, bx = wx + (ww - bw) / 2, by = wy + wh / 2 + 18;
                button(g, bx, by, "Retry", null, true, mx, my, a, () -> {
                    PlayerPages.refresh(key);
                    page = null;
                });
            }
            return;
        }
        pollDiscord();
        if (pose < 0) pose = page.poseIndex();
        if (shownSkin == null) {
            if (historySkin != null) shownSkin = PlayerPages.skinOf(historySkin);
            if (shownSkin == null) shownSkin = gg.aurora.Friends.skin(page.uuid(), page.name());
            if (shownSkin == null) shownSkin = net.minecraft.client.resources.DefaultPlayerSkin.get(page.uuid());
        }
        if (!draggingSkin && animated()) yaw.target += dt * 10;
        yaw.update(dt);
        if (pendingSelect != null) {
            String k = pendingSelect;
            pendingSelect = null;
            select(k.isEmpty() ? null : k);
        }
        drawer.update(dt, editing ? 1 : 0);
        Look l = look();
        cur = l;

        background(g, l, a);
        if (page.hidden()) {
            backButton(g, mx, my, a);
            Draw.icon(g, Icons.LOCK, wx + ww / 2, wy + wh / 2 - 22, 16, Draw.withAlpha(Theme.TEXT_DIM, a));
            Draw.centered(g, Draw.title(page.name()), wx + ww / 2, wy + wh / 2 - 6 + 15.5f * 0.42f, 0.42f, Draw.withAlpha(Theme.TEXT, a));
            Draw.centered(g, "This profile is visible to friends only", wx + ww / 2, wy + wh / 2 + 16, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
            return;
        }
        float bh = Math.max(56, Math.min(80, wh * 0.2f));
        bannerBottom = wy + bh;
        banner(g, bh, a);
        backButton(g, mx, my, a);
        skinW = 0;

        float drawerW = DRAWER_W * Draw.clamp01(drawer.value);
        float bottom = wy + wh - 12 - (editing ? 34 : 0);
        float x0 = wx + 16, full = ww - 32 - drawerW;
        float lw = Math.max(150, Math.min(230, full * 0.36f)), rw = full - lw - GAP;
        boolean flip = l.layout() == 1;
        float lx = flip ? x0 + rw + GAP : x0, rx = flip ? x0 : x0 + lw + GAP;
        leftEdge = flip ? lx : x0 - 16;
        bodyY = bannerBottom;
        bodyH = bottom - bodyY;
        identity(g, l, lx, lw, bottom, mx, my, a);
        content(g, l, rx, rw, bannerBottom + 8, bottom, mx, my, a);
        bodyY = bannerBottom;
        bodyH = bottom - bodyY;
        if (editing) {
            g.enableScissor((int) x0 - 4, (int) bodyY - 40, (int) (x0 + full + 4), (int) bottom);
            editOverlays(g, mx, my, a, true);
            g.disableScissor();
        }
        if (editing) {
            editOverlays(g, mx, my, a, false);
            saveBar(g, x0, wy + wh - 12 - 26, full, mx, my, a);
        }
        if (drawer.value > 0.01f) editDrawer(g, mx, my, a);

        if (!java.util.Objects.equals(tip, shownTip)) {
            shownTip = tip;
            tipSince = time();
        }
        float te = animated() ? Draw.clamp01((time() - tipSince - Motion.TIP_DELAY) / 0.1f) : 1;
        if (tip != null && te > 0) {
            float tw = Draw.width(tip, 0.8f) + 14, tx = Math.min(mx + 10, wx + ww - tw - 4), ty = my + 12 + (1 - te) * 3;
            Draw.rrect(g, tx, ty, tw, 15, 4, Draw.withAlpha(0x0A0A0A, 0.96f * te));
            Draw.ring(g, tx, ty, tw, 15, 4, Draw.withAlpha(0xFFFFFF, 0.12f * te));
            Draw.text(g, tip, tx + 7, ty + 4, 0.8f, Draw.withAlpha(Theme.TEXT, te));
        }
        if (flash != null && time() - flashAt < 2.4f) {
            float e = Draw.clamp01(Math.min((time() - flashAt) * 6, (2.4f - (time() - flashAt)) * 4));
            float fw = Draw.width(flash, 0.9f) + 24, fx = wx + (ww - fw) / 2, fy = wy + wh - 28 - (editing ? 34 : 0) + (1 - e) * 6;
            Draw.rrect(g, fx, fy, fw, 17, 6, Draw.withAlpha(flashError ? 0x3A1C22 : 0xFFFFFF, 0.97f * e));
            Draw.text(g, flash, fx + 12, fy + 5, 0.9f, Draw.withAlpha(flashError ? 0xF07878 : 0x000000, e));
        }
    }

    /**
     * Fond de la fenêtre. Par défaut la surface plate de la DA ; un fond choisi (couleur, dégradé, image) reste
     * possible, voilé pour garder le texte lisible.
     */
    private void background(GuiGraphics g, Look l, float a) {
        String type = l.bgType();
        Anim img = "image".equals(type) ? PlayerPages.pageImage(page, "background") : null;
        if (img != null && !img.failed() && !img.frames().isEmpty()) {
            g.enableScissor((int) wx, (int) wy, (int) (wx + ww), (int) (wy + wh));
            float k = Math.max(ww / img.w(), wh / img.h()), iw = img.w() * k, ih = img.h() * k;
            Draw.image(g, img.at(System.currentTimeMillis() - openedAt), wx + (ww - iw) / 2, wy + (wh - ih) / 2, iw, ih, img.w(), img.h(), 0, 0, img.w(), img.h(),
                    Draw.withAlpha(0xFFFFFF, a));
            g.disableScissor();
            Draw.rrect(g, wx, wy, ww, wh, 10, Draw.withAlpha(0x000000, 0.6f * a));
        } else if ("color".equals(type) && l.bg1() >= 0) {
            Draw.rrect(g, wx, wy, ww, wh, 10, Draw.withAlpha(l.bg1(), a));
            Draw.rrect(g, wx, wy, ww, wh, 10, Draw.withAlpha(0x000000, 0.5f * a));
        } else if ("gradient".equals(type) && l.bg1() >= 0) {
            int c1 = Draw.lerpColor(l.bg1(), 0x000000, 0.45f), c2 = l.bg2() >= 0 ? Draw.lerpColor(l.bg2(), 0x000000, 0.45f) : Theme.PANEL;
            Draw.rrect(g, wx, wy, ww, 20, 10, Draw.withAlpha(c1, a));
            Draw.rrect(g, wx, wy + wh - 20, ww, 20, 10, Draw.withAlpha(c2, a));
            g.fillGradient(Math.round(wx), Math.round(wy + 10), Math.round(wx + ww), Math.round(wy + wh - 10), Draw.withAlpha(c1, a), Draw.withAlpha(c2, a));
        } else {
            Draw.rrect(g, wx, wy, ww, wh, 10, Draw.withAlpha(Theme.PANEL, a));
        }
        Draw.ring(g, wx, wy, ww, wh, 10, Draw.withAlpha(0xFFFFFF, 0.08f * a));
    }

    private void backButton(GuiGraphics g, int mx, int my, float a) {
        float bx = wx + 10, by = wy + 10, bw = Draw.width("Back", 0.95f) + 28, bh = 18;
        boolean on = inside(mx, my, bx, by, bw, bh);
        float k = hv("back", on), p = pr("back", bx, by, bw, bh);
        squeeze(g, bx + bw / 2, by + bh / 2, 1 - 0.04f * p);
        Draw.rrect(g, bx, by, bw, bh, 6, Draw.withAlpha(Draw.lerpColor(0x000000, 0x272727, k), (0.45f + 0.5f * k) * a));
        Draw.icon(g, Icons.ARROW_LEFT, bx + 10 - 1.5f * k, by + bh / 2, 9, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "Back", bx + 18, by + 5.5f, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        g.pose().popMatrix();
        pointer |= on;
    }

    private float button(GuiGraphics g, float x, float y, String label, String icon, boolean primary, int mx, int my, float a, Runnable r) {
        return pill(g, label, x, y, label, icon, primary, mx, my, a, r);
    }

    /**
     * Bouton en pilule (DA) : primary = blanc plein, texte noir ; sinon gris avec un fin contour. Survol adouci,
     * léger enfoncement sous le clic. Renvoie la largeur.
     */
    private float pill(GuiGraphics g, String key, float x, float y, String label, String icon, boolean primary, int mx, int my, float a, Runnable r) {
        float h = 18, w = Draw.width(label, 0.9f) + (icon == null ? 24 : 34);
        boolean on = inside(mx, my, x, y, w, h);
        float k = hv(key, on), p = pr(key, x, y, w, h);
        squeeze(g, x + w / 2, y + h / 2, 1 - 0.04f * p);
        if (primary) {
            Draw.rrect(g, x, y, w, h, 6, Draw.withAlpha(Draw.lerpColor(0xFFFFFF, 0xDADADA, k), a));
        } else {
            Draw.rrect(g, x, y, w, h, 6, Draw.withAlpha(Draw.lerpColor(0x272727, 0x333333, k), 0.95f * a));
            Draw.ring(g, x, y, w, h, 6, Draw.withAlpha(0xFFFFFF, (0.14f + 0.16f * k) * a));
        }
        int ink = primary ? 0x000000 : Theme.TEXT;
        float tx = x + 12;
        if (icon != null) {
            Draw.icon(g, icon, x + 14, y + h / 2, 8, Draw.withAlpha(ink, a));
            tx = x + 22;
        }
        Draw.text(g, label, tx, y + 5.5f, 0.9f, Draw.withAlpha(ink, a));
        g.pose().popMatrix();
        hit(x, y, w, h, r);
        pointer |= on;
        return w;
    }

    /** Discord : la page se recharge toute seule tant que l'autorisation est en cours dans le navigateur. */
    private void pollDiscord() {
        if (mine() && page.discord() == null && gg.aurora.Friends.discordStatus.startsWith("Authorize") && !editing && time() - lastPoll > 3) {
            lastPoll = time();
            polling = true;
            PlayerPages.refresh(key);
        }
        if (!polling) return;
        Page fresh = PlayerPages.get(key);
        if (fresh == null) return;
        polling = false;
        if (fresh.failed()) {
            PlayerPages.refresh(key);
            return;
        }
        page = fresh;
        if (fresh.discord() != null) {
            gg.aurora.Friends.discordStatus = "";
            say("Discord linked", false);
        }
    }

    /** Bannière pleine largeur : l'image du joueur, sinon un aplat sombre de son accent. */
    private void banner(GuiGraphics g, float bh, float a) {
        Anim banner = PlayerPages.pageImage(page, "banner");
        boolean has = banner != null && !banner.failed() && !banner.frames().isEmpty();
        g.enableScissor((int) wx, (int) wy, (int) Math.ceil(wx + ww), (int) (wy + bh));
        if (has) {
            float k = Math.max(ww / banner.w(), bh / banner.h()), iw = banner.w() * k, ih = banner.h() * k;
            Draw.image(g, banner.at(now()), wx + (ww - iw) / 2, wy + (bh - ih) / 2, iw, ih, banner.w(), banner.h(), 0, 0, banner.w(), banner.h(),
                    Draw.withAlpha(0xFFFFFF, a));
        } else {
            Draw.rrect(g, wx, wy, ww, bh + 20, 10, Draw.withAlpha(Draw.lerpColor(acc(), 0x000000, cur.font() == 1 ? 0.9f : 0.65f), a));
            float gs = bh * 1.5f;
            Draw.image(g, GHOST, wx + ww - gs * 0.9f, wy + bh * 0.12f, gs, gs, 256, 256, 0, 0, 256, 256, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        }
        g.disableScissor();
        editable("banner", wx, wy, ww, bh, false);
    }

    /** Zone cliquable limitée à la partie visible d'une colonne qui défile. */
    private void bodyHit(float x, float y, float w, float h, Runnable r) {
        float top = Math.max(bodyY, y), end = Math.min(bodyY + bodyH, y + h);
        if (end > top) hit(x, top, w, end - top, r);
    }

    /** Petit bouton des colonnes (rayon 4). Renvoie sa largeur ; w &lt;= 0 : à la taille du texte. */
    private float tag(GuiGraphics g, String key, float x, float y, float w, float h, String label, String icon, int fill, int ink, int mx, int my, float a, Runnable r) {
        if (w <= 0) w = Draw.width(label, 0.85f) + (icon == null ? 14 : 24);
        boolean on = over(mx, my, x, y, w, h);
        float k = hv(key, on), p = pr(key, x, y, w, h);
        squeeze(g, x + w / 2, y + h / 2, 1 - 0.04f * p);
        Draw.rrect(g, x, y, w, h, 4, Draw.withAlpha(Draw.lerpColor(fill, 0xFFFFFF, 0.1f * k), a));
        float tw = Draw.width(label, 0.85f) + (icon == null ? 0 : 11), tx = x + (w - tw) / 2;
        if (icon != null) {
            Draw.icon(g, icon, tx + 4, y + h / 2, 8, Draw.withAlpha(ink, a));
            tx += 11;
        }
        Draw.text(g, label, tx, y + h / 2 - 3.5f, 0.85f, Draw.withAlpha(ink, a));
        g.pose().popMatrix();
        if (!editing) bodyHit(x, y, w, h, r);
        pointer |= on && !editing;
        return w;
    }

    private net.minecraft.network.chat.Component styled(String s) {
        return cur != null && cur.font() == 1 ? Draw.gothic(s) : Draw.title(s);
    }

    private static final int CHIP = 0x26262C;

    private static String count(int n) {
        return n < 10_000 ? String.valueOf(n) : String.format(Locale.ROOT, "%.1fk", n / 1000f);
    }

    /** Colonne d'identité : l'avatar chevauche la bannière, le reste défile sous lui. */
    private void identity(GuiGraphics g, Look l, float x, float w, float bottom, int mx, int my, float a) {
        float as = 60, ax = x, ay = bannerBottom - 32;
        float he = Motion.enter(time() - 0.04f, 0);
        squeeze(g, ax + as / 2, ay + as / 2, 0.92f + 0.08f * he);
        Draw.rrect(g, ax - 3, ay - 3, as + 6, as + 6, 6, Draw.withAlpha(Theme.PANEL, a));
        avatarFrame(g, l.frame(), ax, ay, as, a);
        Draw.rrect(g, ax + 3, ay + 3, as - 6, as - 6, 3, Draw.withAlpha(0x0A0A0A, a));
        if (shownSkin != null) PlayerFaceRenderer.draw(g, shownSkin, Math.round(ax + 6), Math.round(ay + 6), Math.round(as - 12));
        PlayerPages.Discord d = page.discord();
        boolean dc = d != null && (mine() || page.showDiscord());
        Anim deco = !dc || d.decoration() == null ? null : PlayerPages.remoteImage(d.decoration());
        if (deco != null && !deco.failed() && !deco.frames().isEmpty()) {
            float ds = as * 1.2f;
            Draw.image(g, deco.at(now()), ax - (ds - as) / 2, ay - (ds - as) / 2, ds, ds, deco.w(), deco.h(), 0, 0, deco.w(), deco.h(), Draw.withAlpha(0xFFFFFF, a));
        }
        if (page.online()) {
            Draw.rrect(g, ax + as - 7, ay + as - 7, 11, 11, 3, Draw.withAlpha(Theme.PANEL, a));
            Draw.rrect(g, ax + as - 5, ay + as - 5, 7, 7, 2, Draw.withAlpha(0x5EE6A8, a));
        }
        g.pose().popMatrix();
        editable("avatar", ax - 2, ay - 2, as + 4, as + 4, false);

        boolean noStatus = l.status() == null || l.status().isBlank();
        if (!noStatus || editing) {
            String st = fit(noStatus ? "Add a status" : l.status(), 0.85f, w - as - 26);
            float bx = ax + as + 10, by = bannerBottom + 5, bw = Draw.width(st, 0.85f) + 16;
            Draw.rrect(g, bx, by, bw, 16, 4, Draw.withAlpha(CHIP, a));
            Draw.rrect(g, bx - 3, by + 6, 4, 4, 1, Draw.withAlpha(CHIP, a));
            Draw.text(g, st, bx + 8, by + 4.5f, 0.85f, Draw.withAlpha(noStatus ? Theme.TEXT_MUTED : Theme.TEXT, a));
            editable("status", bx, by, bw, 16, false);
        }

        float top = ay + as + 5;
        lscroll.update(dt, ltarget);
        g.enableScissor((int) x - 4, (int) top, (int) (x + w + 4), (int) bottom);
        float bodyTop = bodyY, bodyFull = bodyH;
        bodyY = top;
        bodyH = bottom - top;
        float y = top + 3 - lscroll.value;

        // pseudo (réduit pour tenir) et titre
        float ns = 0.52f, nw = Draw.width(styled(page.name()), ns);
        if (nw > w) ns *= w / nw;
        nw = Draw.width(styled(page.name()), ns);
        Draw.text(g, styled(page.name()), x, y + CAP_ABOVE * ns, ns, Draw.withAlpha(l.nameColor() >= 0 ? l.nameColor() : Theme.TEXT, a));
        Badge title = null;
        if (l.title() != null) for (Badge b : page.badges()) if (b.id().equals(l.title())) title = b;
        String tn = title != null ? title.name() : editing ? "Add a title" : null;
        float nameH = CAP * ns + 6;
        if (tn != null) {
            float cw = Draw.width(tn, 0.75f) + 12;
            boolean beside = nw + 8 + cw <= w;
            float cx = beside ? x + nw + 8 : x, cy = beside ? y + 1 : y + nameH;
            int col = title != null ? title.color() : Theme.TEXT_MUTED;
            Draw.rrect(g, cx, cy, cw, 13, 4, Draw.withAlpha(col, 0.18f * a));
            Draw.text(g, tn, cx + 6, cy + 3.5f, 0.75f, Draw.withAlpha(col, a));
            if (!beside) nameH += 16;
        }
        editable("name", x - 3, y - 3, w + 6, nameH, true);
        y += nameH + 2;

        y += discordBlock(g, x, y, w, mx, my, a);

        // amis, vues, likes
        String[][] counts = {{page.friends() < 0 ? null : count(page.friends()), "friends"}, {count(page.views()), page.views() == 1 ? "view" : "views"},
                {count(page.likes()), page.likes() == 1 ? "like" : "likes"}};
        float cx = x;
        for (String[] c : counts) {
            if (c[0] == null) continue;
            Draw.text(g, c[0], cx, y + 2, 1.35f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, c[1], cx, y + 15, 0.78f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            cx += Math.max(Draw.width(c[0], 1.35f), Draw.width(c[1], 0.78f)) + 20;
        }
        y += 30;

        // bio
        String bioText = editing ? bio : page.bio();
        boolean empty = bioText == null || bioText.isBlank();
        if (!empty || mine()) {
            float bioTop = y;
            boolean gothic = l.font() == 1 && !empty;
            float bs = gothic ? 0.36f : 0.9f, lineH = gothic ? 13 : 12;
            for (String line : wrap(empty ? "Write a few words about you." : bioText, w, bs, 6, gothic)) {
                int ink = Draw.withAlpha(empty ? Theme.TEXT_MUTED : Theme.TEXT, a);
                if (gothic) Draw.text(g, Draw.gothic(line), x, y + CAP_ABOVE * bs, bs, ink);
                else Draw.text(g, line, x, y, bs, ink);
                y += lineH;
            }
            editable("about", x - 3, bioTop - 3, w + 6, y - bioTop + 3, true);
            y += 4;
        }

        y += links(g, l, x, y, w, mx, my, a);

        if (!editing) {
            y += 2;
            float half = (w - 6) / 2;
            if (mine()) {
                tag(g, "edit", x, y, half, 18, "Edit profile", Icons.PENCIL, 0xF4F4F6, 0x000000, mx, my, a, this::startEdit);
            } else {
                Page p0 = page;
                tag(g, "like", x, y, half, 18, page.liked() ? "Liked" : "Like", page.liked() ? Icons.HEART_FILL : Icons.HEART,
                        page.liked() ? 0x8E2B45 : CHIP, Theme.TEXT, mx, my, a, () -> {
                            click(p0.liked() ? 0.9f : 1.3f);
                            PlayerPages.like(p0.uuid(), err -> {
                                if (err != null) say(err, true);
                                page = null;
                            });
                        });
            }
            String name = page.name();
            tag(g, "copyname", x + half + 6, y, half, 18, "Copy name", Icons.COPY, CHIP, Theme.TEXT, mx, my, a, () -> {
                minecraft.keyboardHandler.setClipboard(name);
                say("Player name copied", false);
                click(1.2f);
            });
            y += 24;
        }

        String presence = page.online() ? "Online" : page.lastSeen() > 0 ? "Seen " + ago(page.lastSeen()) : "Offline";
        if (page.created() > 0) presence += "  ·  Joined " + SINCE.format(Instant.ofEpochMilli(page.created()).atZone(ZoneId.systemDefault()));
        Draw.text(g, fit(presence, 0.75f, w), x, y, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        y += 10;

        float height = y + lscroll.value - top;
        ltarget = Math.max(0, Math.min(Math.max(0, height - bodyH), ltarget));
        g.disableScissor();
        bodyY = bodyTop;
        bodyH = bodyFull;
    }

    /** Discord sous le pseudo : lié (pseudo, copie, badges), en attente, ou bouton pour lier. Renvoie la hauteur. */
    private float discordBlock(GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
        PlayerPages.Discord d = page.discord();
        boolean shownToOthers = editing ? showDiscord : page.showDiscord();
        if (d != null && (mine() || shownToOthers)) {
            String user = "@" + d.username() + (mine() && !shownToOthers ? "  ·  only you" : "");
            Draw.icon(g, Icons.FRIENDS, x + 4, y + 7, 8, Draw.withAlpha(BLURPLE, a));
            String shown = fit(user, 0.85f, w - 34);
            Draw.text(g, shown, x + 13, y + 3.5f, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            String name = d.username();
            tag(g, "dcopy", x + 17 + Draw.width(shown, 0.85f), y, 14, 14, "", null, CHIP, Theme.TEXT, mx, my, a, () -> {
                minecraft.keyboardHandler.setClipboard(name);
                say("Discord username copied", false);
                click(1.2f);
            });
            Draw.icon(g, Icons.COPY, x + 24 + Draw.width(shown, 0.85f), y + 7, 8, Draw.withAlpha(Theme.TEXT, a));
            float h = 18, bx = x;
            if (d.badges() != null && !d.badges().isEmpty()) {
                for (String b : d.badges()) {
                    float bw = Draw.width(b, 0.72f) + 12;
                    if (bx + bw > x + w) break;
                    Draw.rrect(g, bx, y + 17, bw, 13, 4, Draw.withAlpha(CHIP, a));
                    Draw.text(g, b, bx + 6, y + 20.5f, 0.72f, Draw.withAlpha(Theme.TEXT, a));
                    bx += bw + 3;
                }
                h += 16;
            }
            editable("connections", x - 3, y - 2, w + 6, h, true);
            return h;
        }
        if (!mine() || editing) return 0;
        String status = gg.aurora.Friends.discordStatus;
        if (status.startsWith("Authorize") || status.startsWith("Opening")) {
            Draw.text(g, fit("Authorize in your browser…", 0.85f, w - 54), x, y + 4.5f, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            tag(g, "dcancel", x + w - 48, y, 48, 16, "Cancel", null, CHIP, Theme.TEXT, mx, my, a, () -> {
                gg.aurora.Friends.discordStatus = "";
                click(0.9f);
            });
            return 21;
        }
        tag(g, "dlink", x, y, 0, 16, "Link Discord", Icons.FRIENDS, BLURPLE, 0xFFFFFF, mx, my, a, () -> {
            gg.aurora.Friends.linkDiscord();
            click(1.1f);
        });
        if (!status.isEmpty()) {
            Draw.text(g, fit(status, 0.75f, w), x, y + 20, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            return 31;
        }
        return 21;
    }

    /** Liens externes en petites cases. Renvoie la hauteur. */
    private float links(GuiGraphics g, Look l, float x, float y, float w, int mx, int my, float a) {
        float cx = x, cy = y;
        Screen back = host();
        for (int i = 0; i < PlayerPages.LINK_SITES.length; i++) {
            String site = PlayerPages.LINK_SITES[i], handle = l.links().get(site);
            if (handle == null || handle.isBlank()) continue;
            String name = PlayerPages.LINK_NAMES[i], url = linkUrl(site, handle);
            float cw = Draw.width(name, 0.85f) + 14;
            if (cx + cw > x + w && cx > x) {
                cx = x;
                cy += 19;
            }
            if (!editing && over(mx, my, cx, cy, cw, 16)) tip = url;
            tag(g, "link" + site, cx, cy, cw, 16, name, null, CHIP, Theme.TEXT, mx, my, a,
                    () -> minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmLinkScreen(ok -> {
                        if (ok) net.minecraft.util.Util.getPlatform().openUri(url);
                        minecraft.setScreen(back);
                    }, url, true)));
            cx += cw + 4;
        }
        boolean any = cx > x;
        if (!any && editing) Draw.text(g, "Add links", x, cy + 4, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        if (!any && !editing) return 0;
        float h = cy - y + 16;
        editable("connections", x - 3, y - 3, w + 6, h + 6, true);
        return h + 6;
    }

    private static final String[] TAB_NAMES = {"Images", "Skins", "Badges", "Stats"};
    private static final String[] TAB_ICONS = {Icons.IMAGE, Icons.PERSON, Icons.STAR, Icons.GAUGE};

    private boolean hasPictures() {
        for (String k : PlayerPages.GALLERY) if (page.picture(k) != null) return true;
        return false;
    }

    private String freePicture() {
        for (String k : PlayerPages.GALLERY) if (page.picture(k) == null) return k;
        return null;
    }

    private void showTab(int t) {
        if (t == tab) return;
        tab = t;
        scrollTarget = 0;
        scroll.value = scroll.target = 0;
        click(1.05f);
    }

    /** Colonne de contenu : cases « à la une », onglets, puis le contenu de l'onglet qui défile. */
    private void content(GuiGraphics g, Look l, float x, float w, float y, float bottom, int mx, int my, float a) {
        if (tab < 0) tab = hasPictures() ? 0 : 1;
        List<Object[]> marks = new ArrayList<>();
        marks.add(new Object[]{"Skins", Icons.PERSON, 1});
        marks.add(new Object[]{"Cosmetics", Icons.SPARKLES, 1});
        marks.add(new Object[]{"Badges", Icons.STAR, 2});
        if (page.squad() != null) marks.add(new Object[]{page.squad().name(), Icons.FRIENDS, 4});
        if (mine() && !editing) marks.add(new Object[]{"Customize", null, -1});
        chromeDraw = true;
        float cell = Math.min(62, w / marks.size()), s = 30;
        for (int i = 0; i < marks.size(); i++) {
            String label = (String) marks.get(i)[0], icon = (String) marks.get(i)[1];
            int target = (int) marks.get(i)[2];
            float sx = x + i * cell + (cell - s) / 2;
            boolean on = inside(mx, my, sx, y, s, s);
            float k = hv("mark" + i, on), p = pr("mark" + i, sx, y, s, s);
            squeeze(g, sx + s / 2, y + s / 2, 1 - 0.05f * p);
            Draw.rrect(g, sx, y, s, s, 6, Draw.withAlpha(Draw.lerpColor(Theme.TILE, 0x333339, k), a));
            Draw.ring(g, sx, y, s, s, 6, Draw.withAlpha(target == tab && target == 4 ? acc() : 0xFFFFFF, (target == 4 && tab == 4 ? 1 : 0.12f) * a));
            if (icon == null) Draw.centered(g, "+", sx + s / 2, y + s / 2 - 5, 1.3f, Draw.withAlpha(Theme.TEXT_DIM, a));
            else Draw.icon(g, icon, sx + s / 2, y + s / 2, 11, Draw.withAlpha(Theme.TEXT, a));
            g.pose().popMatrix();
            Draw.centered(g, fit(label, 0.72f, cell - 2), sx + s / 2, y + s + 3, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
            hit(sx, y, s, s, target < 0 ? this::startEdit : () -> showTab(target));
            pointer |= on;
        }
        float ty = y + s + 13, tw = w / TAB_NAMES.length;
        Draw.rrect(g, x, ty + 18, w, 1, 0, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            float tx = x + i * tw;
            boolean on = inside(mx, my, tx, ty, tw, 19);
            float k = Math.max(tab == i ? 1 : 0, hv("tab" + i, on));
            Draw.icon(g, TAB_ICONS[i], tx + tw / 2, ty + 9, 10, Draw.withAlpha(Draw.lerpColor(Theme.TEXT_MUTED, Theme.TEXT, k), a));
            if (tab == i) Draw.rrect(g, tx, ty + 17, tw, 2, 1, Draw.withAlpha(acc(), a));
            if (on) tip = TAB_NAMES[i];
            int t = i;
            hit(tx, ty, tw, 19, () -> showTab(t));
            pointer |= on;
        }
        chromeDraw = false;

        float top = ty + 25;
        bodyY = top;
        bodyH = bottom - top;
        scroll.update(dt, scrollTarget);
        g.enableScissor((int) x - 3, (int) top, (int) (x + w + 6), (int) bottom);
        float y0 = top - scroll.value;
        float height = switch (tab) {
            case 0 -> imagesTab(g, x, y0, w, mx, my, a);
            case 1 -> skinsTab(g, l, x, y0, w, mx, my, a);
            case 2 -> badgesTab(g, l, x, y0, w, mx, my, a);
            case 3 -> statsTab(g, l, x, y0, w, mx, my, a);
            default -> page.squad() == null ? note(g, "No group yet.", x, y0, w, a) : squadCard(g, page.squad(), x, y0, w, 0, mx, my, a);
        };
        g.disableScissor();
        scrollTarget = Math.max(0, Math.min(Math.max(0, height - bodyH), scrollTarget));
        if (height > bodyH) {
            float sbH = Math.max(14, bodyH * bodyH / height), sy = top + (bodyH - sbH) * (scroll.value / Math.max(1, height - bodyH));
            Draw.rrect(g, x + w + 3, sy, 2, sbH, 1, Draw.withAlpha(0xFFFFFF, 0.2f * a));
        }
    }

    private float note(GuiGraphics g, String text, float x, float y, float w, float a) {
        Draw.centered(g, fit(text, 0.85f, w), x + w / 2, y + 16, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        return 40;
    }

    private float imagesTab(GuiGraphics g, float x, float y0, float w, int mx, int my, float a) {
        float gap = 4, cw = (w - gap * 2) / 3, ch = Math.round(cw * 0.75f);
        int n = 0;
        for (String kind : PlayerPages.GALLERY) {
            if (page.picture(kind) == null) continue;
            float x1 = x + (n % 3) * (cw + gap), y = y0 + (n / 3) * (ch + gap);
            cardBg(g, x1, y, cw, ch, a);
            Anim img = PlayerPages.pageImage(page, kind);
            if (img != null && !img.failed() && !img.frames().isEmpty()) {
                float k = Math.max(cw / img.w(), ch / img.h()), iw = img.w() * k, ih = img.h() * k;
                g.enableScissor((int) x1, (int) Math.max(bodyY, y), (int) (x1 + cw), (int) Math.max(bodyY, Math.min(bodyY + bodyH, y + ch)));
                Draw.image(g, img.at(now()), x1 + (cw - iw) / 2, y + (ch - ih) / 2, iw, ih, img.w(), img.h(), 0, 0, img.w(), img.h(), Draw.withAlpha(0xFFFFFF, a));
                g.disableScissor();
            }
            String cap = editing ? caption : page.caption();
            if (kind.equals("visual") && cap != null && !cap.isBlank()) {
                Draw.rrect(g, x1, y + ch - 13, cw, 13, 0, Draw.withAlpha(0x000000, 0.65f * a));
                Draw.text(g, fit(cap, 0.75f, cw - 8), x1 + 4, y + ch - 9.5f, 0.75f, Draw.withAlpha(Theme.TEXT, a));
            }
            editable("picture", x1, y, cw, ch, true);
            n++;
        }
        String free = freePicture();
        if (mine() && free != null) {
            float x1 = x + (n % 3) * (cw + gap), y = y0 + (n / 3) * (ch + gap);
            boolean on = over(mx, my, x1, y, cw, ch);
            float k = hv("addpic", on);
            Draw.rrect(g, x1, y, cw, ch, 4, Draw.withAlpha(Draw.lerpColor(Theme.TILE, 0x333339, k), a));
            Draw.centered(g, "+", x1 + cw / 2, y + ch / 2 - 10, 1.6f, Draw.withAlpha(Theme.TEXT_DIM, a));
            Draw.centered(g, "Add picture", x1 + cw / 2, y + ch / 2 + 5, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (editing) editable("picture", x1, y, cw, ch, true);
            else bodyHit(x1, y, cw, ch, () -> upload(free));
            pointer |= on;
            n++;
        }
        if (n == 0) return note(g, "No pictures yet.", x, y0, w, a);
        return (n + 2) / 3 * (ch + gap) - gap;
    }

    /** Skin 3D d'un côté (fixe), historique et cosmétiques de l'autre (défilent). */
    private float skinsTab(GuiGraphics g, Look l, float x, float y0, float w, int mx, int my, float a) {
        float sw = Math.round(w * 0.42f), ow = w - sw - 6;
        skinColumn(g, x, bodyY, sw, bodyH, mx, my, a);
        editable("skin", x, bodyY, sw, bodyH, true);
        float ox = x + sw + 6, y = y0;
        boolean showSk = l.shows(Look.SHOW_SKINS);
        if ((showSk || editing) && !page.skins().isEmpty()) {
            float a1 = a * (showSk ? 1 : 0.4f);
            float fs = 26, gap = 6;
            int per = Math.max(1, (int) ((ow - PAD * 2 + gap) / (fs + gap)));
            int n = Math.min(per * 3, page.skins().size()), rows = (n + per - 1) / per;
            float ch = 30 + rows * (fs + gap) - gap + PAD;
            float cy = card(g, ox, y, ow, ch, "History", showSk ? String.valueOf(page.skins().size()) : "Hidden", a1);
            for (int i = 0; i < n; i++) {
                PlayerPages.Skin s = page.skins().get(i);
                float fx = ox + PAD + (i % per) * (fs + gap), fy = cy + (i / per) * (fs + gap);
                boolean on = s == historySkin || historySkin == null && i == 0;
                boolean hv = !editing && over(mx, my, fx, fy, fs, fs);
                float k = Math.max(on ? 1 : 0, hv("skin" + i, hv));
                Draw.rrect(g, fx, fy, fs, fs, 4, Draw.withAlpha(Draw.lerpColor(Theme.ROW, 0x333333, k), a1));
                PlayerSkin sk = PlayerPages.skinOf(s);
                if (sk != null) PlayerFaceRenderer.draw(g, sk, Math.round(fx + 4), Math.round(fy + 4), (int) fs - 8);
                if (on) Draw.ring(g, fx, fy, fs, fs, 4, Draw.withAlpha(0xFFFFFF, 0.8f * a1));
                if (hv) tip = "Since " + SINCE.format(Instant.ofEpochMilli(s.first()).atZone(ZoneId.systemDefault()));
                bodyHit(fx, fy, fs, fs, () -> {
                    historySkin = s;
                    shownSkin = null;
                    click(1.05f);
                });
                pointer |= hv;
            }
            editable("skins", ox, y, ow, ch, true);
            y += ch + 6;
        }
        boolean showCo = l.shows(Look.SHOW_COSMETICS);
        if ((showCo || editing) && !page.cosmetics().isEmpty()) {
            float a1 = a * (showCo ? 1 : 0.4f);
            List<String[]> cs = new ArrayList<>();
            for (var e : page.cosmetics().entrySet()) cs.add(cosmetic(e.getKey(), e.getValue()));
            float ch = 30 + chips(g, cs.size(), i -> cs.get(i)[0], i -> Integer.parseInt(cs.get(i)[1]), i -> cs.get(i)[2], ox, y + 30, ow, mx, my, a1, false) + PAD;
            card(g, ox, y, ow, ch, "Cosmetics", showCo ? String.valueOf(cs.size()) : "Hidden", a1);
            chips(g, cs.size(), i -> cs.get(i)[0], i -> Integer.parseInt(cs.get(i)[1]), i -> cs.get(i)[2], ox, y + 30, ow, mx, my, a1, true);
            editable("cosmetics", ox, y, ow, ch, true);
            y += ch + 6;
        }
        if (y == y0) note(g, "No skin history or cosmetics yet.", ox, y0, ow, a);
        return y - y0 - 6;
    }

    private float badgesTab(GuiGraphics g, Look l, float x, float y0, float w, int mx, int my, float a) {
        boolean show = l.shows(Look.SHOW_BADGES);
        if (!show && !editing) return note(g, "Badges are hidden.", x, y0, w, a);
        float a1 = a * (show ? 1 : 0.4f), gap = 4, cw = (w - gap * 2) / 3, ch = 42;
        List<Badge> bs = page.badges();
        if (bs.isEmpty()) {
            editable("badges", x, y0, w, 40, true);
            return note(g, "Badges come from playing: duels, building, friends.", x, y0, w, a1);
        }
        for (int i = 0; i < bs.size(); i++) {
            Badge b = bs.get(i);
            float x1 = x + (i % 3) * (cw + gap), y = y0 + (i / 3) * (ch + gap);
            cardBg(g, x1, y, cw, ch, a1);
            Draw.rrect(g, x1 + cw / 2 - 5, y + 8, 10, 10, 3, Draw.withAlpha(b.color(), a1));
            Draw.centered(g, fit(b.name(), 0.82f, cw - 8), x1 + cw / 2, y + 26, 0.82f, Draw.withAlpha(Theme.TEXT, a1));
            if (over(mx, my, x1, y, cw, ch)) tip = b.desc() + "  ·  " + Badge.RARITY[Math.max(0, Math.min(3, b.rarity()))];
        }
        float height = (bs.size() + 2) / 3 * (ch + gap) - gap;
        editable("badges", x, y0, w, height, true);
        return height;
    }

    private float statsTab(GuiGraphics g, Look l, float x, float y0, float w, int mx, int my, float a) {
        boolean show = l.shows(Look.SHOW_STATS);
        if (!show && !editing) return note(g, "Stats are hidden.", x, y0, w, a);
        float a1 = a * (show ? 1 : 0.4f), gap = 4, cw = (w - gap * 2) / 3, ch = 36;
        var s = page.stats();
        String[][] cells = {{playtime(s.playtime()), "played"}, {s.kd(), "K/D"}, {String.valueOf(s.kills()), "kills"},
                {String.valueOf(s.deaths()), "deaths"}, {String.valueOf(s.bestStreak()), "best streak"}};
        for (int i = 0; i < cells.length; i++) {
            float x1 = x + (i % 3) * (cw + gap), y = y0 + (i / 3) * (ch + gap);
            cardBg(g, x1, y, cw, ch, a1);
            Draw.text(g, fit(cells[i][0], 1.1f, cw - 14), x1 + 7, y + 7, 1.1f, Draw.withAlpha(Theme.TEXT, a1));
            Draw.text(g, cells[i][1], x1 + 7, y + 22, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a1));
        }
        float height = 2 * (ch + gap) - gap;
        editable("stats", x, y0, w, height, true);
        Draw.text(g, "Counted by Paranoia", x, y0 + height + 6, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a1));
        return height + 16;
    }

    private static final net.minecraft.resources.Identifier GHOST = Draw.tex("ui/title_logo");
    /** Police titre : hauteur des capitales et dépassement au-dessus du y reçu (unités de police). */
    private static final float CAP = 22.5f, CAP_ABOVE = 15.5f;

    private static String linkUrl(String site, String h) {
        return switch (site) {
            case "youtube" -> "https://www.youtube.com/@" + h;
            case "twitch" -> "https://www.twitch.tv/" + h;
            case "tiktok" -> "https://www.tiktok.com/@" + h;
            case "x" -> "https://x.com/" + h;
            case "instagram" -> "https://www.instagram.com/" + h;
            default -> "https://github.com/" + h;
        };
    }

    /** Cadres d'avatar : traits nets, deux seulement s'animent doucement (Neon, Flame). */
    private void avatarFrame(GuiGraphics g, String f, float x, float y, float s, float a) {
        float t = (System.currentTimeMillis() - openedAt) / 1000f;
        float pulse = 0.75f + 0.25f * (float) Math.sin(t * 2.4f);
        switch (f == null ? "ring" : f) {
            case "none" -> {
            }
            case "double" -> {
                Draw.ring(g, x, y, s, s, 4, Draw.withAlpha(acc(), a));
                Draw.ring(g, x - 3, y - 3, s + 6, s + 6, 6, Draw.withAlpha(0xFFFFFF, 0.45f * a));
            }
            case "gold" -> {
                Draw.rrect(g, x - 2, y - 2, s + 4, s + 4, 5, Draw.withAlpha(0xC8963E, a));
                Draw.rrect(g, x - 1, y - 1, s + 2, s + 2, 4.5f, Draw.withAlpha(0xF5D27A, a));
                Draw.rrect(g, x + 1, y + 1, s - 2, s - 2, 3, Draw.withAlpha(0x0A0A0A, a));
            }
            case "neon" -> {
                Draw.glow(g, x, y, s, s, 4, Draw.withAlpha(acc(), 0.35f * pulse * a));
                Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 5, Draw.withAlpha(Draw.lerpColor(acc(), 0xFFFFFF, 0.3f), a));
            }
            case "frost" -> {
                Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 5, Draw.withAlpha(0xBFE6FF, a));
                for (int i = 0; i < 4; i++) {
                    float cx = i % 2 == 0 ? x - 2 : x + s - 4, cy = i < 2 ? y - 2 : y + s - 4;
                    Draw.rrect(g, cx, cy, 6, 6, 1.5f, Draw.withAlpha(0xE8F6FF, a));
                }
            }
            case "flame" -> {
                Draw.glow(g, x, y + 2, s, s, 4, Draw.withAlpha(0xFF6A2B, 0.3f * pulse * a));
                Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 5, Draw.withAlpha(Draw.lerpColor(0xFF6A2B, 0xFFC24A, pulse), a));
            }
            case "royal" -> {
                Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 5, Draw.withAlpha(0xF5C451, a));
                Draw.ring(g, x - 4, y - 4, s + 8, s + 8, 7, Draw.withAlpha(0x8A5CFF, 0.8f * a));
            }
            default -> Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 5, Draw.withAlpha(acc(), 0.9f * a));
        }
    }

    /** Écart entre les cartes. */
    private static final float GAP = 12;

    private float radius() {
        return cur == null ? 10 : new float[]{4, 6, 10}[Math.max(0, Math.min(2, cur.radius()))];
    }

    /** Fond d'une carte selon le style choisi : plein (défaut, surface plate de la DA), clair, contour ou transparent. */
    private void cardBg(GuiGraphics g, float x, float y, float w, float h, float a) {
        float r = radius(), op = cur == null ? 0.55f : cur.cardAlpha() / 100f;
        int style = cur == null ? 0 : cur.cardStyle();
        switch (style) {
            case 1 -> Draw.rrect(g, x, y, w, h, r, Draw.withAlpha(Theme.ROW, (0.5f + 0.5f * op) * a));
            case 2 -> {
                if (op > 0) Draw.rrect(g, x, y, w, h, r, Draw.withAlpha(0x000000, 0.3f * op * a));
                Draw.ring(g, x, y, w, h, r, Draw.withAlpha(acc(), (0.3f + 0.5f * op) * a));
            }
            case 3 -> {
            }
            default -> Draw.rrect(g, x, y, w, h, r, Draw.withAlpha(Theme.TILE, (0.6f + 0.4f * op) * a));
        }
    }

    /** Carte avec titre (police titre) et une mention à droite. Renvoie le y où commence son contenu. */
    private float card(GuiGraphics g, float x, float y, float w, float h, String title, String meta, float a) {
        cardBg(g, x, y, w, h, a);
        if (title == null) return y + PAD;
        Draw.text(g, Draw.title(title), x + PAD, y + 12 + CAP_ABOVE * 0.32f, 0.32f, Draw.withAlpha(Theme.TEXT, a));
        if (meta != null) Draw.text(g, meta, x + w - PAD - Draw.width(meta, 0.75f), y + 12.5f, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        return y + 30;
    }

    /** Vrai si la souris est sur ce rectangle et dans la zone visible du corps. */
    private boolean over(int mx, int my, float x, float y, float w, float h) {
        return inside(mx, my, x, y, w, h) && my >= bodyY && my < bodyY + bodyH;
    }

    /** Colonne du skin : modèle 3D (glisser pour tourner) et choix de la pose. */
    private void skinColumn(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a) {
        cardBg(g, x, y, w, h, a);
        float py = y + h - 26;
        skinX = x;
        skinY = y;
        skinW = w;
        skinH = py - y;
        g.enableScissor((int) x, (int) y, (int) (x + w), (int) py);
        skinPreview.draw(g, shownSkin, yaw.value, pose, time() * 20, x + 6, y + 8, x + w - 6, py - 8);
        g.disableScissor();
        boolean overSkin = inside(mx, my, x, y, w, py - y);
        pointer |= overSkin;
        if (overSkin && !draggingSkin) tip = "Drag to rotate";
        float bs = 18, by = py + 2;
        String name = PlayerPages.POSE_NAMES[pose];
        float pe = Draw.easeOutCubic(Draw.clamp01((time() - poseChangedAt) / 0.18f));
        Draw.centered(g, name, x + w / 2, by + 5.5f + (1 - pe) * 4, 0.9f, Draw.withAlpha(Theme.TEXT, a * pe));
        for (int dir = -1; dir <= 1; dir += 2) {
            float bx = dir < 0 ? x + 8 : x + w - 8 - bs;
            boolean hv = inside(mx, my, bx, by, bs, bs);
            float k = hv("pose" + dir, hv), p = pr("pose" + dir, bx, by, bs, bs);
            squeeze(g, bx + bs / 2, by + bs / 2, 1 - 0.08f * p);
            Draw.rrect(g, bx, by, bs, bs, 4, Draw.withAlpha(Draw.lerpColor(0x272727, 0x3A3A3A, k), 0.95f * a));
            Draw.centered(g, dir < 0 ? "‹" : "›", bx + bs / 2 + dir * 1f * k, by + 4.5f, 1.1f, Draw.withAlpha(Theme.TEXT, a));
            g.pose().popMatrix();
            int d = dir;
            hit(bx, by, bs, bs, () -> {
                pose = Math.floorMod(pose + d, PlayerPages.POSES.length);
                yaw.velocity += 320 * d;
                poseChangedAt = time();
                click(1.05f);
            });
            pointer |= hv;
        }
    }

    private final Map<String, Spring> hovers = new java.util.HashMap<>(), presses = new java.util.HashMap<>();
    private final Spring likePop = Motion.pop(0);
    private boolean mouseDown;
    private float downX, downY;
    private int secOpen;
    private float poseChangedAt = -1;
    private String shownTip;
    private float tipSince;

    /** Survol adouci d'un élément (0 → 1). */
    private float hv(String key, boolean on) {
        return hovers.computeIfAbsent(key, k -> Motion.hover(0)).update(dt, on ? 1 : 0);
    }

    /** Enfoncement d'un élément tant que le clic qui a commencé dessus est tenu (0 → 1). */
    private float pr(String key, float x, float y, float w, float h) {
        boolean on = mouseDown && inside(downX, downY, x, y, w, h);
        return presses.computeIfAbsent(key, k -> Motion.press(0)).update(dt, on ? 1 : 0);
    }

    /** Réduit légèrement ce qui suit autour de (cx, cy) ; à refermer par popMatrix. */
    private static void squeeze(GuiGraphics g, float cx, float cy, float k) {
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(k, k);
        g.pose().translate(-cx, -cy);
    }

    /** Une carte de plus dans la cascade d'entrée : décalée de 8 px vers le bas, puis en place. Renvoie son opacité. */
    private float section(GuiGraphics g, int i, float a0) {
        endSections(g);
        float e = Motion.enter(time() - 0.06f, i);
        g.pose().pushMatrix();
        g.pose().translate(0, (1 - e) * 8);
        secOpen++;
        return a0 * e;
    }

    private void endSections(GuiGraphics g) {
        if (secOpen > 0) {
            g.pose().popMatrix();
            secOpen--;
        }
    }

    /** Bleu de Discord, quand le profil Discord n'a ni bannière ni couleur. */
    private static final int BLURPLE = 0x5865F2;

    /**
     * Carte Discord, mise en avant comme un mini profil Discord : bannière (image ou couleur du compte), avatar qui la
     * chevauche avec sa décoration, nom en police titre, pseudo, badges et copie du pseudo. Renvoie sa hauteur.
     */
    private static float squadH() {
        return 40 + 17 + 8 + 28 + 12;
    }

    /**
     * Carte de groupe : bannière du groupe (image ou couleur) et têtes des membres qui la chevauchent, comme les
     * pastilles rondes d'un profil duo. Cliquer une tête ouvre la page du membre. Renvoie sa hauteur.
     */
    private float squadCard(GuiGraphics g, PlayerPages.Squad q, float x, float y, float w, float minH, int mx, int my, float a) {
        float bh = 40, hs = 34, h = Math.max(minH, squadH());
        cardBg(g, x, y, w, h, a);
        float r = radius();
        int col = q.color() >= 0 ? q.color() : acc();
        g.enableScissor((int) x, (int) y, (int) Math.ceil(x + w), (int) (y + bh));
        Anim ban = q.banner() == null ? null : PlayerPages.remoteImage(q.banner());
        if (ban != null && !ban.failed() && !ban.frames().isEmpty()) {
            float k = Math.max(w / ban.w(), bh / ban.h()), iw = ban.w() * k, ih = ban.h() * k;
            Draw.image(g, ban.at(now()), x + (w - iw) / 2, y + (bh - ih) / 2, iw, ih, ban.w(), ban.h(), 0, 0, ban.w(), ban.h(), Draw.withAlpha(0xFFFFFF, a));
        } else {
            Draw.rrect(g, x, y, w, bh + r * 2, r, Draw.withAlpha(col, a));
        }
        g.disableScissor();
        String kind = q.kind() + "  ·  " + q.members().size() + "/" + PlayerPages.Squad.MAX;
        float kw = Draw.width(kind, 0.75f) + 14;
        Draw.rrect(g, x + w - 10 - kw, y + 8, kw, 14, 7, Draw.withAlpha(0x000000, 0.45f * a));
        Draw.text(g, kind, x + w - 3 - kw, y + 11.5f, 0.75f, Draw.withAlpha(0xFFFFFF, 0.9f * a));
        float hx = x + 14, hy = y + bh - hs / 2;
        String hoverName = null;
        for (int i = 0; i < q.members().size(); i++) {
            PlayerPages.Member m = q.members().get(i);
            float px = hx + i * (hs + 8);
            boolean over = over(mx, my, px - 3, hy - 3, hs + 6, hs + 6);
            float k = hv("sq" + i, over), p = pr("sq" + i, px, hy, hs, hs);
            squeeze(g, px + hs / 2, hy + hs / 2, 1 + 0.06f * k - 0.05f * p);
            Draw.rrect(g, px - 3, hy - 3, hs + 6, hs + 6, 10, Draw.withAlpha(Draw.lerpColor(Theme.TILE, 0xFFFFFF, 0.25f * k), a));
            Draw.rrect(g, px, hy, hs, hs, 7, Draw.withAlpha(0x0A0A0A, a));
            PlayerSkin sk = gg.aurora.Friends.skin(m.uuid(), m.name());
            if (sk == null) sk = net.minecraft.client.resources.DefaultPlayerSkin.get(m.uuid());
            PlayerFaceRenderer.draw(g, sk, Math.round(px + 3), Math.round(hy + 3), Math.round(hs - 6));
            if (m.online()) {
                Draw.rrect(g, px + hs - 7, hy + hs - 7, 11, 11, 5.5f, Draw.withAlpha(Theme.TILE, a));
                Draw.rrect(g, px + hs - 4.5f, hy + hs - 4.5f, 6, 6, 3, Draw.withAlpha(0x5EE6A8, a));
            }
            g.pose().popMatrix();
            if (over) hoverName = m.name() + (m.online() ? "  ·  online" : "");
            boolean self = page.uuid() != null && page.uuid().equals(m.uuid());
            if (!self) {
                UUID id = m.uuid();
                hit(px, Math.max(bodyY, hy), hs, hs, () -> {
                    click(1.1f);
                    minecraft.setScreen(ProfileScreen.open(host(), id));
                });
                pointer |= over;
            }
        }
        if (hoverName != null) tip = hoverName;
        float ty = hy + hs + 8;
        Draw.text(g, Draw.title(fitTitle(q.name(), 0.4f, w - 80)), x + 14, ty + CAP_ABOVE * 0.4f, 0.4f, Draw.withAlpha(Theme.TEXT, a));
        if (q.tag() != null && !q.tag().isBlank()) {
            float nx = x + 14 + Draw.width(Draw.title(fitTitle(q.name(), 0.4f, w - 80)), 0.4f) + 8;
            float tw = Draw.width(q.tag(), 0.78f) + 12;
            Draw.rrect(g, nx, ty + 1, tw, 13, 6.5f, Draw.withAlpha(col, 0.22f * a));
            Draw.text(g, q.tag(), nx + 6, ty + 4, 0.78f, Draw.withAlpha(Draw.lerpColor(col, 0xFFFFFF, 0.35f), a));
        }
        String names = String.join(", ", q.members().stream().map(PlayerPages.Member::name).toList());
        Draw.text(g, fit(names, 0.8f, w - 28), x + 14, ty + CAP * 0.4f + 4, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        return h;
    }

    private static String fitTitle(String s, float scale, float max) {
        if (s == null) return "";
        if (Draw.width(Draw.title(s), scale) <= max) return s;
        while (s.length() > 1 && Draw.width(Draw.title(s + "…"), scale) > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    /** Marge intérieure des cartes. */
    private static final float PAD = 16;
    private static final DateTimeFormatter JOINED = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    /**
     * Pastilles qui passent à la ligne : point de couleur et nom, infobulle au survol. Avec draw faux, mesure
     * seulement. Renvoie la hauteur occupée.
     */
    private float chips(GuiGraphics g, int n, java.util.function.IntFunction<String> name, java.util.function.IntUnaryOperator color,
                        java.util.function.IntFunction<String> tipOf, float x, float y, float w, int mx, int my, float a, boolean draw) {
        if (n == 0) return 0;
        float cx = x + PAD, cy = y, ch = 18;
        for (int i = 0; i < n; i++) {
            String label = name.apply(i);
            float cw = Draw.width(label, 0.85f) + 26;
            if (cx + cw > x + w - PAD && cx > x + PAD) {
                cx = x + PAD;
                cy += ch + 5;
            }
            if (draw) {
                boolean hv = over(mx, my, cx, cy, cw, ch);
                int col = color.applyAsInt(i);
                float k = hv("chip" + label + i, hv);
                Draw.rrect(g, cx, cy, cw, ch, 4, Draw.withAlpha(Draw.lerpColor(Theme.ROW, 0x333333, k), a));
                Draw.rrect(g, cx + 8, cy + ch / 2 - 3, 6, 6, 3, Draw.withAlpha(col, a));
                Draw.text(g, label, cx + 18, cy + 5.5f, 0.85f, Draw.withAlpha(Theme.TEXT, a));
                if (hv) tip = tipOf.apply(i);
            }
            cx += cw + 5;
        }
        return cy + ch - y;
    }

    /** Nom affiché, couleur et infobulle d'un cosmétique du profil. */
    private static String[] cosmetic(String slot, String id) {
        String label = switch (slot) {
            case "cape" -> "Cape";
            case "wings" -> "Wings";
            case "aura" -> "Aura";
            case "halo" -> "Head";
            case "pet" -> "Pet";
            case "back" -> "Back";
            case "shield" -> "Shield";
            default -> "Trail";
        };
        Cosmetics.Type t = switch (slot) {
            case "wings" -> Cosmetics.Type.WINGS;
            case "aura" -> Cosmetics.Type.AURA;
            case "halo" -> Cosmetics.Type.HALO;
            case "pet" -> Cosmetics.Type.PET;
            case "back" -> Cosmetics.Type.BACK;
            case "shield" -> Cosmetics.Type.SHIELD;
            default -> null;
        };
        if (t != null) {
            Cosmetics.Item it = Cosmetics.find(t, id);
            if (it != null) return new String[]{it.name(), String.valueOf(it.rarity().color), label + "  ·  " + it.rarity().label};
        }
        if (slot.equals("cape")) {
            var c = gg.aurora.Capes.byId(id);
            if (c != null) return new String[]{c.name(), String.valueOf(c.rarity().color), "Cape  ·  " + c.rarity().label};
            return new String[]{"Imported cape", String.valueOf(0xD7DCE5), "Cape  ·  Imported"};
        }
        return new String[]{label, String.valueOf(Theme.TEXT_DIM), label};
    }

    private long now() {
        return System.currentTimeMillis() - openedAt;
    }

    private void startEdit() {
        if (page == null || page.failed()) return;
        editing = true;
        Look l = page.look() == null ? PlayerPages.defaultLook() : page.look();
        bio = page.bio() == null ? "" : page.bio();
        caption = page.caption() == null ? "" : page.caption();
        status = l.status() == null ? "" : l.status();
        showDiscord = page.showDiscord();
        privateMode = l.privateMode();
        showcase = l.showcase();
        bgType = Math.max(0, java.util.Arrays.asList(PlayerPages.BG_TYPES).indexOf(l.bgType()));
        bg1 = l.bg1();
        bg2 = l.bg2();
        frame = Math.max(0, java.util.Arrays.asList(PlayerPages.FRAMES).indexOf(l.frame()));
        accent = l.accent() >= 0 ? l.accent() : Theme.accent();
        cardStyle = l.cardStyle();
        cardAlpha = l.cardAlpha();
        radius = l.radius();
        nameColor = l.nameColor();
        layout = l.layout();
        font = l.font();
        titleIdx = 0;
        for (int i = 0; i < page.badges().size(); i++) if (page.badges().get(i).id().equals(l.title())) titleIdx = i + 1;
        links.clear();
        links.putAll(l.links());

        editKey = null;
        editPanel.setRows(homeRows());
        draftAtStart = draftKey();
        click(1.1f);
    }

    private void upload(String kind) {
        reopenKey = editKey;
        PlayerPages.pickAndUpload(kind, err -> {
            say(err == null ? "Picture updated" : err, err != null);
            if (err == null) {
                boolean was = editing;
                page = null;
                if (was) reopenEditor = true;
            }
        });
    }

    private void remove(String kind) {
        PlayerPages.removeImage(kind, err -> {
            say(err == null ? "Picture removed" : err, err != null);
            if (err == null) page = null;
        });
    }

    private boolean reopenEditor;

    private void save() {
        Look l = look();
        PlayerPages.save(bio, PlayerPages.POSES[pose], caption, showDiscord, l, err -> {
            say(err == null ? "Profile saved" : err, err != null);
            if (err == null) page = null;
            else editing = true;
        });
        editing = false;
        editKey = null;
        editPanel.focus(null);
        Config.save();
        click(1.2f);
    }

    /**
     * Panneau de personnalisation, ouvert tout le temps en mode édition (comme Discord) : la liste de tout ce qu'on
     * peut changer, puis les réglages de l'élément choisi, avec un retour à la liste.
     */
    private void editDrawer(GuiGraphics g, int mx, int my, float a) {
        float e = Draw.clamp01(drawer.value);
        float dx = wx + ww - 8 - DRAWER_W * e, dy = bannerBottom + 8, dh = wy + wh - 12 - dy;
        Draw.rrect(g, dx, dy, DRAWER_W, dh, 10, Draw.withAlpha(Theme.TILE, 0.98f * a * e));
        Draw.ring(g, dx, dy, DRAWER_W, dh, 10, Draw.withAlpha(0xFFFFFF, 0.1f * a * e));
        chromeDraw = true;
        if (editKey == null) {
            Draw.text(g, Draw.title("Customize"), dx + 12, dy + 11 + CAP_ABOVE * 0.32f, 0.32f, Draw.withAlpha(Theme.TEXT, a * e));
        } else {
            String t = targetName(editKey);
            float bw = Draw.width(Draw.title(t), 0.32f) + 30, bx = dx + 6, by = dy + 6, bh = 20;
            boolean on = inside(mx, my, bx, by, bw, bh);
            float k = hv("drawerBack", on);
            Draw.rrect(g, bx, by, bw, bh, 6, Draw.withAlpha(0x272727, k * a * e));
            Draw.icon(g, Icons.ARROW_LEFT, bx + 11 - 1.5f * k, by + bh / 2, 9, Draw.withAlpha(Theme.TEXT, a * e));
            Draw.text(g, Draw.title(t), bx + 22, by + 5 + CAP_ABOVE * 0.32f, 0.32f, Draw.withAlpha(Theme.TEXT, a * e));
            hit(bx, by, bw, bh, () -> select(null));
            pointer |= on;
            tip = on ? "Back to all settings" : tip;
        }
        chromeDraw = false;
        navShown = navHover;
        navHover = null;
        editPanel.render(g, dx + 2, dy + 32, DRAWER_W - 4, dh - 34, mx, my, a * e);
    }

    /** Ligne de la liste du panneau survolée : sa zone s'allume sur l'aperçu (image suivante). */
    String navHover, navShown, pendingSelect;
    /** Bas de la bannière : le panneau commence là, à côté de l'identité, pour avoir plus de hauteur. */
    private float bannerBottom;

    /** Zones modifiables de cette image : x, y, w, h, clé, dans le corps (défilant) ou non. */
    private final List<Object[]> targets = new ArrayList<>();
    /** Élément en cours de modification, et le dernier (pour le titre du tiroir pendant qu'il se referme). */
    private String editKey, drawerKey;
    private String draftAtStart = "";
    /** Pendant le dessin de la barre d'enregistrement et du tiroir : leurs boutons restent cliquables. */
    private boolean chromeDraw;
    private String reopenKey;

    private void editable(String key, float x, float y, float w, float h, boolean body) {
        if (editing) targets.add(new Object[]{x, y, w, h, key, body});
    }

    /** Zone modifiable sous la souris : la plus petite qui la contient. */
    private String targetAt(double mx, double my) {
        String best = null;
        float area = Float.MAX_VALUE;
        for (Object[] t : targets) {
            float x = (float) t[0], y = (float) t[1], w = (float) t[2], h = (float) t[3];
            if ((boolean) t[5] && (my < bodyY || my >= bodyY + bodyH)) continue;
            if (inside(mx, my, x, y, w, h) && w * h < area) {
                area = w * h;
                best = (String) t[4];
            }
        }
        return best;
    }

    /** Contours des zones modifiables : discret au repos, net au survol, plein sur l'élément choisi. */
    private void editOverlays(GuiGraphics g, int mx, int my, float a, boolean body) {
        String over = drawerOpenAt(mx, my) ? null : targetAt(mx, my);
        for (Object[] t : targets) {
            if ((boolean) t[5] != body) continue;
            float x = (float) t[0], y = (float) t[1], w = (float) t[2], h = (float) t[3];
            String key = (String) t[4];
            boolean sel = key.equals(editKey), on = key.equals(over) || key.equals(navShown);
            float k = hv("edit" + key, on || sel);
            Draw.ring(g, x - 2, y - 2, w + 4, h + 4, 6, Draw.withAlpha(0xFFFFFF, (sel ? 0.9f : 0.1f + 0.45f * k) * a));
            if (on && !sel) {
                String lbl = "Edit";
                float cw = Draw.width(lbl, 0.78f) + 24, cx = x + w - cw - 4, cy = y + 4;
                Draw.rrect(g, cx, cy, cw, 15, 4, Draw.withAlpha(0xFFFFFF, k * a));
                Draw.icon(g, Icons.PENCIL, cx + 9, cy + 7.5f, 7, Draw.withAlpha(0x000000, k * a));
                Draw.text(g, lbl, cx + 16, cy + 4, 0.78f, Draw.withAlpha(0x000000, k * a));
            }
            if (on) pointer = true;
        }
    }

    private boolean drawerOpenAt(double mx, double my) {
        if (drawer.value < 0.5f) return false;
        float dx = wx + ww - 8 - DRAWER_W;
        return inside(mx, my, dx, bannerBottom + 8, DRAWER_W, wy + wh - 20 - bannerBottom);
    }

    /** Barre du bas en mode édition : état des changements, style de page, annuler, enregistrer. */
    private void saveBar(GuiGraphics g, float x, float y, float w, int mx, int my, float a) {
        chromeDraw = true;
        float h = 26;
        Draw.rrect(g, x, y, w, h, 6, Draw.withAlpha(0x0A0A0A, 0.96f * a));
        Draw.ring(g, x, y, w, h, 6, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        boolean dirty = !draftKey().equals(draftAtStart);
        float bx = x + w - 4;
        bx -= Draw.width("Save", 0.9f) + 34;
        pill(g, "barSave", bx, y + 4, "Save", Icons.CHECK, true, mx, my, a, this::save);
        bx -= Draw.width("Cancel", 0.9f) + 24 + 6;
        pill(g, "barCancel", bx, y + 4, "Cancel", null, false, mx, my, a, this::cancelEdit);
        String msg = dirty ? "You have unsaved changes" : "Click any part of your profile, or pick a setting on the right";
        Draw.text(g, fit(msg, 0.9f, bx - x - 26), x + 14, y + 9, 0.9f, Draw.withAlpha(dirty ? Theme.TEXT : Theme.TEXT_DIM, a));
        chromeDraw = false;
    }

    /** État du brouillon, pour savoir s'il reste des changements à enregistrer. */
    private String draftKey() {
        return look() + "|" + bio + "|" + caption + "|" + pose + "|" + showDiscord;
    }

    private void cancelEdit() {
        editing = false;
        editKey = null;
        editPanel.focus(null);
        click(0.9f);
    }

    /** Ouvre le tiroir sur un élément, avec seulement ses réglages. */
    private void select(String key) {
        if (key == null) {
            if (editKey == null) return;
            editKey = null;
            editPanel.setRows(homeRows());
            click(0.9f);
            return;
        }
        if (key.equals(editKey)) return;
        int t = switch (key) {
            case "picture" -> 0;
            case "skin", "skins", "cosmetics" -> 1;
            case "badges" -> 2;
            case "stats" -> 3;
            default -> tab;
        };
        if (t != tab) showTab(t);
        editKey = drawerKey = key;
        List<Rows.Row> rows = rowsFor(key);
        editPanel.setRows(rows);
        editPanel.focus(null);
        for (Rows.Row r : rows) {
            if (r instanceof Rows.TextField f) {
                editPanel.focus(f);
                break;
            }
        }
        click(1.1f);
    }

    static String targetName(String key) {
        return switch (key == null ? "" : key) {
            case "banner" -> "Banner";
            case "avatar" -> "Avatar frame";
            case "name" -> "Name & title";
            case "status" -> "Status";
            case "about" -> "Bio";
            case "connections" -> "Connections";
            case "skin" -> "Skin & layout";
            case "skins" -> "Skin history";
            case "cosmetics" -> "Cosmetics";
            case "badges" -> "Badges";
            case "picture" -> "Pictures";
            case "stats" -> "Stats";
            case "background" -> "Background";
            case "cards" -> "Cards";
            case "privacy" -> "Privacy";
            default -> "Theme";
        };
    }

    private Rows.Toggle showRow(String label, int flag) {
        return new Rows.Toggle(label, null, () -> (showcase & flag) != 0, v -> showcase = v ? showcase | flag : showcase & ~flag);
    }

    /** Couleurs proposées : celles de la DA d'abord, puis des teintes douces. */
    private static final int[] SWATCHES = {0x7B2FDE, 0xF27BD1, 0x5FD3F3, 0xF2545B, 0x5EE6A8, 0xF5B54A, 0x5865F2, 0xE8E6F2};
    private static final int[] NAME_SWATCHES = {-1, 0x7B2FDE, 0xC9A7FF, 0xF27BD1, 0x5FD3F3, 0xF2545B, 0x5EE6A8, 0xF5D58A, 0xBFE6FF};
    private static final int[] BG_SWATCHES = {0x3A1C6E, 0x0E1B3A, 0x3A120E, 0x0F2A1E, 0x2A1F0A, 0x2A2A2A, 0x3A0E2A, 0x0A2A2E};

    /** Thèmes en un clic : accent, fond, cartes, coins, couleur du nom. */
    private record Preset(String name, int accent, int bg1, int bg2, int cards, int alpha, int radius, int nameColor, int font) {}

    private static final Preset[] PRESETS = {
            new Preset("Paranoia", 0x7B2FDE, -1, -1, 0, 55, 0, -1, 0),
            new Preset("Gothic", 0xF4F4F6, 0x141416, 0x050506, 0, 55, 0, -1, 1),
            new Preset("Midnight", 0x5FD3F3, 0x0E1B3A, 0x05070D, 1, 60, 0, 0xBFE6FF, 0),
            new Preset("Ember", 0xF2545B, 0x3A120E, 0x0A0505, 0, 55, 1, 0xFFD9C2, 0),
            new Preset("Moss", 0x5EE6A8, 0x0F2A1E, 0x050A07, 2, 40, 0, -1, 0),
            new Preset("Gilded", 0xF5B54A, 0x2A1F0A, 0x080604, 0, 70, 0, 0xF5D58A, 0),
    };

    private int presetIndex() {
        for (int i = 0; i < PRESETS.length; i++) {
            Preset p = PRESETS[i];
            if (p.accent == accent && p.bg1 == bg1 && p.bg2 == bg2 && p.cards == cardStyle && p.alpha == cardAlpha && p.radius == radius && p.nameColor == nameColor && p.font == font)
                return i;
        }
        return -1;
    }

    private void applyPreset(int i) {
        Preset p = PRESETS[i];
        accent = p.accent;
        bg1 = p.bg1;
        bg2 = p.bg2;
        bgType = 1;
        cardStyle = p.cards;
        cardAlpha = p.alpha;
        radius = p.radius;
        nameColor = p.nameColor;
        font = p.font;
    }

    /** Mini page : fond, bannière, nom et deux cartes, pour voir un thème avant de le choisir. */
    private void miniPage(GuiGraphics g, float x, float y, float w, float h, int acc, int b1, int b2, int cards, int alpha, int rad, int name, float a) {
        int top = b1 < 0 ? Theme.PANEL : Draw.lerpColor(b1, 0x000000, 0.45f), bot = b1 < 0 ? Theme.PANEL : b2 < 0 ? Theme.PANEL : Draw.lerpColor(b2, 0x000000, 0.45f);
        g.fillGradient(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h), Draw.withAlpha(top, a), Draw.withAlpha(bot, a));
        Draw.rrect(g, x, y, w, h * 0.3f, 0, Draw.withAlpha(acc, a));
        Draw.rrect(g, x + 4, y + h * 0.3f - 4, 8, 8, 2, Draw.withAlpha(0x0A0A0A, a));
        Draw.rrect(g, x + 15, y + h * 0.3f + 1, Math.min(22, w * 0.35f), 2.5f, 1, Draw.withAlpha(name < 0 ? Theme.TEXT : name, a));
        float cy = y + h * 0.3f + 7, cw = (w - 11) / 2, ch = h - (cy - y) - 3, r = new float[]{1, 2.5f, 4}[Math.max(0, Math.min(2, rad))];
        float op = alpha / 100f;
        for (int c = 0; c < 2; c++) {
            float cx = x + 4 + c * (cw + 3);
            switch (cards) {
                case 1 -> Draw.rrect(g, cx, cy, cw, ch, r, Draw.withAlpha(Theme.ROW, (0.5f + 0.5f * op) * a));
                case 2 -> Draw.ring(g, cx, cy, cw, ch, r, Draw.withAlpha(acc, (0.3f + 0.5f * op) * a));
                case 3 -> {
                }
                default -> Draw.rrect(g, cx, cy, cw, ch, r, Draw.withAlpha(Theme.TILE, (0.6f + 0.4f * op) * a));
            }
            Draw.rrect(g, cx + 3, cy + 3, cw * 0.5f, 2, 1, Draw.withAlpha(0xFFFFFF, 0.5f * a));
        }
    }

    /** Liste de tout ce qu'on peut changer, rangée comme la page. */
    private List<Rows.Row> homeRows() {
        List<Rows.Row> rows = new ArrayList<>();
        rows.add(new Group("Profile"));
        rows.add(new Nav(this, "banner", Icons.IMAGE, () -> page.banner() != null ? "Image" : "Color"));
        rows.add(new Nav(this, "avatar", Icons.PERSON, () -> PlayerPages.FRAME_NAMES[frame]));
        rows.add(new Nav(this, "name", Icons.PENCIL, () -> titleIdx > 0 && titleIdx <= page.badges().size() ? page.badges().get(titleIdx - 1).name() : "No title"));
        rows.add(new Nav(this, "status", Icons.CLOCK, () -> status.isBlank() ? "Empty" : status));
        rows.add(new Nav(this, "about", Icons.INFO, () -> bio.isBlank() ? "Empty" : bio));
        rows.add(new Nav(this, "connections", Icons.GLOBE, () -> links.size() + (page.discord() != null && showDiscord ? 1 : 0) + " linked"));
        rows.add(new Nav(this, "picture", Icons.IMAGE, () -> hasPictures() ? "Added" : "None"));
        rows.add(new Group("Showcase"));
        rows.add(new Nav(this, "skin", Icons.CAPE, () -> PlayerPages.POSE_NAMES[pose] + ", " + (layout == 1 ? "right" : "left")));
        rows.add(new Nav(this, "skins", Icons.LAYERS, () -> (showcase & Look.SHOW_SKINS) != 0 ? "Shown" : "Hidden"));
        rows.add(new Nav(this, "cosmetics", Icons.SPARKLES, () -> (showcase & Look.SHOW_COSMETICS) != 0 ? "Shown" : "Hidden"));
        rows.add(new Nav(this, "badges", Icons.STAR, () -> (showcase & Look.SHOW_BADGES) != 0 ? "Shown" : "Hidden"));
        rows.add(new Nav(this, "stats", Icons.GAUGE, () -> (showcase & Look.SHOW_STATS) != 0 ? "Shown" : "Hidden"));
        rows.add(new Group("Style"));
        rows.add(new Nav(this, "theme", Icons.PALETTE, () -> {
            int i = presetIndex();
            return i < 0 ? "Custom" : PRESETS[i].name();
        }));
        rows.add(new Nav(this, "background", Icons.MONITOR, () -> bgIndex() == 0 ? "Default" : new String[]{"", "Color", "Gradient", "Image"}[bgIndex()]));
        rows.add(new Nav(this, "cards", Icons.GRID_M, () -> Look.CARD_STYLES[cardStyle] + ", " + Look.RADII[radius]));
        rows.add(new Nav(this, "privacy", Icons.LOCK, () -> privateMode ? "Friends" : "Everyone"));
        return rows;
    }

    /** 0 défaut, 1 couleur, 2 dégradé, 3 image. */
    private int bgIndex() {
        if (bgType == 2) return 3;
        return bg1 < 0 ? 0 : bgType == 0 ? 1 : 2;
    }

    private void setBg(int i) {
        switch (i) {
            case 0 -> {
                bgType = 1;
                bg1 = -1;
                bg2 = -1;
            }
            case 1 -> {
                bgType = 0;
                if (bg1 < 0) bg1 = Draw.lerpColor(accent, 0x000000, 0.55f);
            }
            case 2 -> {
                bgType = 1;
                if (bg1 < 0) bg1 = Draw.lerpColor(accent, 0x000000, 0.55f);
                if (bg2 < 0) bg2 = 0x07070A;
            }
            default -> {
                bgType = 2;
                if (page.look() == null || page.look().background() == null) upload("background");
            }
        }
    }

    /** Réglages de l'élément choisi : des vignettes qui montrent le résultat, la saisie fine en dessous. */
    private List<Rows.Row> rowsFor(String key) {
        List<Rows.Row> rows = new ArrayList<>();
        switch (key) {
            case "banner" -> {
                rows.add(new Rows.Button(page.banner() == null ? "Upload a banner" : "Replace banner", "PNG or GIF, 512 KB, 24 frames", Icons.IMAGE, () -> upload("banner")));
                if (page.banner() != null) rows.add(new Rows.Button("Remove banner", null, Icons.TRASH, () -> remove("banner")));
                rows.add(new Palette(page.banner() == null ? "Banner color" : "Banner color (without image)", SWATCHES, () -> accent, v -> accent = v));
                rows.add(new Rows.ColorRow("Custom color", () -> accent, v -> accent = v));
            }
            case "avatar" -> rows.add(new Tiles("Frame", PlayerPages.FRAME_NAMES, 52, 58, () -> frame, i -> frame = i, (g, i, x, y, w, h, a) -> {
                float s = Math.min(26, h - 10), fx = x + (w - s) / 2, fy = y + (h - s) / 2 + 1;
                avatarFrame(g, PlayerPages.FRAMES[i], fx, fy, s, a);
                Draw.rrect(g, fx + 2, fy + 2, s - 4, s - 4, 4, Draw.withAlpha(0x0A0A0A, a));
                if (shownSkin != null) PlayerFaceRenderer.draw(g, shownSkin, Math.round(fx + 4), Math.round(fy + 4), Math.round(s - 8));
            }));
            case "name" -> {
                rows.add(new Tiles("Font (name and bio)", new String[]{"Normal", "Gothic"}, 70, 40, () -> font, i -> font = i, (g, i, x, y, w, h, a) ->
                        Draw.centered(g, i == 0 ? Draw.title("Ab") : Draw.gothic("Ab"), x + w / 2, y + h / 2 + 2, 0.45f, Draw.withAlpha(Theme.TEXT, a))));
                rows.add(new Palette("Name color", NAME_SWATCHES, () -> nameColor, v -> nameColor = v));
                rows.add(new Rows.ColorRow("Custom color", () -> nameColor < 0 ? Theme.TEXT : nameColor, v -> nameColor = v));
                String[] titles = new String[page.badges().size() + 1];
                titles[0] = "None";
                for (int i = 0; i < page.badges().size(); i++) titles[i + 1] = page.badges().get(i).name();
                rows.add(new Tiles(page.badges().isEmpty() ? "Title (earn badges to unlock)" : "Title, from your badges", titles, 80, 34, () -> titleIdx, i -> titleIdx = i,
                        (g, i, x, y, w, h, a) -> {
                            if (i == 0) return;
                            Badge b = page.badges().get(i - 1);
                            float cw = Math.min(w - 4, Draw.width(b.name(), 0.7f) + 10), cx = x + (w - cw) / 2;
                            Draw.rrect(g, cx, y + 2, cw, 11, 5.5f, Draw.withAlpha(b.color(), 0.2f * a));
                            Draw.rrect(g, cx + 4, y + 6.5f, 3, 3, 1.5f, Draw.withAlpha(b.color(), a));
                        }));
            }
            case "status" -> rows.add(new Rows.TextField("Status", "What are you up to", 48, () -> status, v -> status = v));
            case "about" -> rows.add(new Rows.TextField("Bio", "A few words about you", 160, () -> bio, v -> bio = v));
            case "connections" -> {
                if (page.discord() == null) rows.add(new Rows.Button("Link Discord", "Opens Discord in the browser, then save", Icons.FRIENDS, gg.aurora.Friends::linkDiscord));
                else {
                    rows.add(new Rows.Toggle("Show Discord", "Everyone sees your Discord name and badges", () -> showDiscord, v -> showDiscord = v));
                    rows.add(new Rows.Button("Unlink Discord", null, Icons.TRASH, () -> {
                        gg.aurora.Friends.unlinkDiscord();
                        say("Discord unlinked", false);
                        cancelEdit();
                        polling = true;
                        lastPoll = time();
                        PlayerPages.refresh(key);
                    }));
                }
                for (int i = 0; i < PlayerPages.LINK_SITES.length; i++) {
                    String site = PlayerPages.LINK_SITES[i];
                    rows.add(new Rows.TextField(PlayerPages.LINK_NAMES[i], "Username", 30, () -> links.getOrDefault(site, ""), v -> {
                        if (v.isBlank()) links.remove(site);
                        else links.put(site, v.trim());
                    }));
                }
            }
            case "skin" -> {
                rows.add(new Tiles("Skin side", new String[]{"Left", "Right"}, 70, 46, () -> layout, i -> layout = i, (g, i, x, y, w, h, a) -> {
                    float sw = w * 0.32f, sx = i == 0 ? x : x + w - sw, cx = i == 0 ? x + sw + 3 : x, cw = w - sw - 3;
                    Draw.rrect(g, sx, y, sw, h, 2, Draw.withAlpha(accent, 0.7f * a));
                    Draw.rrect(g, cx, y, cw, h * 0.45f, 2, Draw.withAlpha(0xFFFFFF, 0.14f * a));
                    Draw.rrect(g, cx, y + h * 0.55f, cw, h * 0.45f, 2, Draw.withAlpha(0xFFFFFF, 0.14f * a));
                }));
                rows.add(new Tiles("Pose", PlayerPages.POSE_NAMES, 52, 22, () -> pose, i -> pose = i, (g, i, x, y, w, h, a) -> {}));
            }
            case "skins" -> rows.add(showRow("Show skin history", Look.SHOW_SKINS));
            case "cosmetics" -> rows.add(showRow("Show cosmetics", Look.SHOW_COSMETICS));
            case "badges" -> rows.add(showRow("Show badges", Look.SHOW_BADGES));
            case "stats" -> rows.add(showRow("Show stats", Look.SHOW_STATS));
            case "picture" -> {
                String free = freePicture();
                if (free != null) rows.add(new Rows.Button("Add a picture", "PNG or GIF, 512 KB", Icons.IMAGE, () -> upload(free)));
                int n = 1;
                for (String kind : PlayerPages.GALLERY) {
                    if (page.picture(kind) != null) rows.add(new Rows.Button("Remove picture " + n++, null, Icons.TRASH, () -> remove(kind)));
                }
                rows.add(new Rows.TextField("Caption", "Under the first picture", 60, () -> caption, v -> caption = v));
            }
            case "background" -> {
                rows.add(new Tiles("Style", new String[]{"Default", "Color", "Gradient", "Image"}, 40, 46, this::bgIndex, this::setBg, (g, i, x, y, w, h, a) -> {
                    int c1 = bg1 < 0 ? Draw.lerpColor(accent, 0x000000, 0.55f) : Draw.lerpColor(bg1, 0x000000, 0.45f);
                    int c2 = bg2 < 0 ? 0x07070A : Draw.lerpColor(bg2, 0x000000, 0.45f);
                    switch (i) {
                        case 0 -> Draw.rrect(g, x, y, w, h, 3, Draw.withAlpha(Theme.PANEL, a));
                        case 1 -> Draw.rrect(g, x, y, w, h, 3, Draw.withAlpha(c1, a));
                        case 2 -> g.fillGradient(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h), Draw.withAlpha(c1, a), Draw.withAlpha(c2, a));
                        default -> {
                            Draw.rrect(g, x, y, w, h, 3, Draw.withAlpha(0x1E1E1E, a));
                            Draw.icon(g, Icons.IMAGE, x + w / 2, y + h / 2, 10, Draw.withAlpha(Theme.TEXT_DIM, a));
                        }
                    }
                    Draw.ring(g, x, y, w, h, 3, Draw.withAlpha(0xFFFFFF, 0.08f * a));
                }));
                rows.add(new Palette("Color", BG_SWATCHES, () -> bg1, v -> {
                    bg1 = v;
                    if (bgType == 2) bgType = 1;
                }));
                rows.add(new Rows.ColorRow("Custom color", () -> bg1 < 0 ? Theme.PANEL : bg1, v -> bg1 = v));
                rows.add(new Rows.ColorRow("Gradient end", () -> bg2 < 0 ? 0x07070A : bg2, v -> bg2 = v));
                if (page.look() != null && page.look().background() != null)
                    rows.add(new Rows.Button("Replace image", "PNG or GIF, 512 KB", Icons.IMAGE, () -> upload("background")));
            }
            case "cards" -> {
                rows.add(new Tiles("Card style", Look.CARD_STYLES, 40, 44, () -> cardStyle, i -> cardStyle = i, (g, i, x, y, w, h, a) -> {
                    float r = new float[]{2, 4, 6}[Math.max(0, Math.min(2, radius))];
                    switch (i) {
                        case 1 -> Draw.rrect(g, x + 2, y + 2, w - 4, h - 4, r, Draw.withAlpha(Theme.ROW, a));
                        case 2 -> Draw.ring(g, x + 2, y + 2, w - 4, h - 4, r, Draw.withAlpha(accent, 0.8f * a));
                        case 3 -> {
                        }
                        default -> Draw.rrect(g, x + 2, y + 2, w - 4, h - 4, r, Draw.withAlpha(Theme.TILE, a));
                    }
                    Draw.rrect(g, x + 6, y + 6, (w - 12) * 0.6f, 2, 1, Draw.withAlpha(0xFFFFFF, 0.6f * a));
                    Draw.rrect(g, x + 6, y + 11, (w - 12) * 0.4f, 2, 1, Draw.withAlpha(0xFFFFFF, 0.3f * a));
                }));
                rows.add(new Tiles("Corners", Look.RADII, 50, 40, () -> radius, i -> radius = i, (g, i, x, y, w, h, a) -> {
                    float s = Math.min(w, h) - 4, r = new float[]{1.5f, 5, 9}[i];
                    Draw.ring(g, x + (w - s) / 2, y + (h - s) / 2, s, s, r, Draw.withAlpha(0xFFFFFF, 0.7f * a));
                }));
                rows.add(new Rows.Slider("Card opacity", null, 0, 100, 5, () -> cardAlpha, v -> cardAlpha = (int) Math.round(v), v -> Math.round(v) + " %"));
            }
            case "privacy" -> rows.add(new Tiles("Who can see your profile", new String[]{"Everyone", "Friends only"}, 70, 40, () -> privateMode ? 1 : 0,
                    i -> privateMode = i == 1, (g, i, x, y, w, h, a) ->
                    Draw.icon(g, i == 0 ? Icons.GLOBE : Icons.LOCK, x + w / 2, y + h / 2, 11, Draw.withAlpha(Theme.TEXT, a))));
            default -> {
                rows.add(new Tiles("Themes", java.util.Arrays.stream(PRESETS).map(Preset::name).toArray(String[]::new), 54, 52, this::presetIndex, this::applyPreset,
                        (g, i, x, y, w, h, a) -> {
                            Preset p = PRESETS[i];
                            miniPage(g, x, y, w, h, p.accent, p.bg1, p.bg2, p.cards, p.alpha, p.radius, p.nameColor, a);
                        }));
                rows.add(new Palette("Accent", SWATCHES, () -> accent, v -> accent = v));
                rows.add(new Rows.ColorRow("Custom accent", () -> accent, v -> accent = v));
            }
        }
        return rows;
    }


    private static String playtime(int minutes) {
        if (minutes < 60) return minutes + " min";
        int h = minutes / 60;
        return h < 100 ? h + " h " + (minutes % 60 > 0 ? minutes % 60 + " min" : "") : h + " h";
    }

    private static String ago(long t) {
        long s = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        if (s < 3600) return Math.max(1, s / 60) + " min ago";
        if (s < 86400) return s / 3600 + " h ago";
        return s / 86400 + " d ago";
    }

    private static List<String> wrap(String text, float max, float scale, int maxLines, boolean gothic) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split("\\s+")) {
            String cand = line.isEmpty() ? word : line + " " + word;
            if ((gothic ? Draw.width(Draw.gothic(cand), scale) : Draw.width(cand, scale)) > max && !line.isEmpty()) {
                out.add(line.toString());
                line = new StringBuilder(word);
                if (out.size() == maxLines - 1) break;
            } else line = new StringBuilder(cand);
        }
        if (!line.isEmpty() && out.size() < maxLines) out.add(gothic ? line.toString() : fit(line.toString(), scale, max));
        return out;
    }

    @Override
    public void tick() {
        super.tick();
        if (reopenEditor && page != null && !page.failed()) {
            reopenEditor = false;
            startEdit();
            if (reopenKey != null) select(reopenKey);
        }
    }

    @Override
    protected boolean clickPage(double mx, double my) {
        mouseDown = true;
        downX = (float) mx;
        downY = (float) my;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Object[] h = hits.get(i);
            if (inside(mx, my, (float) h[0], (float) h[1], (float) h[2], (float) h[3])) {
                ((Runnable) h[4]).run();
                return true;
            }
        }
        if (editing) {
            if (drawerOpenAt(mx, my)) {
                editPanel.click(mx, my);
                return true;
            }
            select(targetAt(mx, my));
            return true;
        }
        if (inside(mx, my, skinX, skinY, skinW, skinH) && my >= bodyY && my < bodyY + bodyH) {
            draggingSkin = true;
            return true;
        }
        return false;
    }

    @Override
    protected boolean onDragged(MouseButtonEvent event, double dx, double dy) {
        if (editing && editPanel.drag(event.x(), event.y())) return true;
        if (draggingSkin) {
            yaw.target += (float) dx * 2.2f;
            return true;
        }
        return super.onDragged(event, dx, dy);
    }

    @Override
    protected boolean onReleased(MouseButtonEvent event) {
        editPanel.release();
        draggingSkin = false;
        mouseDown = false;
        return super.onReleased(event);
    }

    @Override
    protected boolean onScrolled(double mx, double my, double sx, double sy) {
        if (editing && drawerOpenAt(mx, my)) return editPanel.scroll(mx, my, sy);
        boolean left = cur != null && cur.layout() == 1 ? mx >= leftEdge : mx < leftEdge + 16 + Math.max(150, Math.min(230, (ww - 32) * 0.36f));
        if (left) ltarget -= (float) sy * 30;
        else scrollTarget -= (float) sy * 30;
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (editing && event.isAllowedChatCharacter() && editPanel.charTyped(event.codepointAsString())) return true;
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (editing) {
            if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
                if (editPanel.focused() != null) editPanel.focus(null);
                else if (editKey != null) select(null);
                else cancelEdit();
                return true;
            }
            if (editPanel.keyPressed(event.key(), event.modifiers())) return true;
        }
        return super.keyPressed(event);
    }

    public String debugKey = "about";

    public void debugEdit() {
        if (page != null && !page.failed()) {
            startEdit();
            select(debugKey);
        }
    }

    public void debugTab(int t) {
        tab = t;
    }

    public void debugPose(int p) {
        pose = p;
    }

    public void debugSetBio(String b) {
        bio = b;
        caption = "Edited in dev";
        showDiscord = true;
        status = "Grinding crystal PvP";
        bgType = 1;
        bg1 = 0x3A1C6E;
        bg2 = 0x0B0A14;
        frame = 4;
        accent = 0x5EE6A8;
        cardStyle = 2;
        cardAlpha = 40;
        radius = 2;
        links.put("youtube", "paranoiaclient");
        links.put("twitch", "paranoia");
    }

    public void debugSave() {
        if (editing) save();
    }
}