package gg.aurora.ui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import gg.aurora.Friends;
import gg.aurora.Settings;
import gg.aurora.cosmetic.CosmeticsLayer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.level.storage.LevelSummary;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Menu principal Paranoia, construit comme l'accueil du launcher (DA du studio) : fond noir, cartes plates,
 * pilule blanche pour l'action principale, bloc violet plein. Tout ce qui s'affiche vient de vraies données :
 * dernier monde ou serveur joué (« Jouer » le relance), mondes et serveurs récents, amis en ligne, versions.
 * Écran « Press to enter » au premier affichage de la session, puis le joueur arrive en marchant dans la carte.
 * Souris et clavier (Tab / Maj+Tab pour passer d'un élément à l'autre, Entrée ou Espace pour l'activer).
 */
public class ParanoiaTitleScreen extends Screen {
    private static final Identifier LOGO = Draw.tex("ui/title_logo"), GLOW = Draw.tex("ui/glow");

    /** « Press to enter » n'apparaît qu'au premier affichage de la session. */
    private static boolean entered;

    // ---- données réelles
    /** Mondes triés du plus récent au plus ancien ; null tant que la lecture n'est pas finie. */
    private List<LevelSummary> worlds;
    private boolean worldsRequested;
    private String worldsError;
    private final List<ServerData> servers = new ArrayList<>();
    private int modCount;

    /** Une entrée « récente » : monde ou serveur, avec sa date de dernière partie (0 = inconnue) et sa clé LastPlace. */
    private record Recent(String name, String detail, long at, Runnable action, String key, ServerData server, LevelSummary world) {
        Recent(String name, String detail, long at, Runnable action, String key) {
            this(name, detail, at, action, key, null, null);
        }
    }

    // ---- statut des serveurs et icônes des récents (comme la liste Multijoueur)
    private final ServerStatusPinger pinger = new ServerStatusPinger();
    /** Dernier serveur joué quand il n'est pas dans servers.dat : pingé quand même. */
    private ServerData lastServerData;
    private final Map<String, FaviconTexture> icons = new HashMap<>();
    /** Source de la dernière icône chargée par clé (octets du serveur ou résumé du monde) : on recharge si elle change. */
    private final Map<String, Object> iconSrc = new HashMap<>();
    private final Set<String> iconOk = new HashSet<>();

    /** Apparition de la capture du dernier endroit dans la carte héros (0..1). */
    private float placeFade;
    private Identifier placeTex;

    // ---- interaction
    /** Zones cliquables de l'image en cours, dans l'ordre de tabulation. */
    private record Hit(String key, float x, float y, float w, float h, Runnable action) {}

    private final List<Hit> hits = new ArrayList<>();
    private final Map<String, Float> hover = new HashMap<>();
    /** Élément choisi au clavier (clé stable d'une image à l'autre) ; null = aucun. */
    private String focus;

    private long start, last;
    private float time, enterT, fadeIn;
    private boolean entering;
    private float headYaw, headPitch, frameDt = 1f / 60;
    private Supplier<PlayerSkin> skin;
    /** Vrai tant que le skin vient d'un profil sans textures (profil pas encore chargé au lancement). */
    private boolean skinPending;

    /** Au lancement, le profil complet (avec le skin) arrive après l'écran titre : on refait la recherche dès qu'il est là. */
    private void refreshSkin() {
        if (skin != null && !skinPending) return;
        var gp = minecraft.getGameProfile();
        boolean has = gp.properties().containsKey("textures");
        if (skin == null || has) {
            skin = minecraft.getSkinManager().createLookup(gp, false);
            skinPending = !has;
        }
    }

    private final AuroraBackground background = new AuroraBackground();
    /** Arrivée du joueur : temps écoulé depuis l'entrée, position de marche (animation des jambes). */
    private float walkClock = -1, walkPos, bodyYaw = 270;
    /** Marche physique : distance parcourue (blocs), vitesse (blocs/s), amplitude des jambes, distance totale. */
    private float walkDist, walkVel, walkAmp, walkTotal = 1;
    private boolean arrived;
    private final AvatarRenderState avatar = new AvatarRenderState();

    public ParanoiaTitleScreen() {
        super(Component.literal(Theme.NAME));
        if (entered) {
            enterT = 1;
            walkClock = 99;
            arrived = true;
            bodyYaw = FACING;
            background.skipIntro();
        }
    }

    /** Zoom de l'écran : même image à toute échelle GUI (voir Draw.menuScale) ; width et height sont celles du canevas. */
    private float zoom = 1;

    @Override
    protected void init() {
        // taille GUI réelle lue sur la fenêtre : l'écran est réutilisé d'une échelle GUI à l'autre
        var win = minecraft.getWindow();
        zoom = Draw.menuScale(win.getGuiScaledWidth(), win.getGuiScaledHeight());
        width = Math.round(win.getGuiScaledWidth() / zoom);
        height = Math.round(win.getGuiScaledHeight() / zoom);
        gg.aurora.Host.cancelHostNext(); // retour au titre sans avoir lancé de monde
        if (start == 0) start = last = System.nanoTime();
        // style « Aucune » : pas d'écran d'accueil, tout est déjà en place
        if (Settings.menuAnim == 0 && !entered) {
            entered = true;
            enterT = 1;
            fadeIn = 1;
            walkClock = 99;
            arrived = true;
            bodyYaw = FACING;
            background.skipIntro();
        }
        refreshSkin();
        gg.aurora.LastPlace.refresh();
        loadData();
    }

    /** Lit les mondes (en tâche de fond, comme l'écran Solo) et la liste des serveurs. */
    private void loadData() {
        modCount = FabricLoader.getInstance().getAllMods().size();
        servers.clear();
        lastServerData = null;
        try {
            ServerList list = new ServerList(minecraft);
            list.load();
            for (int i = 0; i < list.size(); i++) servers.add(list.get(i));
        } catch (RuntimeException ignored) {
            // servers.dat illisible : la rangée affiche seulement les mondes
        }
        if (worldsRequested) return;
        worldsRequested = true;
        try {
            var source = minecraft.getLevelSource();
            source.loadLevelSummaries(source.findLevelCandidates()).whenComplete((list, err) -> minecraft.execute(() -> {
                if (err != null || list == null) {
                    worldsError = "Couldn't read your worlds";
                    return;
                }
                List<LevelSummary> sorted = new ArrayList<>(list);
                sorted.removeIf(LevelSummary::isDisabled);
                sorted.sort(Comparator.comparingLong(LevelSummary::getLastPlayed).reversed());
                worlds = sorted;
            }));
        } catch (Exception e) {
            worldsError = "Couldn't read your worlds";
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    // ===================================================================== actions

    private void openWorld(LevelSummary s) {
        minecraft.createWorldOpenFlows().openWorld(s.getLevelId(), () -> minecraft.setScreen(this));
    }

    private void joinServer(String name, String ip) {
        ConnectScreen.startConnecting(this, minecraft, ServerAddress.parseString(ip), serverFor(name, ip), false, null);
    }

    /** Fiche du serveur dans servers.dat, sinon une fiche gardée pour le dernier serveur joué. */
    private ServerData serverFor(String name, String ip) {
        for (ServerData d : servers) if (d.ip.equals(ip)) return d;
        if (lastServerData == null || !lastServerData.ip.equals(ip)) lastServerData = new ServerData(name, ip, ServerData.Type.OTHER);
        return lastServerData;
    }

    /** Lance le ping d'un serveur une seule fois (même déroulé que la liste Multijoueur vanilla). */
    private void ping(ServerData d) {
        if (d.state() != ServerData.State.INITIAL) return;
        d.setState(ServerData.State.PINGING);
        d.motd = Component.empty();
        d.status = Component.empty();
        Thread.ofVirtual().name("Paranoia server ping").start(() -> {
            try {
                pinger.pingServer(d, () -> {}, () -> d.setState(d.protocol == SharedConstants.getCurrentVersion().protocolVersion()
                        ? ServerData.State.SUCCESSFUL : ServerData.State.INCOMPATIBLE), EventLoopGroupHolder.remote(minecraft.options.useNativeTransport()));
            } catch (java.net.UnknownHostException e) {
                d.setState(ServerData.State.UNREACHABLE);
                d.motd = Component.translatable("multiplayer.status.cannot_resolve");
            } catch (Exception e) {
                d.setState(ServerData.State.UNREACHABLE);
                d.motd = Component.translatable("multiplayer.status.cannot_connect");
            }
        });
    }

    @Override
    public void tick() {
        pinger.tick();
    }

    @Override
    public void removed() {
        pinger.removeAll();
        icons.values().forEach(FaviconTexture::close);
        icons.clear();
        iconSrc.clear();
        iconOk.clear();
    }

    /** Icône 64×64 d'un serveur ou d'un monde, rechargée quand sa source change ; null si absente ou invalide. */
    private Identifier icon(String id, Object src, boolean server, Callable<byte[]> bytes) {
        if (src == null) return null;
        String key = (server ? "server:" : "world:") + id;
        if (iconSrc.get(key) != src) {
            iconSrc.put(key, src);
            iconOk.remove(key);
            try {
                byte[] b = bytes.call();
                if (b != null) {
                    var tm = minecraft.getTextureManager();
                    FaviconTexture t = icons.computeIfAbsent(key, k -> server ? FaviconTexture.forServer(tm, id) : FaviconTexture.forWorld(tm, id));
                    var img = com.mojang.blaze3d.platform.NativeImage.read(b);
                    try {
                        t.upload(img);
                        iconOk.add(key);
                    } catch (RuntimeException e) {
                        img.close(); // pas en 64×64 : refusée, pastille à l'initiale
                    }
                }
            } catch (Exception ignored) {
                // icône illisible : pastille à l'initiale
            }
        }
        return iconOk.contains(key) ? icons.get(key).textureLocation() : null;
    }

    private Identifier icon(Recent rc) {
        if (rc.server() != null) return icon(rc.server().ip, rc.server().getIconBytes(), true, rc.server()::getIconBytes);
        LevelSummary w = rc.world();
        if (w == null) return null;
        return icon(w.getLevelId(), w, false, () -> java.nio.file.Files.isRegularFile(w.getIcon()) ? java.nio.file.Files.readAllBytes(w.getIcon()) : null);
    }

    private void openSingleplayer() {
        minecraft.setScreen(new SelectWorldScreen(this));
    }

    private void openMultiplayer() {
        minecraft.setScreen(minecraft.options.skipMultiplayerWarning ? new JoinMultiplayerScreen(this) : new SafetyScreen(this));
    }

    /** Ce que « Jouer » relance : la partie la plus récente entre le dernier serveur et le dernier monde. */
    private Recent latest() {
        LevelSummary w = worlds != null && !worlds.isEmpty() ? worlds.get(0) : null;
        boolean server = !Settings.lastServerIp.isEmpty() && (w == null || Settings.lastServerAt >= w.getLastPlayed());
        if (server) {
            String name = Settings.lastServerName.isEmpty() ? Settings.lastServerIp : Settings.lastServerName;
            return new Recent(name, "Server", Settings.lastServerAt, () -> joinServer(name, Settings.lastServerIp), "server:" + Settings.lastServerIp);
        }
        if (w != null) return new Recent(w.getLevelName(), "World", w.getLastPlayed(), () -> openWorld(w), "world:" + w.getLevelId());
        return null;
    }

    /** Trois parties récentes : dernier serveur, puis mondes par date, puis serveurs enregistrés. */
    private List<Recent> recents() {
        List<Recent> out = new ArrayList<>();
        if (!Settings.lastServerIp.isEmpty()) {
            String name = Settings.lastServerName.isEmpty() ? Settings.lastServerIp : Settings.lastServerName;
            out.add(new Recent(name, "Server · " + Settings.lastServerIp, Settings.lastServerAt, () -> joinServer(name, Settings.lastServerIp), null,
                    serverFor(name, Settings.lastServerIp), null));
        }
        if (worlds != null) for (LevelSummary w : worlds) {
            if (out.size() >= 3) break;
            out.add(new Recent(w.getLevelName(), "World", w.getLastPlayed(), () -> openWorld(w), null, null, w));
        }
        for (ServerData d : servers) {
            if (out.size() >= 3) break;
            if (d.ip.equals(Settings.lastServerIp)) continue;
            out.add(new Recent(d.name, "Server · " + d.ip, 0, () -> joinServer(d.name, d.ip), null, d, null));
        }
        out.sort(Comparator.comparingLong(Recent::at).reversed());
        return out.size() > 3 ? out.subList(0, 3) : out;
    }

    /** « il y a 2 h » à partir d'une date en millisecondes. */
    private static String ago(long at) {
        if (at <= 0) return "";
        long m = Math.max(0, (System.currentTimeMillis() - at) / 60000);
        if (m < 1) return "just now";
        if (m < 60) return m + " min ago";
        long h = m / 60;
        if (h < 24) return h + " h ago";
        long d = h / 24;
        return d == 1 ? "yesterday" : d + " days ago";
    }

    // ===================================================================== rendu

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        int style = Settings.menuAnim;
        float decor = style == 0 ? 0 : style == 1 ? 0.45f : 1f;
        frameDt = dt;
        time += dt * decor;
        fadeIn = Math.min(1, fadeIn + dt * (entered ? 4f : 0.9f));
        if (entering) {
            enterT = Math.min(1, enterT + dt / (style == 1 ? 0.45f : style == 3 ? 1.2f : 0.8f));
            if (enterT >= 1) entering = false;
        }
        if (walkClock >= 0) walkClock += dt;
        if (entered) ghostClock += dt;
        background.update(dt * decor);
        g.fill(0, 0, width, height, 0xFF000000 | Theme.BG);
        background.render(g, width, height, 1f, 0, 0);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        g.pose().pushMatrix();
        g.pose().scale(zoom, zoom);
        renderZoomed(g, Math.round(mx / zoom), Math.round(my / zoom), pt);
        g.pose().popMatrix();
    }

    private void renderZoomed(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        if (debugMx >= 0) {
            mx = Math.round(debugMx * width);
            my = Math.round(debugMy * height);
        }
        hits.clear();
        float w = width, h = height;

        float m = Math.max(10, Math.min(w * 0.04f, 28));
        float topY = m * 0.7f;
        // ---- accueil : le fantôme seul ; à l'entrée il vole se ranger dans l'emblème du bandeau
        if (enterT <= 0.15f) {
            ghost(g, w, h, m, topY);
            return;
        }

        boolean pointer = false;
        float gap = Math.max(6, m * 0.45f);

        // ---- bandeau : marque à gauche, raccourcis à droite
        float a0 = reveal(0);
        if (ghostK() >= 1) Draw.image(g, LOGO, m, topY, 14, 14, 256, 256, 0, 0, 256, 256, Draw.withAlpha(0xFFFFFF, fadeIn));
        title(g, "PARANOIA", m + 18, topY + 3.5f, 0.32f, Draw.withAlpha(Theme.TEXT, a0));
        dock(g, w - m, topY - 6, mx, my, a0);

        // ---- carte héros
        float a1 = reveal(1);
        // la rangée basse garde une hauteur fixée par son contenu (3 lignes de récents) ; la carte héros prend le reste
        float botH = Math.max(112, Math.min(h * 0.30f, 150));
        float heroY = topY + 28, heroW = w - 2 * m, heroH = Math.max(110, h - 20 - botH - gap - heroY);
        Draw.rrect(g, m, heroY + (1 - a1) * 6, heroW, heroH, 14, Draw.withAlpha(Theme.TILE, a1));
        Recent last = latest();
        place(g, last, m, heroY + (1 - a1) * 6, heroW, heroH, a1);
        float px = m + Math.max(14, heroW * 0.035f);
        String headline = last != null ? last.name() : Theme.NAME;
        float textMaxW = heroW * 0.55f;
        // titre aussi grand que la carte le permet, ramené à la largeur disponible
        float hs = Math.min(Math.min(heroH * 0.27f / CAP, Draw.maxTitleScale() / zoom), textMaxW / Math.max(1, Draw.width(Draw.title(headline), 1f)));
        float blockH = CAP * hs + 14 + 9 + 3 + 9 + 14 + 22;
        float py = heroY + (heroH - blockH) / 2 + (1 - a1) * 6;
        title(g, headline, px, py, hs, Draw.withAlpha(Theme.TEXT, a1));
        float lineY = py + CAP * hs + 14;
        String info = "Minecraft " + SharedConstants.getCurrentVersion().name() + "  ·  " + modCount + " mods  ·  Paranoia " + gg.aurora.Updater.currentVersion();
        Draw.text(g, info, px, lineY, 1f, Draw.withAlpha(Theme.TEXT_DIM, a1));
        String status = last == null ? (worlds == null && worldsError == null ? "Loading your worlds…" : "No game played yet")
                : last.detail() + (last.at() > 0 ? "  ·  played " + ago(last.at()) : "");
        Draw.text(g, status, px, lineY + 12, 1f, Draw.withAlpha(Theme.TEXT_MUTED, a1));
        float by = lineY + 12 + 9 + 14;
        float x = px;
        Runnable play = last != null ? last.action() : this::openSingleplayer;
        x += pill(g, "play", last != null ? "Play" : "Singleplayer", x, by, 22, true, false, mx, my, a1, play) + 6;
        if (last != null) x += pill(g, "solo", "Singleplayer", x, by, 22, false, false, mx, my, a1, this::openSingleplayer) + 6;
        pill(g, "multi", "Multiplayer", x, by, 22, false, false, mx, my, a1, this::openMultiplayer);
        placeInfo(g, last, m, heroY + (1 - a1) * 6, heroW, heroH, by + 22 + 10, a1);

        // joueur : arrive en marchant depuis la droite et se pose dans la carte, la tête suit la souris
        // le joueur est un bouton : au survol il se tourne vers toi et s'éclaire, au clic il saute puis ouvre le Wardrobe
        float skinScale = heroH * 0.36f, feet = heroY + heroH - 22, endX = m + heroW * 0.80f;
        float pHalf = skinScale * 0.42f, pTop = feet - 2.0f * skinScale;
        boolean overPlayer = arrived && entered && enterT >= 1 && mx >= endX - pHalf && mx <= endX + pHalf && my >= pTop && my <= feet;
        playerHover = hv("player", overPlayer);
        playerAt[0] = endX / w;
        playerAt[1] = (feet - skinScale) / h;
        stepHop(frameDt, skinScale);
        float lift = hopY + 2 * playerHover;
        if (walkClock >= 0) {
            float startX = w * 1.10f;
            walkTotal = Math.max(0.1f, (startX - endX) / skinScale);
            if (!arrived) stepWalk(frameDt);
            float sx = arrived ? endX : startX - walkDist * skinScale;
            if (playerHover > 0.01f) {
                float gr = skinScale * 1.25f;
                Draw.image(g, GLOW, sx - gr, feet - 1.0f * skinScale - gr - lift, gr * 2, gr * 2, 96, 96, 0, 0, 96, 96,
                        Draw.withAlpha(Theme.aurora(), 0.22f * playerHover * a1));
            }
            renderAvatar(g, mx, my, sx, feet, skinScale, arrived ? 1 : walkDist / walkTotal, lift);
        }
        if (arrived) {
            float na = Draw.clamp01((walkClock - 0.2f) * 2) * a1;
            // bouton Wardrobe au-dessus de la tête (et d'un halo éventuel), il monte avec le saut
            float bh = 22;
            float by2 = Math.max(heroY + 6, feet - 2.3f * skinScale - bh) - lift;
            iconButton(g, "wardrobe", Icons.ARMOR, endX - bh / 2, by2, bh, mx, my, na, this::openWardrobe);
            addHit("player", endX - pHalf, pTop, pHalf * 2, feet - pTop, this::hopToWardrobe);
            pointer |= overPlayer;
            String nick = minecraft.getGameProfile().name();
            Draw.centered(g, nick, endX, feet + 8, 0.95f, Draw.withAlpha(Theme.TEXT_DIM, na));
        }

        // ---- rangée basse : récents (liste, la colonne la plus large), amis, bloc violet du client
        float a2 = reveal(2), a3 = reveal(3);
        float botY = heroY + heroH + gap;
        {
            float rw = (heroW - 2 * gap) * 0.46f, fw = (heroW - 2 * gap) * 0.30f, vw = heroW - 2 * gap - rw - fw;
            drawRecents(g, m, botY + (1 - a2) * 6, rw, botH, mx, my, a2);
            drawFriends(g, m + rw + gap, botY + (1 - a3) * 6, fw, botH, mx, my, a3);
            drawClient(g, m + rw + fw + 2 * gap, botY + (1 - a3) * 6, vw, botH, mx, my, a3);
        }

        // ---- pied de page
        float fa = reveal(3) * fadeIn;
        Draw.text(g, "Minecraft " + SharedConstants.getCurrentVersion().name(), m, h - 12, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, fa));
        String right = Theme.NAME + " Client " + gg.aurora.Updater.currentVersion();
        Draw.text(g, right, w - m - Draw.width(right, 0.85f), h - 12, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, fa));

        if (ghostK() < 1) ghost(g, w, h, m, topY);

        for (Hit hit : hits) pointer |= inside(mx, my, hit);
        if (pointer) g.requestCursor(CursorTypes.POINTING_HAND);
    }

    /** Durée d'affichage d'une vue, et du fondu vers la suivante (s). */
    private static final float SLIDE_HOLD = 8f, SLIDE_FADE = 1.6f;
    /** Horloge du défilement des vues (s). */
    private float slideClock;

    /** Vue affichée et suivante (en fondu), avec l'avancement du fondu (0 = seule la première). */
    private record Slide(gg.aurora.LastPlace.Shot cur, gg.aurora.LastPlace.Shot next, float mix, float curT, float nextT, int index) {}

    private Slide slide(List<gg.aurora.LastPlace.Shot> shots) {
        int n = shots.size();
        float period = SLIDE_HOLD + SLIDE_FADE;
        int i = (int) (slideClock / period);
        float local = slideClock - i * period;
        float mix = n > 1 && local > SLIDE_HOLD ? (local - SLIDE_HOLD) / SLIDE_FADE : 0;
        if (Settings.menuAnim == 0) mix = mix > 0.5f ? 1 : 0;
        // la vue suivante a déjà commencé son travelling pendant le fondu
        return new Slide(shots.get(i % n), shots.get((i + 1) % n), mix, local / (period + SLIDE_FADE), (local - SLIDE_HOLD) / (period + SLIDE_FADE), i);
    }

    /**
     * Fond de la carte héros : les vues enregistrées pendant les dernières parties dans le monde que « Jouer »
     * relance, de la plus récente à la plus ancienne, en fondu enchaîné. Assombri à gauche pour le texte et en bas
     * pour le pseudo, coins arrondis comme la carte.
     */
    private void place(GuiGraphics g, Recent last, float x, float y, float w, float h, float a) {
        var shots = gg.aurora.LastPlace.get(last != null ? last.key() : null);
        if (shots.isEmpty()) {
            placeFade = 0;
            placeTex = null;
            return;
        }
        if (!shots.get(0).tex().equals(placeTex)) {
            placeTex = shots.get(0).tex();
            placeFade = entered && enterT >= 1 && Settings.menuAnim != 0 ? 0 : 1;
            slideClock = 0;
        }
        placeFade = Math.min(1, placeFade + frameDt * 2.5f);
        slideClock += frameDt;
        float k = Draw.easeOutCubic(placeFade) * a;
        Slide sl = slide(shots);
        shotImage(g, sl.cur(), x, y, w, h, sl.curT(), sl.index(), k);
        if (sl.mix() > 0) shotImage(g, sl.next(), x, y, w, h, sl.nextT(), sl.index() + 1, k * sl.mix());
        // voile horizontal : opaque sous le titre, léger à droite où se tient le joueur
        int strips = 48;
        for (int i = 0; i < strips; i++) {
            float t = (i + 0.5f) / strips;
            float e = Draw.clamp01((t - 0.22f) / 0.6f);
            float va = Draw.lerp(0.92f, 0.28f, e * e * (3 - 2 * e));
            float x0 = x + w * i / strips, x1 = x + w * (i + 1) / strips; // bords partagés : pas de recouvrement ni de raie
            Draw.rect(g, x0, y, x1 - x0, h, Draw.withAlpha(Theme.TILE, va * k));
        }
        // bas plus sombre : pseudo et coordonnées restent lisibles
        float fh = Math.min(56, h * 0.35f);
        g.fillGradient((int) x, (int) (y + h - fh), (int) Math.ceil(x + w), (int) Math.ceil(y + h),
                Draw.withAlpha(Theme.BG, 0), Draw.withAlpha(Theme.BG, 0.55f * k));
        Draw.cornerMask(g, x, y, w, h, 14, 0xFF000000 | Theme.BG);
    }

    /** Une vue recadrée pour remplir la carte, avec un lent travelling (sens alterné d'une vue à l'autre). */
    private void shotImage(GuiGraphics g, gg.aurora.LastPlace.Shot shot, float x, float y, float w, float h, float t, int index, float alpha) {
        if (alpha <= 0.004f) return;
        float iw = shot.w(), ih = shot.h(), u = 0, v = 0, uw = iw, vh = ih;
        if (iw / ih > w / h) {
            uw = ih * w / h;
            u = (iw - uw) / 2;
        } else {
            vh = iw * h / w;
            v = (ih - vh) / 2;
        }
        // immobile si les animations sont coupées
        float p = Settings.menuAnim == 0 ? 0.5f : Draw.clamp01(t);
        if (index % 2 == 1) p = 1 - p;
        float zoom = 1.12f, nuw = uw / zoom, nvh = vh / zoom;
        u += (uw - nuw) * p;
        v += (vh - nvh) * 0.5f;
        Draw.image(g, shot.tex(), x, y, w, h, shot.w(), shot.h(), u, v, nuw, nvh, Draw.withAlpha(0xFFFFFF, alpha));
    }

    /** Où était le joueur sur la vue affichée (dimension, coordonnées) : en bas à gauche, s'il reste la place sous les boutons. */
    private void placeInfo(GuiGraphics g, Recent last, float x, float y, float w, float h, float minY, float a) {
        var shots = gg.aurora.LastPlace.get(last != null ? last.key() : null);
        if (shots.isEmpty()) return;
        Slide sl = slide(shots);
        var shot = sl.mix() > 0.5f ? sl.next() : sl.cur();
        float pad = Math.max(14, w * 0.035f), ty = y + h - 18;
        if (shot.info().isEmpty() || ty < minY) return;
        Draw.text(g, shot.info(), x + pad, ty, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, Draw.easeOutCubic(placeFade) * a));
    }

    /** Durée du vol du fantôme (s) : 80 % de trajet, 20 % d'atterrissage rebondi. */
    private static final float FLY = 1.6f, PATH = 0.8f;
    /** Secondes depuis l'entrée (le vol a sa propre horloge, plus lente que l'apparition du menu). */
    private float ghostClock = 99;

    /** Avancement du vol (0 = au centre, 1 = posé et immobile). */
    private float ghostK() {
        return entered ? Draw.clamp01(ghostClock / FLY) : 0;
    }

    /** Point du trajet en S pour p (0..1) : élan vers le haut à droite, grande vague vers la gauche, remontée. */
    private float[] ghostAt(float p, float w, float h, float m, float topY, float bob) {
        float k = p < 0.5f ? 4 * p * p * p : 1 - (float) Math.pow(-2 * p + 2, 3) / 2;
        float x0 = w / 2, y0 = h * 0.46f + bob, x1 = w * 0.78f, y1 = h * 0.10f, x2 = w * 0.02f, y2 = h * 0.82f, x3 = m + 7, y3 = topY + 7;
        float u = 1 - k;
        float x = u * u * u * x0 + 3 * u * u * k * x1 + 3 * u * k * k * x2 + k * k * k * x3;
        float y = u * u * u * y0 + 3 * u * u * k * y1 + 3 * u * k * k * y2 + k * k * k * y3;
        float vx = 3 * u * u * (x1 - x0) + 6 * u * k * (x2 - x1) + 3 * k * k * (x3 - x2);
        float vy = 3 * u * u * (y1 - y0) + 6 * u * k * (y2 - y1) + 3 * k * k * (y3 - y2);
        float sp = (float) Math.sqrt(vx * vx + vy * vy) + 1e-3f;
        // ondulation perpendiculaire au trajet : il « nage » dans l'air, plus calme en arrivant
        float wave = (float) Math.sin(k * Math.PI * 4) * h * 0.035f * (float) Math.sin(Math.PI * k);
        x += -vy / sp * wave;
        y += vx / sp * wave;
        float big = h * 0.22f;
        return new float[]{x, y, big + (14 - big) * k, (vx / sp) * 0.45f * (float) Math.sin(Math.PI * k)};
    }

    private void ghost(GuiGraphics g, float w, float h, float m, float topY) {
        float k = ghostK();
        float bob = (float) Math.sin(time * 1.6f) * h * 0.012f * (1 - Draw.clamp01(k * 4));
        float p = Draw.clamp01(k / PATH);
        float[] at = ghostAt(p, w, h, m, topY, bob);
        // halo discret derrière tant qu'il attend
        float big = h * 0.22f;
        float ga = (0.18f + 0.06f * (float) Math.sin(time * 1.6f)) * (1 - Draw.clamp01(p * 3)) * fadeIn;
        if (ga > 0.01f) Draw.image(g, GLOW, at[0] - big, at[1] - big, big * 2, big * 2, 96, 96, 0, 0, 96, 96, Draw.withAlpha(0xFFFFFF, ga));
        // traînée : copies translucides un peu en arrière sur le trajet
        if (p > 0 && p < 1) {
            float fade = (float) Math.sin(Math.PI * p);
            for (int i = 6; i >= 1; i--) {
                float[] tr = ghostAt(Math.max(0, p - i * 0.03f), w, h, m, topY, bob);
                float ta = 0.22f * (1 - i / 7f) * fade * fadeIn;
                ghostImage(g, tr[0], tr[1], tr[2] * (1 - i * 0.04f), tr[3], 1, 1, ta);
            }
        }
        // atterrissage : écrasement / étirement amorti, comme une goutte qui se pose
        float sx = 1, sy = 1;
        if (k > PATH) {
            float q = (k - PATH) / (1 - PATH);
            float e = (float) Math.sin(q * Math.PI * 2.5f) * (1 - q) * (1 - q) * 0.35f;
            sx = 1 + e;
            sy = 1 - e;
        } else {
            float pop = 1 + 0.12f * (float) Math.sin(Math.PI * Draw.clamp01(p * 5));
            sx = sy = pop;
        }
        ghostImage(g, at[0], at[1], at[2], at[3], sx, sy, fadeIn);
    }

    private void ghostImage(GuiGraphics g, float cx, float cy, float size, float tilt, float sx, float sy, float alpha) {
        if (alpha <= 0.01f) return;
        g.pose().pushMatrix();
        // pivot en bas du fantôme : l'écrasement le tasse sur place au lieu de le faire flotter
        g.pose().translate(cx, cy + size / 2);
        g.pose().rotate(tilt);
        g.pose().scale(sx, sy);
        Draw.image(g, LOGO, -size / 2, -size, size, size, 256, 256, 0, 0, 256, 256, Draw.withAlpha(0xFFFFFF, alpha));
        g.pose().popMatrix();
    }

    /**
     * Texte Space Grotesk (police titre, taille 32) posé par le haut de ses capitales : la police TTF dessine
     * ses glyphes au-dessus du y reçu, on compense. CAP = hauteur des capitales en unités de police.
     */
    private static final float CAP = 22.5f, CAP_ABOVE = 15.5f;

    private static void title(GuiGraphics g, String s, float x, float capTop, float scale, int argb) {
        Draw.text(g, Draw.title(s), x, capTop + CAP_ABOVE * scale, scale, argb);
    }

    /** Apparition échelonnée de chaque bloc après l'entrée (0..1). */
    private float reveal(int i) {
        return Draw.easeOutCubic(Draw.clamp01((enterT - 0.15f - i * 0.08f) / 0.55f)) * fadeIn;
    }

    private static boolean inside(int mx, int my, Hit h) {
        return mx >= h.x() && mx <= h.x() + h.w() && my >= h.y() && my <= h.y() + h.h();
    }

    /** Survol lissé d'un élément ; le focus clavier compte comme un survol. */
    private float hv(String key, boolean on) {
        float v = Draw.smooth(hover.getOrDefault(key, 0f), on || key.equals(focus) ? 1 : 0, 18, frameDt);
        hover.put(key, v);
        return v;
    }

    private void addHit(String key, float x, float y, float w, float h, Runnable action) {
        if (entered && enterT >= 1) hits.add(new Hit(key, x, y, w, h, action));
    }

    /** Anneau de focus clavier (visible seulement quand l'élément est choisi au clavier). */
    private void focusRing(GuiGraphics g, String key, float x, float y, float w, float h, float r, float a) {
        if (key.equals(focus)) Draw.ring(g, x - 2, y - 2, w + 4, h + 4, r + 2, Draw.withAlpha(Theme.aurora(), a));
    }

    /**
     * Bouton en pilule. primary : blanc plein, texte noir (l'action principale, comme « Jouer » dans le launcher) ;
     * sinon contour discret. rightAligned : x est le bord droit. Renvoie la largeur.
     */
    private float pill(GuiGraphics g, String key, String label, float x, float y, float h, boolean primary, boolean rightAligned,
                       int mx, int my, float a, Runnable action) {
        float scale = h >= 20 ? 1.05f : 0.9f;
        float w = Draw.width(label, scale) + h * 1.3f;
        if (rightAligned) x -= w;
        boolean on = entered && enterT >= 1 && mx >= x && mx <= x + w && my >= y && my <= y + h;
        float e = hv(key, on);
        if (primary) {
            Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(Draw.lerpColor(0xFFFFFF, 0xDADADA, e), a));
        } else {
            Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(Theme.ROW_HOVER, (0.55f + 0.45f * e) * a));
            Draw.ring(g, x, y, w, h, h / 2, Draw.withAlpha(0xFFFFFF, (0.14f + 0.16f * e) * a));
        }
        Draw.centered(g, label, x + w / 2, y + h / 2 - 4 * scale + 0.5f, scale, Draw.withAlpha(primary ? 0x000000 : Theme.TEXT, a));
        focusRing(g, key, x, y, w, h, h / 2, a);
        addHit(key, x, y, w, h, action);
        return w;
    }

    /** Carré blanc avec une icône noire, il grisaille au survol. */
    private void iconButton(GuiGraphics g, String key, String icon, float x, float y, float s, int mx, int my, float a, Runnable action) {
        boolean on = entered && enterT >= 1 && mx >= x && mx <= x + s && my >= y && my <= y + s;
        float e = hv(key, on);
        Draw.rrect(g, x, y, s, s, s * 0.27f, Draw.withAlpha(Draw.lerpColor(0xFFFFFF, 0xDADADA, e), a));
        Draw.icon(g, icon, x + s / 2, y + s / 2, s * 0.55f, Draw.withAlpha(0x000000, a));
        focusRing(g, key, x, y, s, s, s * 0.27f, a);
        addHit(key, x, y, s, s, action);
    }

    /**
     * Barre du haut : profil, mods, options, quitter dans une surface pleine comme les cartes. Chaque entrée
     * porte une icône ; au survol elle devient une pilule blanche. right = bord droit.
     */
    private void dock(GuiGraphics g, float right, float y, int mx, int my, float a) {
        String nick = minecraft.getGameProfile().name();
        // « Host world » (façon Essential) : choisir un monde, il s'ouvre aux amis invités ; seulement avec le tunnel e4mc
        boolean host = gg.aurora.Host.available();
        String[] keys = host ? new String[]{"profile", "host", "mods", "options", "quit"} : new String[]{"profile", "mods", "options", "quit"};
        String[] labels = host ? new String[]{nick, "Host world", "Mods", "Options", "Quit"} : new String[]{nick, "Mods", "Options", "Quit"};
        String[] icons = host ? new String[]{null, Icons.GLOBE, Icons.LAYERS, Icons.GEAR, null} : new String[]{null, Icons.LAYERS, Icons.GEAR, null};
        Runnable profile = () -> minecraft.setScreen(new ProfileScreen(this)), mods = () -> minecraft.setScreen(new ModsScreen(this)),
                options = () -> minecraft.setScreen(new OptionsScreen(this, minecraft.options)), stop = () -> minecraft.stop(),
                hostWorld = () -> {
                    gg.aurora.Host.hostNextWorld();
                    openSingleplayer();
                };
        Runnable[] acts = host ? new Runnable[]{profile, hostWorld, mods, options, stop} : new Runnable[]{profile, mods, options, stop};
        int n = keys.length;
        float h = 26, pad = 3, sc = 1f;
        float[] ws = new float[n];
        float total = pad * 2;
        for (int i = 0; i < n; i++) {
            ws[i] = Draw.width(labels[i], sc) + 20 + (i < n - 1 ? 15 : 0);
            total += ws[i];
        }
        float x = right - total;
        Draw.rrect(g, x, y, total, h, h / 2, Draw.withAlpha(Theme.TILE, a));
        float ix = x + pad;
        for (int i = 0; i < n; i++) {
            float iw = ws[i], iy = y + pad, ih = h - 2 * pad;
            boolean on = entered && enterT >= 1 && mx >= ix && mx <= ix + iw && my >= iy && my <= iy + ih;
            float e = hv(keys[i], on);
            boolean quit = i == n - 1;
            if (e > 0.01f) Draw.rrect(g, ix, iy, iw, ih, ih / 2, Draw.withAlpha(quit ? 0xE5484D : 0xFFFFFF, e * a));
            int fg = Draw.lerpColor(Theme.TEXT, quit ? 0xFFFFFF : 0x000000, e);
            float tx = ix + 10;
            if (i == 0 && skin != null) {
                PlayerFaceRenderer.draw(g, gg.aurora.Skins.mine(skin.get()), Math.round(tx), Math.round(iy + ih / 2 - 5.5f), 11);
                tx += 15;
            } else if (icons[i] != null) {
                Draw.icon(g, icons[i], tx + 5, iy + ih / 2, 10, Draw.withAlpha(fg, a));
                tx += 15;
            }
            Draw.text(g, labels[i], tx, iy + ih / 2 - 4 * sc + 0.5f, sc, Draw.withAlpha(quit && e < 0.5f ? Theme.TEXT_DIM : fg, a));
            if (i == n - 2) Draw.rect(g, ix + iw + 0.5f, y + 8, 0.6f, h - 16, Draw.withAlpha(0xFFFFFF, 0.12f * a));
            focusRing(g, keys[i], ix, iy, iw, ih, ih / 2, a);
            addHit(keys[i], ix, iy, iw, ih, acts[i]);
            ix += iw;
        }
    }

    /** Carte « Récents » : les derniers mondes et serveurs, empilés ; état vide ou chargement à la place. */
    private void drawRecents(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a) {
        Draw.rrect(g, x, y, w, h, 14, Draw.withAlpha(Theme.TILE, a));
        float px = x + 14;
        title(g, "Recent", px, y + 12, 0.36f, Draw.withAlpha(Theme.TEXT, a));
        viewAll(g, x + w - 6, y + 8, mx, my, a);
        float ly = y + 32, inner = w - 20, room = y + h - 10 - ly;
        List<Recent> rec = recents();
        if (rec.isEmpty()) {
            String msg = worldsError != null ? worldsError : worlds == null ? "Loading your worlds…" : "No worlds or servers yet";
            card(g, "empty", x + 10, ly, inner, Math.min(40, room), "+", msg,
                    worldsError != null ? "Open Singleplayer to check them" : "Create a world to start playing", mx, my, a, this::openSingleplayer);
            return;
        }
        float rowH = Math.max(30, Math.min(44, (room - 2 * 4) / 3));
        for (int i = 0; i < rec.size() && ly + rowH <= y + h - 8; i++, ly += rowH + 4) {
            recentRow(g, "recent" + i, x + 10, ly, inner, rowH, rec.get(i), mx, my, a);
        }
    }

    /**
     * « View all » dans l'en-tête de la carte : lien discret (texte gris, pilule au survol) vers la liste Multijoueur.
     * right = bord droit, y = haut de la pilule (centrée sur les capitales du titre).
     */
    private void viewAll(GuiGraphics g, float right, float y, int mx, int my, float a) {
        String label = "View all";
        float sc = 0.9f, h = 16, w = Draw.width(label, sc) + 16, x = right - w;
        boolean on = entered && enterT >= 1 && mx >= x && mx <= x + w && my >= y && my <= y + h;
        float e = hv("recentAll", on);
        if (e > 0.01f) Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(Theme.ROW_HOVER, e * a));
        Draw.text(g, label, x + 8, y + h / 2 - 4 * sc + 0.5f, sc, Draw.withAlpha(Draw.lerpColor(Theme.TEXT_DIM, Theme.TEXT, e), a));
        focusRing(g, "recentAll", x, y, w, h, h / 2, a);
        addHit("recentAll", x, y, w, h, this::openMultiplayer);
    }

    /**
     * Ligne « récente » façon liste Multijoueur : icône du serveur ou du monde, nom, MOTD ou description du monde ;
     * à droite joueurs + signal et ping (serveur) ou date de dernière partie (monde).
     */
    private void recentRow(GuiGraphics g, String key, float x, float y, float w, float h, Recent rc, int mx, int my, float a) {
        boolean on = entered && enterT >= 1 && mx >= x && mx <= x + w && my >= y && my <= y + h;
        float e = hv(key, on);
        int bg = Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e);
        Draw.rrect(g, x, y, w, h, 10, Draw.withAlpha(bg, a));
        Draw.ring(g, x, y, w, h, 10, Draw.withAlpha(0xFFFFFF, 0.45f * e * a));
        ServerData d = rc.server();
        if (d != null) ping(d);

        // icône carrée, rayon concentrique à celui de la ligne
        float s = h - 8, ix = x + 4, iy = y + 4;
        Identifier tex = icon(rc);
        if (tex != null) {
            Draw.image(g, tex, ix, iy, s, s, 64, 64, 0, 0, 64, 64, Draw.withAlpha(0xFFFFFF, a));
            Draw.cornerMask(g, ix, iy, s, s, 6, Draw.withAlpha(bg, a));
        } else {
            Draw.rrect(g, ix, iy, s, s, 6, Draw.withAlpha(0x333333, a));
            Draw.centered(g, Draw.title(rc.name().substring(0, 1).toUpperCase()), ix + s / 2, y + h / 2 - CAP * 0.36f / 2 + CAP_ABOVE * 0.36f, 0.36f, Draw.withAlpha(Theme.TEXT, a));
        }

        // police pixel du jeu à un multiple entier de pixels réels : les MOTD sont dessinés pour elle
        float k = (float) minecraft.getWindow().getGuiScale() * zoom, ms = Math.max(1, Math.round(0.85f * k)) / k, pitch = 9 * ms;
        int lines = Math.max(1, Math.min(2, (int) ((h - 22) / pitch)));
        float tx = ix + s + 8, right = x + w - 8, ty = y + (h - (10 + lines * pitch)) / 2 + 0.5f, dy = ty + 11;

        // colonne de droite
        float rw1 = 0, rw2 = 0;
        if (d != null) {
            var st = d.state();
            boolean up = st == ServerData.State.SUCCESSFUL || st == ServerData.State.INCOMPATIBLE;
            int level = !up ? 0 : d.ping < 150 ? 5 : d.ping < 300 ? 4 : d.ping < 600 ? 3 : d.ping < 1000 ? 2 : 1;
            for (int b = 0; b < 5; b++) {
                float bh = 2 + b * 1.5f;
                Draw.rect(g, right - 11.5f + b * 2.5f, ty + 7.5f - bh, 1.5f, bh, Draw.withAlpha(b < level ? Theme.TEXT : 0x3A3A3A, a));
            }
            rw1 = 15;
            String count = st == ServerData.State.SUCCESSFUL && d.players != null ? d.players.online() + " / " + d.players.max()
                    : st == ServerData.State.INCOMPATIBLE && d.version != null ? d.version.getString()
                    : st == ServerData.State.UNREACHABLE ? "Offline" : "";
            if (!count.isEmpty()) {
                count = fit(count, 0.9f, w * 0.35f);
                float cw = Draw.width(count, 0.9f);
                Draw.text(g, count, right - 15 - cw, ty + 0.5f, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
                rw1 += cw + 6;
            }
            if (up && d.ping >= 0) {
                String pingText = d.ping + " ms";
                rw2 = Draw.width(pingText, 0.85f) + 6;
                Draw.text(g, pingText, right - rw2 + 6, dy, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            }
        } else if (rc.at() > 0) {
            String when = ago(rc.at());
            rw1 = Draw.width(when, 0.9f) + 6;
            Draw.text(g, when, right - rw1 + 6, ty + 0.5f, 0.9f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        }

        Draw.text(g, fit(rc.name(), 1f, right - rw1 - tx), tx, ty, 1f, Draw.withAlpha(Theme.TEXT, a));
        float dw = right - rw2 - tx;
        boolean motd = d != null && (d.state() == ServerData.State.SUCCESSFUL || d.state() == ServerData.State.INCOMPATIBLE)
                && d.motd != null && !d.motd.getString().isBlank();
        if (motd) {
            // vrai MOTD : ses couleurs et sa mise en page, dans la police pour laquelle il a été écrit
            List<FormattedCharSequence> split = minecraft.font.split(d.motd, Math.max(1, (int) (dw / ms)));
            for (int i = 0; i < Math.min(lines, split.size()); i++) pixelText(g, trimLeft(split.get(i)), tx, dy + i * pitch, ms, k, Draw.withAlpha(Theme.TEXT_DIM, a));
        } else if (d != null) {
            var st = d.state();
            String msg = st == ServerData.State.INITIAL || st == ServerData.State.PINGING ? "Pinging…"
                    : st == ServerData.State.UNREACHABLE && d.motd != null && !d.motd.getString().isBlank() ? d.motd.getString() : d.ip;
            Draw.text(g, fit(msg, 0.9f, dw), tx, dy, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        } else {
            String info = rc.world() != null ? rc.world().getInfo().getString() : rc.detail();
            Draw.text(g, fit(info, 0.9f, dw), tx, dy, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
        focusRing(g, key, x, y, w, h, 10, a);
        addHit(key, x, y, w, h, rc.action());
    }

    /** Sans les espaces de tête : les MOTD se centrent avec des espaces pour la liste vanilla, ici tout est aligné à gauche. */
    private static FormattedCharSequence trimLeft(FormattedCharSequence seq) {
        return sink -> {
            boolean[] lead = {true};
            return seq.accept((i, style, cp) -> {
                if (lead[0] && Character.isWhitespace(cp)) return true;
                lead[0] = false;
                return sink.accept(i, style, cp);
            });
        };
    }

    /** Texte déjà mis en forme (MOTD) dans la police du jeu, calé sur les pixels réels. */
    private void pixelText(GuiGraphics g, FormattedCharSequence seq, float x, float y, float scale, float k, int argb) {
        if ((argb >>> 24) < 4) return;
        g.pose().pushMatrix();
        g.pose().translate(Math.round(x * k) / k, Math.round(y * k) / k);
        g.pose().scale(scale, scale);
        g.drawString(minecraft.font, seq, 0, 0, argb, false);
        g.pose().popMatrix();
    }

    /** Ligne « récente » : pastille à l'initiale, nom, détail ; liseré clair au survol (comme le launcher). */
    private void card(GuiGraphics g, String key, float x, float y, float w, float h, String initial, String title, String sub,
                      int mx, int my, float a, Runnable action) {
        boolean on = entered && enterT >= 1 && mx >= x && mx <= x + w && my >= y && my <= y + h;
        float e = hv(key, on);
        Draw.rrect(g, x, y, w, h, 10, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e), a));
        Draw.ring(g, x, y, w, h, 10, Draw.withAlpha(0xFFFFFF, 0.45f * e * a));
        float s = Math.min(h - 10, 26), sy = y + (h - s) / 2;
        Draw.rrect(g, x + 8, sy, s, s, 7, Draw.withAlpha(0x333333, a));
        Draw.centered(g, Draw.title(initial), x + 8 + s / 2, y + h / 2 - CAP * 0.36f / 2 + CAP_ABOVE * 0.36f, 0.36f, Draw.withAlpha(Theme.TEXT, a));
        float tx = x + 8 + s + 10, tw = w - (tx - x) - 8;
        Draw.text(g, fit(title, 1f, tw), tx, y + h / 2 - 10, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, fit(sub, 0.9f, tw), tx, y + h / 2 + 1.5f, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        focusRing(g, key, x, y, w, h, 10, a);
        addHit(key, x, y, w, h, action);
    }

    /** Coupe un texte trop long avec « … ». */
    private static String fit(String s, float scale, float max) {
        if (Draw.width(s, scale) <= max) return s;
        while (s.length() > 1 && Draw.width(s + "…", scale) > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    /** Amis Paranoia en ligne (service Paranoia) ; un clic ouvre la page Amis. */
    private void drawFriends(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a) {
        boolean on = entered && enterT >= 1 && mx >= x && mx <= x + w && my >= y && my <= y + h;
        Draw.rrect(g, x, y, w, h, 14, Draw.withAlpha(Theme.TILE, a));
        float px = x + 14, py = y + 12;
        title(g, "Friends", px, py, 0.36f, Draw.withAlpha(Theme.TEXT, a));
        List<Friends.Friend> all = Friends.all(), online = new ArrayList<>();
        for (Friends.Friend f : all) if (f.online()) online.add(f);
        // messages non lus d'abord, puis par nom
        online.sort(Comparator.<Friends.Friend>comparingInt(f -> -Friends.unread(f.id())).thenComparing(f -> f.name().toLowerCase(java.util.Locale.ROOT)));
        int requests = Friends.incoming().size();
        // compteur à droite du titre, sur la ligne des capitales
        String state = !Friends.connected ? Friends.status : online.size() + " / " + all.size() + " online";
        float tw0 = Draw.width(Draw.title("Friends"), 0.36f);
        state = fit(state, 0.9f, w - 28 - tw0 - 10);
        Draw.text(g, state, x + w - 14 - Draw.width(state, 0.9f), py + 1.8f, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));

        // une ligne pleine par ami en ligne, comme les récents : tête + présence, pseudo, serveur ; clic = conversation
        float ly = y + 32, inner = w - 20, bottom = y + h - 36, rowH = 30;
        boolean overRow = false;
        int shown = 0;
        for (; shown < online.size() && ly + rowH <= bottom; shown++, ly += rowH + 4) {
            overRow |= friendRow(g, online.get(shown), x + 10, ly, inner, rowH, mx, my, a);
        }
        if (online.isEmpty() && ly + 18 <= bottom) {
            String msg = !Friends.connected ? "Friends are offline" : all.isEmpty() ? "No friends yet" : "Nobody online right now";
            Draw.text(g, fit(msg, 0.95f, inner), px, ly + 4, 0.95f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        }
        float e = hv("friends", on && !overRow);
        Draw.ring(g, x, y, w, h, 14, Draw.withAlpha(0xFFFFFF, 0.3f * e * a));
        // action explicite en bas de la carte (la carte entière reste cliquable)
        String cta = requests > 0 ? "See requests" : all.isEmpty() ? "Add friends" : "Open friends";
        if (requests == 0 && shown < online.size()) cta += "  +" + (online.size() - shown); // amis en ligne qui ne rentrent pas
        float cw = Draw.width(cta, 0.95f) + 22;
        Draw.rrect(g, px, y + h - 30, cw, 18, 9, Draw.withAlpha(Draw.lerpColor(Theme.ROW_HOVER, 0x333333, e), a));
        Draw.centered(g, cta, px + cw / 2, y + h - 30 + 5, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        focusRing(g, "friends", x, y, w, h, 14, a);
        addHit("friends", x, y, w, h, () -> minecraft.setScreen(new FriendsScreen(this)));
    }

    /** Ligne d'un ami en ligne (style des MP) : panneau plein, tête 20 px avec pastille verte, pseudo et serveur. Vrai au survol. */
    private boolean friendRow(GuiGraphics g, Friends.Friend f, float x, float y, float w, float h, int mx, int my, float a) {
        String key = "friend_" + f.id();
        boolean on = entered && enterT >= 1 && mx >= x && mx <= x + w && my >= y && my <= y + h;
        float e = hv(key, on);
        int fill = Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e);
        Draw.rrect(g, x, y, w, h, 10, Draw.withAlpha(fill, a));
        Draw.ring(g, x, y, w, h, 10, Draw.withAlpha(0xFFFFFF, 0.45f * e * a));
        float s = 20, hx = x + 6, hy = y + (h - s) / 2;
        FriendsScreen.face(g, f.id(), f.name(), hx, hy, (int) s, a);
        Draw.rrect(g, hx + s - 6, hy + s - 6, 9, 9, 4.5f, Draw.withAlpha(fill, a));
        Draw.rrect(g, hx + s - 5, hy + s - 5, 7, 7, 3.5f, Draw.withAlpha(0x5EE6A8, a));
        int unread = Friends.unread(f.id());
        String u = unread > 9 ? "9+" : String.valueOf(unread);
        float uw = unread > 0 ? Math.max(12, Draw.width(u, 0.72f) + 7) : 0;
        float tx = hx + s + 9, tw = x + w - tx - 8 - (unread > 0 ? uw + 6 : 0);
        Component name = FriendsScreen.styledName(f.id(), f.name());
        Draw.text(g, Draw.width(name, 1f) <= tw ? name : Draw.ui(fit(f.name(), 1f, tw)), tx, y + h / 2 - 9.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
        String server = f.server() != null && !f.server().isEmpty() ? f.server() : "Online";
        Draw.text(g, fit(server, 0.9f, tw), tx, y + h / 2 + 1.5f, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        if (unread > 0) {
            Draw.rrect(g, x + w - 8 - uw, y + h / 2 - 5.5f, uw, 11, 5.5f, Draw.withAlpha(Theme.accent(), a));
            Draw.centered(g, u, x + w - 8 - uw / 2, y + h / 2 - 3.3f, 0.72f, Draw.withAlpha(0xFFFFFF, a));
        }
        focusRing(g, key, x, y, w, h, 10, a);
        UUID id = f.id();
        addHit(key, x, y, w, h, () -> minecraft.setScreen(new FriendsScreen(this, id)));
        return on;
    }

    /** Bloc violet plein (l'accent de la DA) : ouvre le menu du client. Le fantôme déborde, coupé par la carte. */
    private void drawClient(GuiGraphics g, float x, float y, float w, float h, int mx, int my, float a) {
        boolean on = entered && enterT >= 1 && mx >= x && mx <= x + w && my >= y && my <= y + h;
        float e = hv("client", on);
        int acc = Theme.accent(), ink = Theme.on(acc);
        Draw.rrect(g, x, y, w, h, 14, Draw.withAlpha(Draw.lerpColor(acc, 0xFFFFFF, 0.08f * e), a));
        float gs = Math.min(h * 0.95f, w * 0.62f);
        g.enableScissor((int) x, (int) y, (int) Math.ceil(x + w), (int) Math.ceil(y + h));
        Draw.image(g, LOGO, x + w - gs * 0.82f, y + h * 0.16f + (1 - e) * 3, gs, gs, 256, 256, 0, 0, 256, 256, Draw.withAlpha(0xFFFFFF, a));
        g.disableScissor();
        title(g, "CLIENT.", x + 14, y + h - 34, 0.46f, Draw.withAlpha(ink, a));
        Draw.text(g, "Modules, HUD, cosmetics", x + 14, y + h - 18, 0.95f, Draw.withAlpha(ink, 0.85f * a));
        focusRing(g, "client", x, y, w, h, 14, a);
        addHit("client", x, y, w, h, () -> minecraft.setScreen(new ClickGuiScreen(this)));
    }

    // ===================================================================== joueur

    /** Orientation du corps une fois arrivé : de trois quarts, tourné vers le texte de la carte. */
    private static final float FACING = 208;

    /** Vitesse de marche (blocs/s, la marche vanilla est à 4,3), accélération et décélération (blocs/s²). */
    private static final float WALK_SPEED = 3.6f, WALK_ACC = 9f, WALK_DEC = 7f;

    private void stepWalk(float dt) {
        float remaining = walkTotal - walkDist;
        // vitesse max permettant de s'arrêter pile à l'arrivée (v² = 2·a·d)
        float brake = (float) Math.sqrt(2 * WALK_DEC * Math.max(0, remaining));
        float top = Settings.menuAnim == 3 ? WALK_SPEED * 0.72f : WALK_SPEED;
        walkVel = Math.min(Math.min(top, brake), walkVel + WALK_ACC * dt);
        walkDist = Math.min(walkTotal, walkDist + walkVel * dt);
        // comme le jeu : la phase des jambes avance de ~4 unités par bloc parcouru, l'amplitude suit la vitesse
        walkPos += walkVel * dt * 4f;
        float targetAmp = Math.min(0.6f, walkVel * 4f / 20f * 0.75f);
        walkAmp += (targetAmp - walkAmp) * (1 - (float) Math.exp(-dt * 12));
        if (walkTotal - walkDist < 0.003f && walkVel < 0.4f) {
            arrived = true;
            walkVel = 0;
        }
    }

    // ---- joueur cliquable
    /** Survol lissé du joueur (0..1), hauteur et vitesse du saut (pixels, pixels/s), Wardrobe à ouvrir à l'atterrissage. */
    private float playerHover, hopY, hopV, hopClock = -1;

    private void openWardrobe() {
        minecraft.setScreen(new WardrobeScreen(this));
    }

    /** Clic sur le joueur : petit saut, le Wardrobe s'ouvre en haut du saut. */
    private void hopToWardrobe() {
        if (hopClock >= 0) return;
        if (!Settings.anim()) {
            openWardrobe();
            return;
        }
        hopV = -1; // armé : la vitesse dépend de l'échelle, posée au prochain pas
        hopClock = 0;
    }

    private void stepHop(float dt, float scale) {
        if (hopClock < 0) return;
        float grav = 10f * scale;
        if (hopV == -1) hopV = (float) Math.sqrt(2 * grav * 0.22f * scale);
        hopClock += dt;
        hopV -= grav * dt;
        hopY = Math.max(0, hopY + hopV * dt);
        if (hopClock >= 0.24f) {
            hopClock = -1;
            hopY = hopV = 0;
            openWardrobe();
        }
    }

    /** Le joueur (feetY = position des pieds), tête orientée vers la souris une fois arrivé ; lift le soulève (saut, survol). */
    private void renderAvatar(GuiGraphics g, int mx, int my, float cx, float feetY, float scale, float walk, float lift) {
        AvatarRenderState s = avatar;
        refreshSkin();
        s.skin = gg.aurora.Skins.mine(skin.get());
        s.entityType = EntityType.PLAYER;
        s.id = CosmeticsLayer.PREVIEW_ID;
        s.showHat = s.showJacket = s.showLeftPants = s.showRightPants = s.showLeftSleeve = s.showRightSleeve = true;
        s.showCape = true;
        s.capeFlap = 0.15f + 0.1f * (float) Math.sin(time * 1.3f);
        s.capeLean = 4f;
        s.ageInTicks = time * 20;
        s.scale = 1;
        s.ageScale = 1;
        s.boundingBoxWidth = 0.6f;
        s.boundingBoxHeight = 1.8f;
        s.eyeHeight = 1.62f;
        s.lightCoords = 15728880;
        s.outlineColor = 0;
        if (arrived) walkAmp += (0 - walkAmp) * (1 - (float) Math.exp(-frameDt * 12));
        s.walkAnimationPos = walkPos;
        s.walkAnimationSpeed = walkAmp;
        // la cape suit le mouvement
        s.capeFlap += walkAmp * 0.5f;
        s.capeLean += walkAmp * 22f;
        s.nameTag = null;

        float eyeY = feetY - 1.62f * scale;
        float dx = (cx - mx) / (scale * 1.6f), dy = (eyeY - my) / (scale * 1.6f);
        float targetYaw = Math.max(-45, Math.min(45, (float) Math.toDegrees(Math.atan(dx)) * 0.8f));
        float targetPitch = Math.max(-28, Math.min(28, (float) -Math.toDegrees(Math.atan(dy)) * 0.6f));
        if (!entered || !arrived) targetYaw = targetPitch = 0;
        // de profil pendant la marche (vers la gauche), puis face à l'écran
        // au survol il se tourne vers toi
        bodyYaw = Draw.smooth(bodyYaw, arrived ? FACING - 24 * playerHover : 270, 6, frameDt);
        headYaw = Draw.smooth(headYaw, targetYaw, 10, frameDt);
        headPitch = Draw.smooth(headPitch, targetPitch, 10, frameDt);
        s.bodyRot = bodyYaw;
        s.yRot = headYaw;
        s.xRot = headPitch;

        // ombre au sol
        Draw.image(g, GLOW, cx - scale * 0.7f, feetY - scale * 0.12f, scale * 1.4f, scale * 0.24f, 96, 96, 0, 0, 96, 96,
                Draw.withAlpha(0x000000, 0.6f));

        float half = scale * 1.4f;
        float centerY = feetY - 0.9f * scale - lift;
        int x0 = Math.round(cx - half), x1 = Math.round(cx + half);
        int y0 = Math.round(centerY - half), y1 = Math.round(centerY + half);
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf cam = new Quaternionf().rotateX((float) Math.toRadians(4));
        rot.mul(cam);
        Draw.entity3d(g, s, scale, new Vector3f(0, 0.9f + 0.0625f, 0), rot, cam, x0, y0, x1, y1);
    }

    // ===================================================================== entrées

    private void enter() {
        if (entered) return;
        entered = true;
        entering = true;
        walkClock = 0;
        ghostClock = 0;
        walkDist = walkVel = walkAmp = 0;
        // minimaliste : le joueur est déjà en place, pas de marche
        arrived = Settings.menuAnim <= 1;
        if (arrived) bodyYaw = FACING;
        Sfx.open();
    }

    private void activate(Hit hit) {
        Sfx.click(1f);
        hit.action().run();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean dbl) {
        if (zoom != 1) event = new MouseButtonEvent(event.x() / zoom, event.y() / zoom, event.buttonInfo());
        if (!entered) {
            enter();
            return true;
        }
        if (enterT < 1) return true;
        for (Hit hit : hits) {
            if (inside((int) event.x(), (int) event.y(), hit)) {
                focus = null;
                activate(hit);
                return true;
            }
        }
        return super.mouseClicked(event, dbl);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (!entered) {
            enter();
            return true;
        }
        int key = event.key();
        if (key == GLFW.GLFW_KEY_TAB && !hits.isEmpty()) {
            int i = -1;
            for (int k = 0; k < hits.size(); k++) if (hits.get(k).key().equals(focus)) i = k;
            boolean back = (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0;
            i = back ? (i <= 0 ? hits.size() - 1 : i - 1) : (i + 1) % hits.size();
            focus = hits.get(i).key();
            return true;
        }
        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) && focus != null) {
            for (Hit hit : hits) {
                if (hit.key().equals(focus)) {
                    activate(hit);
                    return true;
                }
            }
        }
        return super.keyPressed(event);
    }

    private float debugMx = -1, debugMy;

    /** Dev : fige l'entrée à un avancement donné (captures du vol du fantôme). */
    public void debugEnterAt(float t) {
        entered = t > 0;
        entering = false;
        enterT = Math.min(1, t * 2);
        ghostClock = t * FLY;
    }

    /** Dev : lance l'animation d'entrée. */
    public void debugEnter() {
        enter();
    }

    /** Dev : avancement de l'arrivée du joueur (0..1). */
    public float walkProgress() {
        return walkClock < 0 ? 0 : arrived ? 1 : walkDist / walkTotal;
    }

    private final float[] playerAt = new float[2];

    /** Dev : souris sur le joueur. */
    public void debugHoverPlayer() {
        debugMouse(playerAt[0], playerAt[1]);
    }

    /** Dev : clic sur le joueur (saut puis Wardrobe). */
    public void debugClickPlayer() {
        hopToWardrobe();
    }

    /** Dev : position de souris simulée (fraction de l'écran). */
    public void debugMouse(float x, float y) {
        debugMx = x;
        debugMy = y;
    }
    /** Dev : survole la première cible dont la clé commence par ce préfixe (vrai si trouvée). */
    public boolean debugHoverHit(String prefix) {
        for (Hit hit : hits) if (hit.key().startsWith(prefix)) {
            debugMouse((hit.x() + hit.w() / 2) / width, (hit.y() + hit.h() / 2) / height);
            return true;
        }
        return false;
    }

    /** Dev : clique la première cible dont la clé commence par ce préfixe. */
    public void debugClickHit(String prefix) {
        for (Hit hit : hits) if (hit.key().startsWith(prefix)) {
            activate(hit);
            return;
        }
    }
}
