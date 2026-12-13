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
 * Page de joueur : fond choisi (couleur, dégradé ou image) sur toute la fenêtre, en-tête avec avatar encadré,
 * nom, titre, statut, liens ; colonne gauche (vitrine, bio, cosmétiques, skins), colonne droite (skin 3D et
 * poses, statistiques, badges, Discord). Sa propre page s'édite dans un tiroir avec aperçu en direct.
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

    // ---- édition (brouillon affiché en direct)
    private boolean editing;
    private String bio = "", caption = "", status = "";
    private boolean showDiscord, privateMode;
    private int bgType = 1, bg1 = -1, bg2 = -1, frame = 1, titleIdx, showcase = 15, accent = -1, cardStyle, cardAlpha = 55, radius = 1, nameColor = -1, layout;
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
        // en mode édition, un clic choisit ce qu'on modifie : seuls la barre et le tiroir gardent leurs boutons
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

    // ======================================================================= apparence (page ou brouillon)

    private Look look() {
        if (!editing || page == null) return page == null || page.look() == null ? PlayerPages.defaultLook() : page.look();
        String title = titleIdx <= 0 || titleIdx > page.badges().size() ? null : page.badges().get(titleIdx - 1).id();
        return new Look(PlayerPages.BG_TYPES[bgType], bg1, bg2, page.look() == null ? null : page.look().background(),
                PlayerPages.FRAMES[frame], title, status, new LinkedHashMap<>(links), privateMode, showcase, accent, cardStyle, cardAlpha, radius,
                nameColor, layout);
    }

    // ======================================================================= rendu

    /** Bas de l'en-tête (bannière, identité) : le corps et le tiroir d'édition commencent dessous. */
    private float headBottom;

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
        header(g, l, mx, my, a);
        backButton(g, mx, my, a);

        // ---- corps : deux colonnes qui défilent ensemble (apparence à gauche comme NameMC, identité à droite)
        float drawerW = DRAWER_W * Draw.clamp01(drawer.value);
        float barH = editing ? 34 : 0;
        bodyY = headBottom + 14;
        bodyH = wy + wh - 14 - barH - bodyY;
        float x0 = wx + 16, full = ww - 32 - drawerW;
        float lw = Math.max(140, Math.min(210, full * 0.33f)), rw = full - lw - GAP;
        // côté du skin choisi par le joueur : à gauche (NameMC) ou à droite
        boolean flip = l.layout() == 1;
        float lx = flip ? x0 + rw + GAP : x0, rx = flip ? x0 : x0 + lw + GAP;
        scroll.update(dt, scrollTarget);
        g.enableScissor((int) x0 - 4, (int) bodyY, (int) (x0 + full + 4), (int) (bodyY + bodyH));
        float y0 = bodyY - scroll.value;
        float lh = leftColumn(g, l, lx, y0, lw, mx, my, a);
        float rh = rightColumn(g, l, rx, y0, rw, mx, my, a);
        if (editing) editOverlays(g, mx, my, a, true);
        g.disableScissor();
        float content = Math.max(lh, rh);
        scrollTarget = Math.max(0, Math.min(Math.max(0, content - bodyH), scrollTarget));
        if (content > bodyH) {
            float sbH = Math.max(14, bodyH * bodyH / content), by = bodyY + (bodyH - sbH) * (scroll.value / Math.max(1, content - bodyH));
            Draw.rrect(g, x0 + full + 5, by, 2, sbH, 1, Draw.withAlpha(0xFFFFFF, 0.2f * a));
        }
        if (editing) {
            editOverlays(g, mx, my, a, false);
            saveBar(g, x0, wy + wh - 12 - 26, full, mx, my, a);
        }
        if (drawer.value > 0.01f) editDrawer(g, mx, my, a);

        // infobulle : après 400 ms immobile sur le même élément, puis fondu de 100 ms
        if (!java.util.Objects.equals(tip, shownTip)) {
            shownTip = tip;
            tipSince = time();
        }
        float te = animated() ? Draw.clamp01((time() - tipSince - Motion.TIP_DELAY) / 0.1f) : 1;
        if (tip != null && te > 0) {
            float tw = Draw.width(tip, 0.8f) + 14, tx = Math.min(mx + 10, wx + ww - tw - 4), ty = my + 12 + (1 - te) * 3;
            Draw.rrect(g, tx, ty, tw, 15, 7.5f, Draw.withAlpha(0x0A0A0A, 0.96f * te));
            Draw.ring(g, tx, ty, tw, 15, 7.5f, Draw.withAlpha(0xFFFFFF, 0.12f * te));
            Draw.text(g, tip, tx + 7, ty + 4, 0.8f, Draw.withAlpha(Theme.TEXT, te));
        }
        if (flash != null && time() - flashAt < 2.4f) {
            float e = Draw.clamp01(Math.min((time() - flashAt) * 6, (2.4f - (time() - flashAt)) * 4));
            float fw = Draw.width(flash, 0.9f) + 24, fx = wx + (ww - fw) / 2, fy = wy + wh - 28 - (editing ? 34 : 0) + (1 - e) * 6;
            Draw.rrect(g, fx, fy, fw, 17, 8.5f, Draw.withAlpha(flashError ? 0x3A1C22 : 0xFFFFFF, 0.97f * e));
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
        Draw.rrect(g, bx, by, bw, bh, bh / 2, Draw.withAlpha(Draw.lerpColor(0x000000, 0x272727, k), (0.45f + 0.5f * k) * a));
        // la flèche recule un peu au survol : elle dit où mène le bouton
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
            Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(Draw.lerpColor(0xFFFFFF, 0xDADADA, k), a));
        } else {
            Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(Draw.lerpColor(0x272727, 0x333333, k), 0.95f * a));
            Draw.ring(g, x, y, w, h, h / 2, Draw.withAlpha(0xFFFFFF, (0.14f + 0.16f * k) * a));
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

    /** Actions à droite de l'identité : éditer / enregistrer (sa page), aimer (celle d'un autre). */
    private void actions(GuiGraphics g, float right, float y, int mx, int my, float a) {
        float x = right;
        if (mine()) {
            if (editing) {
                x -= Draw.width("Save", 0.9f) + 34;
                button(g, x, y, "Save", Icons.CHECK, true, mx, my, a, this::save);
                x -= Draw.width("Cancel", 0.9f) + 24 + 6;
                button(g, x, y, "Cancel", null, false, mx, my, a, () -> {
                    editing = false;
                    editPanel.focus(null);
                    click(0.9f);
                });
            } else {
                x -= Draw.width("Edit profile", 0.9f) + 34;
                button(g, x, y, "Edit profile", Icons.PENCIL, true, mx, my, a, this::startEdit);
            }
        } else {
            String l = String.valueOf(page.likes());
            float lw = Draw.width(l, 0.9f) + 34, h = 18;
            x -= lw;
            boolean on = inside(mx, my, x, y, lw, h), liked = page.liked();
            float k = hv("like", on), p = pr("like", x, y, lw, h);
            likePop.update(dt, 0);
            squeeze(g, x + lw / 2, y + h / 2, 1 - 0.04f * p);
            Draw.rrect(g, x, y, lw, h, h / 2, Draw.withAlpha(liked ? 0xFFFFFF : Draw.lerpColor(0x272727, 0x333333, k), 0.95f * a));
            if (!liked) Draw.ring(g, x, y, lw, h, h / 2, Draw.withAlpha(0xFFFFFF, (0.14f + 0.16f * k) * a));
            // le cœur bondit quand on aime : la réponse se voit là où on a cliqué
            float hs = 9 * (1 + 0.35f * likePop.value);
            Draw.icon(g, liked ? Icons.HEART_FILL : Icons.HEART, x + 14, y + h / 2, hs, Draw.withAlpha(liked ? 0xE2466A : Theme.TEXT, a));
            Draw.text(g, l, x + 22, y + 5.5f, 0.9f, Draw.withAlpha(liked ? 0x000000 : Theme.TEXT, a));
            g.pose().popMatrix();
            Page p0 = page;
            hit(x, y, lw, h, () -> {
                click(p0.liked() ? 0.9f : 1.3f);
                if (!p0.liked()) likePop.velocity += 14;
                PlayerPages.like(p0.uuid(), err -> {
                    if (err != null) say(err, true);
                    page = null;
                });
            });
            boolean hv = on;
            pointer |= hv;
        }
    }

    /**
     * En-tête : bannière pleine largeur (image du joueur, sinon un aplat de son accent, comme le bloc violet de la
     * DA), tête qui la chevauche, nom en police titre, titre, statut, présence et liens, actions à droite.
     */
    private void header(GuiGraphics g, Look l, int mx, int my, float a) {
        float bh = Math.max(64, Math.min(96, wh * 0.21f));
        bannerBottom = wy + bh;
        Anim banner = PlayerPages.pageImage(page, "banner");
        boolean has = banner != null && !banner.failed() && !banner.frames().isEmpty();
        g.enableScissor((int) wx, (int) wy, (int) Math.ceil(wx + ww), (int) (wy + bh));
        if (has) {
            float k = Math.max(ww / banner.w(), bh / banner.h()), iw = banner.w() * k, ih = banner.h() * k;
            Draw.image(g, banner.at(now()), wx + (ww - iw) / 2, wy + (bh - ih) / 2, iw, ih, banner.w(), banner.h(), 0, 0, banner.w(), banner.h(),
                    Draw.withAlpha(0xFFFFFF, a));
        } else {
            Draw.rrect(g, wx, wy, ww, bh + 20, 10, Draw.withAlpha(acc(), a));
            // le fantôme du studio, coupé par la bannière (comme la carte CLIENT. du menu principal)
            float gs = bh * 1.5f;
            Draw.image(g, GHOST, wx + ww - gs * 0.9f, wy + bh * 0.12f, gs, gs, 256, 256, 0, 0, 256, 256, Draw.withAlpha(0xFFFFFF, 0.16f * a));
            if (mine() && !editing) Draw.text(g, "Add a banner in Edit profile", wx + ww - 14 - Draw.width("Add a banner in Edit profile", 0.78f), wy + bh - 14, 0.78f,
                    Draw.withAlpha(Theme.on(acc()), 0.7f * a));
        }
        g.disableScissor();
        editable("banner", wx, wy, ww, bh, false);

        // tête : découpée dans la surface, elle chevauche la bannière
        float as = 58, ax = wx + 18, ay = wy + bh - as * 0.45f;
        // la tête arrive un peu après la bannière, en grandissant légèrement
        float he = Motion.enter(time() - 0.04f, 0);
        squeeze(g, ax + as / 2, ay + as / 2, 0.92f + 0.08f * he);
        Draw.rrect(g, ax - 4, ay - 4, as + 8, as + 8, 14, Draw.withAlpha(Theme.PANEL, a));
        avatarFrame(g, l.frame(), ax, ay, as, a);
        Draw.rrect(g, ax + 3, ay + 3, as - 6, as - 6, 6, Draw.withAlpha(0x0A0A0A, a));
        if (shownSkin != null) PlayerFaceRenderer.draw(g, shownSkin, Math.round(ax + 6), Math.round(ay + 6), Math.round(as - 12));
        if (page.online()) {
            Draw.rrect(g, ax + as - 9, ay + as - 9, 13, 13, 6.5f, Draw.withAlpha(Theme.PANEL, a));
            Draw.rrect(g, ax + as - 6, ay + as - 6, 7, 7, 3.5f, Draw.withAlpha(0x5EE6A8, a));
        }
        g.pose().popMatrix();
        editable("avatar", ax - 2, ay - 2, as + 4, as + 4, false);

        // identité
        float tx = ax + as + 14, ny = wy + bh + 7, nameScale = 0.56f;
        float right = wx + ww - 14 - DRAWER_W * Draw.clamp01(drawer.value);
        if (!editing) actions(g, right, wy + bh + 8, mx, my, a);
        Draw.text(g, Draw.title(page.name()), tx, ny + CAP_ABOVE * nameScale, nameScale, Draw.withAlpha(l.nameColor() >= 0 ? l.nameColor() : Theme.TEXT, a));
        float nx = tx + Draw.width(Draw.title(page.name()), nameScale) + 8;
        Badge title = null;
        if (l.title() != null) for (Badge b : page.badges()) if (b.id().equals(l.title())) title = b;
        if (title != null) {
            float cw = Draw.width(title.name(), 0.78f) + 14;
            Draw.rrect(g, nx, ny + 1, cw, 13, 6.5f, Draw.withAlpha(title.color(), 0.18f * a));
            Draw.text(g, title.name(), nx + 7, ny + 4, 0.78f, Draw.withAlpha(title.color(), a));
            nx += cw;
        } else if (editing) {
            float cw = Draw.width("Add a title", 0.78f) + 14;
            Draw.rrect(g, nx, ny + 1, cw, 13, 6.5f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
            Draw.text(g, "Add a title", nx + 7, ny + 4, 0.78f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            nx += cw;
        }
        editable("name", tx - 4, ny - 3, nx - tx + 8, CAP * nameScale + 6, false);
        boolean noStatus = l.status() == null || l.status().isBlank();
        String st = noStatus ? (editing ? "Add a status" : "") : l.status();
        float lineY = ny + CAP * nameScale + 9;
        if (!st.isEmpty()) {
            Draw.text(g, fit(st, 0.95f, right - tx - 120), tx, lineY, 0.95f, Draw.withAlpha(noStatus ? Theme.TEXT_MUTED : Theme.TEXT_DIM, a));
            editable("status", tx - 4, lineY - 4, Math.max(120, Draw.width(st, 0.95f)) + 8, 16, false);
            lineY += 15;
        }
        String presence = page.online() ? "Online" : page.lastSeen() > 0 ? "Seen " + ago(page.lastSeen()) : "Offline";
        String info = presence + "  ·  " + page.views() + (page.views() == 1 ? " view" : " views")
                + "  ·  " + page.likes() + (page.likes() == 1 ? " like" : " likes");
        Draw.text(g, fit(info, 0.8f, right - tx), tx, lineY, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        lineY += 11;
        headBottom = Math.max(ay + as + 4, lineY);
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
                Draw.ring(g, x, y, s, s, 8, Draw.withAlpha(acc(), a));
                Draw.ring(g, x - 3, y - 3, s + 6, s + 6, 10, Draw.withAlpha(0xFFFFFF, 0.45f * a));
            }
            case "gold" -> {
                Draw.rrect(g, x - 2, y - 2, s + 4, s + 4, 9, Draw.withAlpha(0xC8963E, a));
                Draw.rrect(g, x - 1, y - 1, s + 2, s + 2, 8.5f, Draw.withAlpha(0xF5D27A, a));
                Draw.rrect(g, x + 1, y + 1, s - 2, s - 2, 7, Draw.withAlpha(0x0A0A0A, a));
            }
            case "neon" -> {
                Draw.glow(g, x, y, s, s, 8, Draw.withAlpha(acc(), 0.35f * pulse * a));
                Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 9, Draw.withAlpha(Draw.lerpColor(acc(), 0xFFFFFF, 0.3f), a));
            }
            case "frost" -> {
                Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 9, Draw.withAlpha(0xBFE6FF, a));
                for (int i = 0; i < 4; i++) {
                    float cx = i % 2 == 0 ? x - 2 : x + s - 4, cy = i < 2 ? y - 2 : y + s - 4;
                    Draw.rrect(g, cx, cy, 6, 6, 1.5f, Draw.withAlpha(0xE8F6FF, a));
                }
            }
            case "flame" -> {
                Draw.glow(g, x, y + 2, s, s, 7, Draw.withAlpha(0xFF6A2B, 0.3f * pulse * a));
                Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 9, Draw.withAlpha(Draw.lerpColor(0xFF6A2B, 0xFFC24A, pulse), a));
            }
            case "royal" -> {
                Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 9, Draw.withAlpha(0xF5C451, a));
                Draw.ring(g, x - 4, y - 4, s + 8, s + 8, 11, Draw.withAlpha(0x8A5CFF, 0.8f * a));
            }
            default -> Draw.ring(g, x - 1, y - 1, s + 2, s + 2, 9, Draw.withAlpha(acc(), 0.9f * a));
        }
    }

    // ---- cartes

    /** Écart entre les cartes. */
    private static final float GAP = 12;

    private float radius() {
        return cur == null ? 10 : new float[]{4, 10, 14}[Math.max(0, Math.min(2, cur.radius()))];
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
        // pose : ‹ nom ›
        float bs = 18, by = py + 2;
        String name = PlayerPages.POSE_NAMES[pose];
        float pe = Draw.easeOutCubic(Draw.clamp01((time() - poseChangedAt) / 0.18f));
        Draw.centered(g, name, x + w / 2, by + 5.5f + (1 - pe) * 4, 0.9f, Draw.withAlpha(Theme.TEXT, a * pe));
        for (int dir = -1; dir <= 1; dir += 2) {
            float bx = dir < 0 ? x + 8 : x + w - 8 - bs;
            boolean hv = inside(mx, my, bx, by, bs, bs);
            float k = hv("pose" + dir, hv), p = pr("pose" + dir, bx, by, bs, bs);
            squeeze(g, bx + bs / 2, by + bs / 2, 1 - 0.08f * p);
            Draw.rrect(g, bx, by, bs, bs, bs / 2, Draw.withAlpha(Draw.lerpColor(0x272727, 0x3A3A3A, k), 0.95f * a));
            Draw.centered(g, dir < 0 ? "‹" : "›", bx + bs / 2 + dir * 1f * k, by + 4.5f, 1.1f, Draw.withAlpha(Theme.TEXT, a));
            g.pose().popMatrix();
            int d = dir;
            hit(bx, by, bs, bs, () -> {
                pose = Math.floorMod(pose + d, PlayerPages.POSES.length);
                // le modèle pivote dans le sens de la flèche : on voit que la pose a changé
                yaw.velocity += 320 * d;
                poseChangedAt = time();
                click(1.05f);
            });
            pointer |= hv;
        }
    }

    // ---- mouvement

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

    // ---- Discord et groupe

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
        // type de groupe sur la bannière
        String kind = q.kind() + "  ·  " + q.members().size() + "/" + PlayerPages.Squad.MAX;
        float kw = Draw.width(kind, 0.75f) + 14;
        Draw.rrect(g, x + w - 10 - kw, y + 8, kw, 14, 7, Draw.withAlpha(0x000000, 0.45f * a));
        Draw.text(g, kind, x + w - 3 - kw, y + 11.5f, 0.75f, Draw.withAlpha(0xFFFFFF, 0.9f * a));
        // têtes des membres, en rang, à cheval sur la bannière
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
        // nom et tag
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

    /** Colonne gauche, l'apparence (comme NameMC) : skin 3D, historique des skins, cosmétiques. Renvoie la hauteur. */
    private float leftColumn(GuiGraphics g, Look l, float x, float y0, float w, int mx, int my, float a) {
        float y = y0, a0 = a;
        int sec = 0;
        a = section(g, sec++, a0);
        // le skin et sa pose tiennent dans la partie visible à l'ouverture
        float sh = Math.max(170, Math.min(Math.min(250, w * 1.3f), bodyH));
        skinColumn(g, x, y, w, sh, mx, my, a);
        editable("skin", x, y, w, sh, true);
        y += sh + GAP;
        // historique des skins
        boolean showSk = l.shows(Look.SHOW_SKINS);
        if ((showSk || editing) && !page.skins().isEmpty()) {
            a = section(g, sec++, a0) * (showSk ? 1 : 0.4f);
            float fs = 26, gap = 6;
            int per = Math.max(1, (int) ((w - PAD * 2 + gap) / (fs + gap)));
            int n = Math.min(per * 3, page.skins().size()), rows = (n + per - 1) / per;
            float ch = 30 + rows * (fs + gap) - gap + PAD;
            float cy = card(g, x, y, w, ch, "Skins", showSk ? String.valueOf(page.skins().size()) : "Hidden", a);
            for (int i = 0; i < n; i++) {
                PlayerPages.Skin s = page.skins().get(i);
                float fx = x + PAD + (i % per) * (fs + gap), fy = cy + (i / per) * (fs + gap);
                boolean on = s == historySkin || historySkin == null && i == 0;
                boolean hv = !editing && over(mx, my, fx, fy, fs, fs);
                float k = Math.max(on ? 1 : 0, hv("skin" + i, hv));
                Draw.rrect(g, fx, fy, fs, fs, 6, Draw.withAlpha(Draw.lerpColor(Theme.ROW, 0x333333, k), a));
                PlayerSkin sk = PlayerPages.skinOf(s);
                if (sk != null) PlayerFaceRenderer.draw(g, sk, Math.round(fx + 4), Math.round(fy + 4), (int) fs - 8);
                if (on) Draw.ring(g, fx, fy, fs, fs, 6, Draw.withAlpha(0xFFFFFF, 0.8f * a));
                if (hv) tip = "Since " + SINCE.format(Instant.ofEpochMilli(s.first()).atZone(ZoneId.systemDefault()));
                hit(fx, Math.max(bodyY, fy), fs, fs, () -> {
                    historySkin = s;
                    shownSkin = null;
                    click(1.05f);
                });
                pointer |= hv;
            }
            editable("skins", x, y, w, ch, true);
            y += ch + GAP;
        }
        // cosmétiques portés
        boolean showCo = l.shows(Look.SHOW_COSMETICS);
        if ((showCo || editing) && !page.cosmetics().isEmpty()) {
            a = section(g, sec++, a0) * (showCo ? 1 : 0.4f);
            List<String[]> cs = new ArrayList<>();
            for (var e : page.cosmetics().entrySet()) cs.add(cosmetic(e.getKey(), e.getValue()));
            float ch = 30 + chips(g, cs.size(), i -> cs.get(i)[0], i -> Integer.parseInt(cs.get(i)[1]), i -> cs.get(i)[2], x, y + 30, w, mx, my, a, false) + PAD;
            card(g, x, y, w, ch, "Cosmetics", showCo ? String.valueOf(cs.size()) : "Hidden", a);
            chips(g, cs.size(), i -> cs.get(i)[0], i -> Integer.parseInt(cs.get(i)[1]), i -> cs.get(i)[2], x, y + 30, w, mx, my, a, true);
            editable("cosmetics", x, y, w, ch, true);
            y += ch + GAP;
        }
        endSections(g);
        return y - y0 - GAP;
    }

    /**
     * Colonne droite, l'identité (comme un profil Discord) : à propos et connexions d'abord, puis groupe, badges,
     * image ; les statistiques ferment la marche, en une ligne. Renvoie la hauteur.
     */
    private float rightColumn(GuiGraphics g, Look l, float x, float y0, float w, int mx, int my, float a) {
        float y = y0, a0 = a;
        int sec = 0;
        a = section(g, sec++, a0);
        y += aboutCard(g, l, x, y, w, mx, my, a) + GAP;
        if (page.squad() != null) {
            a = section(g, sec++, a0);
            y += squadCard(g, page.squad(), x, y, w, 0, mx, my, a) + GAP;
        }
        // badges
        boolean showBa = l.shows(Look.SHOW_BADGES);
        if (showBa || editing) {
            a = section(g, sec++, a0) * (showBa ? 1 : 0.4f);
            List<Badge> bs = page.badges();
            float ch = bs.isEmpty() ? 30 + 12 + PAD
                    : 30 + chips(g, bs.size(), i -> bs.get(i).name(), i -> bs.get(i).color(), i -> "", x, y + 30, w, mx, my, a, false) + PAD;
            card(g, x, y, w, ch, "Badges", showBa ? String.valueOf(bs.size()) : "Hidden", a);
            chips(g, bs.size(), i -> bs.get(i).name(), i -> bs.get(i).color(), i -> bs.get(i).desc() + "  ·  " + Badge.RARITY[Math.max(0, Math.min(3, bs.get(i).rarity()))],
                    x, y + 30, w, mx, my, a, true);
            if (bs.isEmpty()) Draw.text(g, "Badges come from playing: duels, building, friends.", x + PAD, y + 30, 0.88f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            editable("badges", x, y, w, ch, true);
            y += ch + GAP;
        }
        // image mise en avant
        Anim visual = PlayerPages.pageImage(page, "visual");
        boolean hasPic = visual != null && !visual.failed() && !visual.frames().isEmpty();
        if (hasPic) {
            a = section(g, sec++, a0);
            String capText = editing ? caption : page.caption();
            boolean cap = capText != null && !capText.isBlank();
            float ih = Math.min(180, w * 0.5f), ch = ih + (cap ? 26 : 0);
            cardBg(g, x, y, w, ch, a);
            float k = Math.max(w / visual.w(), ih / visual.h()), iw = visual.w() * k, ihh = visual.h() * k;
            g.enableScissor((int) x, (int) Math.max(bodyY, y), (int) (x + w), (int) Math.min(bodyY + bodyH, y + ih));
            Draw.image(g, visual.at(now()), x + (w - iw) / 2, y + (ih - ihh) / 2, iw, ihh, visual.w(), visual.h(), 0, 0, visual.w(), visual.h(), Draw.withAlpha(0xFFFFFF, a));
            g.disableScissor();
            if (cap) Draw.text(g, fit(capText, 0.88f, w - PAD * 2), x + PAD, y + ih + 9, 0.88f, Draw.withAlpha(Theme.TEXT_DIM, a));
            editable("picture", x, y, w, ch, true);
            y += ch + GAP;
        } else if (editing) {
            a = section(g, sec++, a0) * 0.6f;
            float ch = 44;
            cardBg(g, x, y, w, ch, a);
            Draw.centered(g, "Add a picture", x + w / 2, y + ch / 2 - 4, 0.92f, Draw.withAlpha(Theme.TEXT_DIM, a));
            editable("picture", x, y, w, ch, true);
            y += ch + GAP;
        }
        // statistiques : une ligne, pas des tuiles
        boolean showSt = l.shows(Look.SHOW_STATS);
        if (showSt || editing) {
            a = section(g, sec++, a0) * (showSt ? 1 : 0.4f);
            var s = page.stats();
            String[][] cells = {{playtime(s.playtime()), "played"}, {s.kd(), "K/D"}, {String.valueOf(s.kills()), "kills"},
                    {String.valueOf(s.deaths()), "deaths"}, {String.valueOf(s.bestStreak()), "best streak"}};
            // mesure puis dessin, en passant à la ligne quand la paire ne tient plus
            float lineH = 14, cx = x + PAD, rows = 1;
            float[][] pos = new float[cells.length][];
            for (int i = 0; i < cells.length; i++) {
                float pw = Draw.width(cells[i][0], 0.95f) + 4 + Draw.width(cells[i][1], 0.85f);
                if (cx + pw > x + w - PAD && cx > x + PAD) {
                    cx = x + PAD;
                    rows++;
                }
                pos[i] = new float[]{cx, rows - 1};
                cx += pw + 18;
            }
            float ch = 30 + rows * lineH - 2 + PAD;
            float cy = card(g, x, y, w, ch, "Stats", showSt ? "Counted by Paranoia" : "Hidden", a);
            for (int i = 0; i < cells.length; i++) {
                float px = pos[i][0], py = cy + pos[i][1] * lineH;
                Draw.text(g, cells[i][0], px, py, 0.95f, Draw.withAlpha(Theme.TEXT, a));
                Draw.text(g, cells[i][1], px + Draw.width(cells[i][0], 0.95f) + 4, py + 0.8f, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            }
            editable("stats", x, y, w, ch, true);
            y += ch + GAP;
        }
        endSections(g);
        return y - y0 - GAP;
    }

    /** Carte « à propos » : bio, ancienneté, connexions (Discord d'abord, en ligne riche). Renvoie sa hauteur. */
    private float aboutCard(GuiGraphics g, Look l, float x, float y, float w, int mx, int my, float a) {
        String bioText = editing ? bio : page.bio();
        boolean empty = bioText == null || bioText.isBlank();
        String shown = empty ? (mine() ? "Write a few words about you." : "No bio yet.") : bioText;
        List<String> lines = wrap(shown, w - PAD * 2, 0.95f, 8);
        PlayerPages.Discord d = page.discord();
        boolean dc = d != null && ((editing ? showDiscord : page.showDiscord()) || mine());
        List<String> sites = new ArrayList<>();
        for (String site : PlayerPages.LINK_SITES) {
            String h = l.links().get(site);
            if (h != null && !h.isBlank()) sites.add(site);
        }
        boolean conn = dc || !sites.isEmpty() || mine();
        boolean discBadges = dc && d.badges() != null && !d.badges().isEmpty();
        float dRow = dc ? 40 + (discBadges ? 20 : 0) : 0;
        float connH = !conn ? 0 : 16 + 11 + 7 + (dc ? dRow + 5 : 0) + sites.size() * 27 + (!dc && sites.isEmpty() ? 12 : 0);
        float sinceH = page.created() > 0 ? 16 + 11 + 7 + 12 : 0;
        float h = PAD + 11 + 7 + lines.size() * 13 + sinceH + connH + PAD - 2;
        cardBg(g, x, y, w, h, a);
        float cy = y + PAD;
        // bio
        float bioTop = cy;
        label(g, "Bio", x + PAD, cy, a);
        cy += 18;
        for (String line : lines) {
            Draw.text(g, line, x + PAD, cy, 0.95f, Draw.withAlpha(empty ? Theme.TEXT_MUTED : Theme.TEXT, a));
            cy += 13;
        }
        editable("about", x + PAD - 6, bioTop - 5, w - PAD * 2 + 12, cy - bioTop + 6, true);
        // ancienneté
        if (page.created() > 0) {
            cy += 16;
            label(g, "Member since", x + PAD, cy, a);
            cy += 18;
            Draw.text(g, JOINED.format(Instant.ofEpochMilli(page.created()).atZone(ZoneId.systemDefault())), x + PAD, cy, 0.95f, Draw.withAlpha(Theme.TEXT, a));
            cy += 12;
        }
        // connexions
        if (conn) {
            cy += 16;
            float connTop = cy;
            label(g, "Connections", x + PAD, cy, a);
            cy += 18;
            float rx = x + PAD, rw = w - PAD * 2;
            if (dc) {
                discordRow(g, d, rx, cy, rw, dRow, discBadges, mx, my, a);
                cy += dRow + 5;
            }
            Screen back = host();
            for (String site : sites) {
                String handle = l.links().get(site), url = linkUrl(site, handle);
                String name = PlayerPages.LINK_NAMES[java.util.Arrays.asList(PlayerPages.LINK_SITES).indexOf(site)];
                boolean on = !editing && over(mx, my, rx, cy, rw, 22);
                float k = hv("link" + site, on);
                Draw.rrect(g, rx, cy, rw, 22, 8, Draw.withAlpha(Draw.lerpColor(Theme.ROW, 0x333333, k), a));
                Draw.text(g, name, rx + 10, cy + 7, 0.92f, Draw.withAlpha(Theme.TEXT, a));
                Draw.text(g, fit(handle, 0.85f, rw - Draw.width(name, 0.92f) - 44), rx + 18 + Draw.width(name, 0.92f), cy + 7.6f, 0.85f,
                        Draw.withAlpha(Theme.TEXT_MUTED, a));
                // la flèche dit que le lien sort du jeu
                Draw.text(g, "↗", rx + rw - 16 + 1.5f * k, cy + 6.5f - 1.5f * k, 0.95f, Draw.withAlpha(k > 0.5f ? Theme.TEXT : Theme.TEXT_MUTED, a));
                if (on) tip = url;
                hit(rx, Math.max(bodyY, cy), rw, 22, () -> minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmLinkScreen(ok -> {
                    if (ok) net.minecraft.util.Util.getPlatform().openUri(url);
                    minecraft.setScreen(back);
                }, url, true)));
                pointer |= on;
                cy += 27;
            }
            if (!dc && sites.isEmpty()) {
                Draw.text(g, "Add YouTube, Twitch and more in Edit profile.", x + PAD, cy, 0.88f, Draw.withAlpha(Theme.TEXT_MUTED, a));
                cy += 12;
            }
            editable("connections", x + PAD - 6, connTop - 5, w - PAD * 2 + 12, cy - connTop + 2, true);
        }
        return h;
    }

    /** Petit intitulé de rubrique, comme ceux d'un profil Discord. */
    private void label(GuiGraphics g, String s, float x, float y, float a) {
        Draw.text(g, s, x, y, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    /** Connexion Discord : teintée de la couleur du compte, avatar, nom, pseudo, badges, copie du pseudo. */
    private void discordRow(GuiGraphics g, PlayerPages.Discord d, float x, float y, float w, float h, boolean badges, int mx, int my, float a) {
        int col = d.accent() >= 0 ? d.accent() : BLURPLE;
        Draw.rrect(g, x, y, w, h, 10, Draw.withAlpha(Draw.lerpColor(Theme.ROW, col, 0.22f), a));
        float as = 26, ax = x + 8, ay = y + 7;
        Anim av = d.avatar() == null ? null : PlayerPages.remoteImage(d.avatar());
        if (av != null && !av.failed() && !av.frames().isEmpty()) {
            Draw.image(g, av.at(0), ax, ay, as, as, av.w(), av.h(), 0, 0, av.w(), av.h(), Draw.withAlpha(0xFFFFFF, a));
        } else {
            Draw.rrect(g, ax, ay, as, as, as / 2, Draw.withAlpha(col, a));
            String n = d.name() == null || d.name().isBlank() ? d.username() : d.name();
            if (n != null && !n.isEmpty()) Draw.centered(g, n.substring(0, 1).toUpperCase(Locale.ROOT), ax + as / 2, ay + as / 2 - 4, 1f, Draw.withAlpha(0xFFFFFF, a));
        }
        Anim deco = d.decoration() == null ? null : PlayerPages.remoteImage(d.decoration());
        if (deco != null && !deco.failed() && !deco.frames().isEmpty()) {
            float ds = as * 1.2f;
            Draw.image(g, deco.at(now()), ax - (ds - as) / 2, ay - (ds - as) / 2, ds, ds, deco.w(), deco.h(), 0, 0, deco.w(), deco.h(), Draw.withAlpha(0xFFFFFF, a));
        }
        float copyW = Draw.width("Copy", 0.9f) + 34;
        String name = d.name() == null || d.name().isBlank() ? d.username() : d.name();
        float tx = ax + as + 10, room = x + w - 8 - copyW - 8 - tx;
        Draw.text(g, fit(name, 0.95f, room), tx, y + 9, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        String sub = "@" + d.username() + "  ·  Discord" + (mine() && !(editing ? showDiscord : page.showDiscord()) ? "  ·  only you" : "");
        Draw.text(g, fit(sub, 0.8f, room), tx, y + 22, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
        String user = d.username();
        pill(g, "dcopy", x + w - 8 - copyW, y + 11, "Copy", Icons.COPY, false, mx, my, a, () -> {
            minecraft.keyboardHandler.setClipboard(user);
            say("Discord username copied", false);
            click(1.2f);
        });
        if (badges) {
            float bx = tx, by = y + 39;
            for (String b : d.badges()) {
                float bw = Draw.width(b, 0.75f) + 14;
                if (bx + bw > x + w - 8) break;
                Draw.rrect(g, bx, by, bw, 14, 7, Draw.withAlpha(0x000000, 0.28f * a));
                Draw.text(g, b, bx + 7, by + 3.8f, 0.75f, Draw.withAlpha(Theme.TEXT, 0.85f * a));
                bx += bw + 4;
            }
        }
    }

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
                Draw.rrect(g, cx, cy, cw, ch, ch / 2, Draw.withAlpha(Draw.lerpColor(Theme.ROW, 0x333333, k), a));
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

    // ======================================================================= édition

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
        // -1 : fond par défaut (surface de la DA) tant que le joueur ne choisit pas de couleur
        bg1 = l.bg1();
        bg2 = l.bg2();
        frame = Math.max(0, java.util.Arrays.asList(PlayerPages.FRAMES).indexOf(l.frame()));
        accent = l.accent() >= 0 ? l.accent() : Theme.accent();
        cardStyle = l.cardStyle();
        cardAlpha = l.cardAlpha();
        radius = l.radius();
        nameColor = l.nameColor();
        layout = l.layout();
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
            // retour à la liste : la flèche et le nom de la section forment un seul bouton
            String t = targetName(editKey);
            float bw = Draw.width(Draw.title(t), 0.32f) + 30, bx = dx + 6, by = dy + 6, bh = 20;
            boolean on = inside(mx, my, bx, by, bw, bh);
            float k = hv("drawerBack", on);
            Draw.rrect(g, bx, by, bw, bh, bh / 2, Draw.withAlpha(0x272727, k * a * e));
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

    // ---- mode édition : on clique ce qu'on veut changer, puis on enregistre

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
            Draw.ring(g, x - 2, y - 2, w + 4, h + 4, 9, Draw.withAlpha(0xFFFFFF, (sel ? 0.9f : 0.1f + 0.45f * k) * a));
            if (on && !sel) {
                String lbl = "Edit";
                float cw = Draw.width(lbl, 0.78f) + 24, cx = x + w - cw - 4, cy = y + 4;
                Draw.rrect(g, cx, cy, cw, 15, 7.5f, Draw.withAlpha(0xFFFFFF, k * a));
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
        Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(0x0A0A0A, 0.96f * a));
        Draw.ring(g, x, y, w, h, h / 2, Draw.withAlpha(0xFFFFFF, 0.1f * a));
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
            case "picture" -> "Picture";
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
    private record Preset(String name, int accent, int bg1, int bg2, int cards, int alpha, int radius, int nameColor) {}

    private static final Preset[] PRESETS = {
            new Preset("Paranoia", 0x7B2FDE, -1, -1, 0, 55, 1, -1),
            new Preset("Midnight", 0x5FD3F3, 0x0E1B3A, 0x05070D, 1, 60, 1, 0xBFE6FF),
            new Preset("Ember", 0xF2545B, 0x3A120E, 0x0A0505, 0, 55, 2, 0xFFD9C2),
            new Preset("Moss", 0x5EE6A8, 0x0F2A1E, 0x050A07, 2, 40, 1, -1),
            new Preset("Gilded", 0xF5B54A, 0x2A1F0A, 0x080604, 0, 70, 0, 0xF5D58A),
            new Preset("Mono", 0xE8E6F2, -1, -1, 2, 0, 0, -1),
    };

    private int presetIndex() {
        for (int i = 0; i < PRESETS.length; i++) {
            Preset p = PRESETS[i];
            if (p.accent == accent && p.bg1 == bg1 && p.bg2 == bg2 && p.cards == cardStyle && p.alpha == cardAlpha && p.radius == radius && p.nameColor == nameColor)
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
        rows.add(new Nav(this, "picture", Icons.IMAGE, () -> page.visual() != null ? "Image" : "None"));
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
                if (page.discord() != null) rows.add(new Rows.Toggle("Show Discord", "Everyone sees your Discord name and badges", () -> showDiscord, v -> showDiscord = v));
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
                    // la colonne du skin, puis celle des cartes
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
                rows.add(new Rows.Button(page.visual() == null ? "Upload a picture" : "Replace picture", "PNG or GIF, 512 KB", Icons.IMAGE, () -> upload("visual")));
                if (page.visual() != null) rows.add(new Rows.Button("Remove picture", null, Icons.TRASH, () -> remove("visual")));
                rows.add(new Rows.TextField("Caption", "Under the picture", 60, () -> caption, v -> caption = v));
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


    // ======================================================================= utilitaires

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

    private static List<String> wrap(String text, float max, float scale, int maxLines) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split("\\s+")) {
            String cand = line.isEmpty() ? word : line + " " + word;
            if (Draw.width(cand, scale) > max && !line.isEmpty()) {
                out.add(line.toString());
                line = new StringBuilder(word);
                if (out.size() == maxLines - 1) break;
            } else line = new StringBuilder(cand);
        }
        if (!line.isEmpty() && out.size() < maxLines) out.add(fit(line.toString(), scale, max));
        return out;
    }

    // ======================================================================= événements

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
            // un clic sur un élément l'ouvre dans le tiroir ; ailleurs, referme le tiroir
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
        scrollTarget -= (float) sy * 30;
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

    // ----------------------------------------------------------------------- outils de dev

    public String debugKey = "about";

    public void debugEdit() {
        if (page != null && !page.failed()) {
            startEdit();
            select(debugKey);
        }
    }

    public void debugTab(int t) {
        scrollTarget = t * 400;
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