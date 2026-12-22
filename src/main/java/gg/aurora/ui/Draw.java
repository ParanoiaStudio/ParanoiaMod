package gg.aurora.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;

import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.joml.Quaternionf;
import org.joml.Vector2f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

/**
 * Dessin lisse. Toutes les coordonnées sont en unités GUI (float) mais le rendu se fait
 * en pixels réels de l'écran : formes arrondies anticrénelées via des textures 9-slice filtrées,
 * icônes vectorielles, police TTF (Poppins).
 */
public final class Draw {
    private Draw() {}

    private static final Identifier FILL = tex("ui/fill"), RING = tex("ui/ring"), GLOW = tex("ui/glow");
    public static final FontDescription UI_FONT = new FontDescription.Resource(Identifier.fromNamespaceAndPath("aurora", "ui"));
    private static final FontDescription TITLE_FONT = new FontDescription.Resource(Identifier.fromNamespaceAndPath("aurora", "title"));
    /**
     * Même police titre, atlas moins suréchantillonné, pour les petites tailles. Les atlas des polices sont lissés
     * (SmoothFontMixins) : chacun doit rester réduit à l'écran, jamais agrandi, sinon les lettres voisines bavent.
     */
    private static final FontDescription TITLE_SMALL_FONT = font("title_s"), TITLE_TINY_FONT = font("title_xs");
    /** Inter à 2 et 1 de suréchantillonnage (ui_m, ui_s) : sans mipmaps, un atlas trop réduit perd ses traits fins. */
    private static final FontDescription UI_MEDIUM_FONT = font("ui_m"), UI_SMALL_FONT = font("ui_s");
    /** Police gothique des profils (UnifrakturMaguntia), mêmes paliers d'atlas que la police titre. */
    private static final FontDescription GOTHIC_FONT = font("gothic"), GOTHIC_SMALL_FONT = font("gothic_s"), GOTHIC_TINY_FONT = font("gothic_xs");
    /** Suréchantillonnage des atlas titre (title.json, title_s.json). */
    private static final float TITLE_OVERSAMPLE = 6f;

    private static FontDescription font(String name) {
        return new FontDescription.Resource(Identifier.fromNamespaceAndPath("aurora", name));
    }

    /**
     * Variante d'atlas pour un texte affiché à ratio pixels réels par unité de police : réduit au plus ×2, pour que
     * l'échantillonnage lissé touche chaque ligne de texels (sinon le bas d'un « E » ou d'un « L » disparaît).
     */
    private static FontDescription variant(FontDescription f, float ratio) {
        if (TITLE_FONT.equals(f)) return ratio >= 3 ? f : ratio >= 1 ? TITLE_SMALL_FONT : TITLE_TINY_FONT;
        if (GOTHIC_FONT.equals(f)) return ratio >= 3 ? f : ratio >= 1 ? GOTHIC_SMALL_FONT : GOTHIC_TINY_FONT;
        if (UI_FONT.equals(f)) return ratio >= 2 ? f : ratio >= 1 ? UI_MEDIUM_FONT : UI_SMALL_FONT;
        return f;
    }

    /** Plus grande échelle de texte titre affichable sans agrandir son atlas. */
    public static float maxTitleScale() {
        return TITLE_OVERSAMPLE / gs();
    }
    private static final Map<String, Identifier> ICON_CACHE = new HashMap<>();

    static Identifier tex(String path) {
        return Identifier.fromNamespaceAndPath("aurora", "textures/" + path + ".png");
    }

    /**
     * Facteur des menus Paranoia : la même image quelle que soit l'échelle GUI. Référence : échelle 2 en
     * 1920 × 1080, soit un canevas de 960 × 540 unités ; à une autre échelle les menus sont zoomés d'autant.
     */
    public static float menuScale(int guiW, int guiH) {
        return Math.min(guiW / 960f, guiH / 540f);
    }

    private static float gs() {
        return (float) Minecraft.getInstance().getWindow().getGuiScale();
    }

    /** Rectangle arrondi plein, anticrénelé. */
    public static void rrect(GuiGraphics g, float x, float y, float w, float h, float r, int argb) {
        nine(g, FILL, 64, 24, x, y, w, h, r, argb);
    }

    private static Identifier fillInverse;

    /**
     * Coins extérieurs d'un rectangle arrondi, pleins de la couleur argb : posés par-dessus une image carrée,
     * ils l'arrondissent comme {@link #rrect} (même anticrénelage) sur un fond de cette couleur.
     */
    public static void cornerMask(GuiGraphics g, float x, float y, float w, float h, float r, int argb) {
        if (fillInverse == null) {
            try (var in = Minecraft.getInstance().getResourceManager().open(FILL)) {
                var img = com.mojang.blaze3d.platform.NativeImage.read(in);
                for (int py = 0; py < img.getHeight(); py++)
                    for (int px = 0; px < img.getWidth(); px++) {
                        int a = 255 - (img.getPixel(px, py) >>> 24);
                        img.setPixel(px, py, (a << 24) | 0xFFFFFF);
                    }
                fillInverse = Identifier.fromNamespaceAndPath("aurora", "ui/fill_inverse");
                Minecraft.getInstance().getTextureManager().register(fillInverse, new gg.aurora.render.SmoothTexture(() -> "Paranoia fill inverse", img));
            } catch (java.io.IOException e) {
                return;
            }
        }
        nine(g, fillInverse, 64, 24, x, y, w, h, r, argb, true);
    }

    /** Sharp rectangle snapped to real pixels. */
    public static void rect(GuiGraphics g, float x, float y, float w, float h, int argb) {
        push(g);
        float s = gs();
        g.fill(Math.round(x * s), Math.round(y * s), Math.round((x + w) * s), Math.round((y + h) * s), argb);
        g.pose().popMatrix();
    }

    /** Contour arrondi (épaisseur proportionnelle au rayon, ~1-2 px réels). */
    public static void ring(GuiGraphics g, float x, float y, float w, float h, float r, int argb) {
        nine(g, RING, 64, 24, x, y, w, h, r, argb);
    }

    /**
     * Ombre douce de taille spread autour du rectangle. DA Paranoia : surfaces plates, la lumière ne sert pas
     * à hiérarchiser. Seules les ombres noires restent (élévation des panneaux flottants, HUD) ; les halos
     * colorés ne sont plus dessinés.
     */
    public static void glow(GuiGraphics g, float x, float y, float w, float h, float spread, int argb) {
        if ((argb & 0xFFFFFF) != 0) return;
        argb = withAlpha(0x000000, (argb >>> 24) / 255f * 0.4f);
        if ((argb >>> 24) < 2) return;
        float m = spread;
        nine(g, GLOW, 96, 36, x - m, y - m, w + 2 * m, h + 2 * m, m * 1.5f, argb);
    }

    /** Inventory slot, as in vanilla containers. */
    public static void slot(GuiGraphics g, float x, float y, float s, float a) {
        rect(g, x, y, s, s, withAlpha(0x8B8B8B, a));
        rect(g, x, y, s - 1, 1, withAlpha(0x373737, a));
        rect(g, x, y, 1, s - 1, withAlpha(0x373737, a));
        rect(g, x + 1, y + s - 1, s - 1, 1, withAlpha(0xFFFFFF, a));
        rect(g, x + s - 1, y + 1, 1, s - 1, withAlpha(0xFFFFFF, a));
    }

    /** Panneau "verre" : fond translucide + liseré. */
    public static void glass(GuiGraphics g, float x, float y, float w, float h, float r, int fill, int border) {
        rrect(g, x, y, w, h, r, fill);
        ring(g, x, y, w, h, r, withAlpha(border & 0xFFFFFF, (border >>> 24) / 255f * 0.5f));
    }

    /**
     * Arrondis de la DA Paranoia : deux rayons seulement. Contrôles (boutons, lignes, champs, onglets) : 4 ;
     * cartes et panneaux : 6. Les pilules plus hautes que 12 deviennent des rectangles à ce rayon. Restent
     * ronds : les cercles (avatars, pastilles, boutons ronds) et les petites formes (interrupteurs, poignées,
     * barres fines), où l'arrondi dit la forme.
     */
    public static float radiusScale = 0.75f;
    public static final float R_CONTROL = 4, R_SURFACE = 6;

    /** Tant que > 0, l'ancienne règle s'applique, sans plafond (HUD : rayon choisi par le joueur dans les réglages). */
    public static int freeRadius;

    /**
     * Square mode (Minecraft look): while above 0, rounded shapes are drawn with sharp corners and
     * rings become 1 px frames. Screens enable it around their render with {@link #squareOn()}.
     */
    public static int square;

    public static void squareOn() {
        square++;
    }

    public static void squareOff() {
        if (square > 0) square--;
    }

    private static void nine(GuiGraphics g, Identifier tex, int size, int corner, float x, float y, float w, float h, float r, int argb) {
        nine(g, tex, size, corner, x, y, w, h, r, argb, false);
    }

    /** Rayon réellement dessiné pour une forme w × h demandée avec le rayon r (voir {@link #R_CONTROL}). */
    static float radius(float w, float h, float r) {
        float min = Math.min(w, h);
        boolean pill = r >= min / 2 - 0.75f;
        if (pill && (min <= 12 || Math.abs(w - h) < 0.5f)) return r;
        if (!pill) r = Math.max(1f, r * radiusScale);
        return min <= 12 ? r : Math.min(r, min < 40 ? R_CONTROL : R_SURFACE);
    }

    private static void nine(GuiGraphics g, Identifier tex, int size, int corner, float x, float y, float w, float h, float r, int argb, boolean cornersOnly) {
        if ((argb >>> 24) == 0 || w <= 0 || h <= 0) return;
        if (square > 0 && tex != GLOW) r = 0.01f;
        else if (tex != GLOW && freeRadius > 0) {
            if (r < Math.min(w, h) / 2 - 0.75f) r = Math.max(1f, r * radiusScale);
        } else if (tex != GLOW) r = radius(w, h, r);
        push(g);
        float s = gs();
        int X = Math.round(x * s), Y = Math.round(y * s);
        int W = Math.max(1, Math.round((x + w) * s) - X), H = Math.max(1, Math.round((y + h) * s) - Y);
        int R = Math.max(1, Math.min(Math.round(r * s), Math.min(W, H) / 2));
        int mid = size - 2 * corner;
        int innerW = W - 2 * R, innerH = H - 2 * R;
        blit(g, tex, X, Y, R, R, 0, 0, corner, corner, size, argb);
        blit(g, tex, X + W - R, Y, R, R, size - corner, 0, corner, corner, size, argb);
        blit(g, tex, X, Y + H - R, R, R, 0, size - corner, corner, corner, size, argb);
        blit(g, tex, X + W - R, Y + H - R, R, R, size - corner, size - corner, corner, corner, size, argb);
        if (cornersOnly) {
            g.pose().popMatrix();
            return;
        }
        if (innerW > 0) {
            blit(g, tex, X + R, Y, innerW, R, corner, 0, mid, corner, size, argb);
            blit(g, tex, X + R, Y + H - R, innerW, R, corner, size - corner, mid, corner, size, argb);
        }
        if (innerH > 0) {
            blit(g, tex, X, Y + R, R, innerH, 0, corner, corner, mid, size, argb);
            blit(g, tex, X + W - R, Y + R, R, innerH, size - corner, corner, corner, mid, size, argb);
        }
        if (innerW > 0 && innerH > 0) blit(g, tex, X + R, Y + R, innerW, innerH, corner, corner, mid, mid, size, argb);
        g.pose().popMatrix();
    }

    private static void blit(GuiGraphics g, Identifier tex, int x, int y, int w, int h, int u, int v, int uw, int vh, int size, int argb) {
        g.blit(RenderPipelines.GUI_TEXTURED, tex, x, y, u, v, w, h, uw, vh, size, size, argb);
    }

    /** Passe en espace "pixels réels". */
    private static void push(GuiGraphics g) {
        g.pose().pushMatrix();
        float inv = 1f / gs();
        g.pose().scale(inv, inv);
    }

    /** Dessine une texture entière (étirée) en coordonnées GUI, au pixel réel près. */
    public static void image(GuiGraphics g, Identifier tex, float x, float y, float w, float h, int texW, int texH,
                             float u, float v, float uw, float vh, int argb) {
        if ((argb >>> 24) == 0) return;
        push(g);
        float s = gs();
        int X = Math.round(x * s), Y = Math.round(y * s);
        int W = Math.round((x + w) * s) - X, H = Math.round((y + h) * s) - Y;
        g.blit(RenderPipelines.GUI_TEXTURED, tex, X, Y, u, v, W, H, Math.round(uw), Math.round(vh), texW, texH, argb);
        g.pose().popMatrix();
    }

    /** Icône centrée en (cx, cy), taille en unités GUI. */
    public static void icon(GuiGraphics g, String name, float cx, float cy, float size, int argb) {
        if ((argb >>> 24) == 0) return;
        if (Icons.GHOST.equals(name)) argb = withAlpha(0xFFFFFF, (argb >>> 24) / 255f);
        float s = gs();
        int px = Math.round(size * s);
        boolean small = px <= 36;
        Identifier id = ICON_CACHE.computeIfAbsent(name + (small ? "_s" : ""), n -> tex("icon/" + n));
        int ts = small ? 32 : 64;
        push(g);
        int X = Math.round(cx * s - px / 2f), Y = Math.round(cy * s - px / 2f);
        g.blit(RenderPipelines.GUI_TEXTURED, id, X, Y, 0, 0, px, px, ts, ts, ts, ts, argb);
        g.pose().popMatrix();
    }

    /** Interrupteur on/off. t = position animée (peut dépasser 0..1 avec le ressort), vel = vitesse (étirement). */
    public static void toggle(GuiGraphics g, float x, float y, float t, float vel, float alpha) {
        float w = 20, h = 10.5f;
        float c = clamp01(t);
        int bg = lerpColor(0x333333, Theme.accent(), c);
        rrect(g, x, y, w, h, h / 2, withAlpha(bg, alpha));
        if (c < 0.99f) ring(g, x, y, w, h, h / 2, withAlpha(0xFFFFFF, alpha * 0.10f * (1 - c)));
        float over = clamp01((t - 1f) * 10f);
        if (over > 0.01f) ring(g, x - 2 * over, y - 2 * over, w + 4 * over, h + 4 * over, (h + 4 * over) / 2, withAlpha(Theme.accent(), 0.45f * (1 - over * 0.5f) * alpha));
        float knob = h - 3;
        float stretch = Math.min(3f, Math.abs(vel) * 0.3f);
        float kx = x + 1.5f + c * (w - knob - 3) - (vel > 0 ? stretch : 0);
        int kc = lerpColor(0xBFBFBF, 0xFFFFFF, c);
        rrect(g, kx, y + 1.5f, knob + stretch, knob, knob / 2, withAlpha(kc, alpha));
    }

    /** Composants immuables mis en cache (textes de HUD et de menus redessinés à chaque image). */
    private static final java.util.HashMap<String, Component> UI_CACHE = new java.util.HashMap<>();

    public static Component ui(String s) {
        Component c = UI_CACHE.get(s);
        if (c != null) return c;
        if (UI_CACHE.size() > 1024) UI_CACHE.clear();
        c = Component.literal(s).withStyle(st -> st.withFont(UI_FONT));
        UI_CACHE.put(s, c);
        return c;
    }

    public static Component title(String s) {
        return Component.literal(s).withStyle(st -> st.withFont(TITLE_FONT));
    }

    public static Component gothic(String s) {
        return Component.literal(s).withStyle(st -> st.withFont(GOTHIC_FONT));
    }

    private static Font font() {
        return Minecraft.getInstance().font;
    }

    public static float width(Component c, float scale) {
        return font().width(c) * scale;
    }

    /** s cut with « … » to fit max (GUI units at this scale); "" when there is no room. */
    public static String fit(String s, float scale, float max) {
        if (max <= 0) return "";
        if (width(s, scale) <= max) return s;
        while (s.length() > 1 && width(s + "…", scale) > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    public static float width(String s, float scale) {
        return width(ui(s), scale);
    }

    /** Texte à (x, y) en unités GUI, avec mise à l'échelle et position au pixel réel près. */
    public static void text(GuiGraphics g, Component c, float x, float y, float scale, int argb) {
        if ((argb >>> 24) < 4) return;
        float s = gs();
        g.pose().pushMatrix();
        g.pose().translate(Math.round(x * s) / s, Math.round(y * s) / s);
        g.pose().scale(scale, scale);
        float ratio = scale * s * (float) Math.hypot(g.pose().m00(), g.pose().m01());
        FontDescription f = c.getStyle().getFont(), v = variant(f, ratio);
        if (v != f) c = c.copy().withStyle(st -> st.withFont(v));
        g.drawString(font(), c, 0, 0, argb, false);
        g.pose().popMatrix();
    }

    public static void text(GuiGraphics g, String str, float x, float y, float scale, int argb) {
        text(g, ui(str), x, y, scale, argb);
    }

    public static void centered(GuiGraphics g, Component c, float cx, float y, float scale, int argb) {
        text(g, c, cx - width(c, scale) / 2f, y, scale, argb);
    }

    public static void centered(GuiGraphics g, String s, float cx, float y, float scale, int argb) {
        centered(g, ui(s), cx, y, scale, argb);
    }

    public static int lerpColor(int a, int b, float t) {
        t = clamp01(t);
        int ar = a >> 16 & 255, ag = a >> 8 & 255, ab = a & 255;
        int br = b >> 16 & 255, bg = b >> 8 & 255, bb = b & 255;
        return (Math.round(ar + (br - ar) * t) << 16) | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }

    public static int withAlpha(int rgb, float alpha) {
        return (Math.round(clamp01(alpha) * 255) << 24) | (rgb & 0xFFFFFF);
    }

    public static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    public static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    public static float easeOutCubic(float t) {
        t = clamp01(t);
        return 1f - (1f - t) * (1f - t) * (1f - t);
    }

    public static float easeInOut(float t) {
        t = clamp01(t);
        return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2;
    }

    /** Lissage exponentiel indépendant du framerate. */
    public static float smooth(float cur, float target, float speed, float dt) {
        if (!gg.aurora.Settings.anim()) return target;
        float k = 1f - (float) Math.exp(-speed * dt);
        float v = cur + (target - cur) * k;
        return Math.abs(target - v) < 0.0005f ? target : v;
    }

    /**
     * Rendu 3D d'une entité dans le rectangle (x0, y0) - (x1, y1). Le rendu « image dans l'image » du jeu ignore la
     * matrice de pose : on y applique nous-mêmes la pose courante (zoom des menus, animation d'ouverture).
     */
    public static void entity3d(GuiGraphics g, EntityRenderState state, float scale, Vector3f translation, Quaternionf rot,
                                Quaternionf cam, float x0, float y0, float x1, float y1) {
        Vector2f a = g.pose().transformPosition(new Vector2f(x0, y0)), b = g.pose().transformPosition(new Vector2f(x1, y1));
        float k = (float) Math.hypot(g.pose().m00(), g.pose().m01());
        g.submitEntityRenderState(state, scale * k, translation, rot, cam, Math.round(a.x), Math.round(a.y), Math.round(b.x), Math.round(b.y));
    }
}
