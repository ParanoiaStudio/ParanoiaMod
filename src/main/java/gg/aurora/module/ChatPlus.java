package gg.aurora.module;

import com.google.gson.JsonElement;
import com.mojang.authlib.GameProfile;
import gg.aurora.mixin.ChatComponentAccessor;
import gg.aurora.ui.Draw;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Theme;
import gg.aurora.ui.Toasts;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.objects.PlayerSprite;
import net.minecraft.world.item.component.ResolvableProfile;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chat amélioré : horodatage, têtes des joueurs, onglets Global / MP / Système (filtre d'affichage),
 * et masquage des messages privés en mode stream. Toujours actifs, même module coupé : onglet Historique
 * (messages et commandes envoyés) et copie d'un message au clic.
 */
public final class ChatPlus {
    private ChatPlus() {}

    public enum Cat { GLOBAL, PM, SYSTEM }

    public static final String[] TABS = {"All", "Global", "MP", "System", "History"};
    /** Onglet Historique : la liste des messages envoyés remplace le chat reçu. */
    public static final int HISTORY = 4;
    /** 0 = tout, 1 = global, 2 = MP, 3 = système, 4 = historique. */
    public static int tab = 0;
    /** Onglet repris en quittant l'historique (l'historique ne doit pas rester dans le chat du HUD). */
    private static int lastTab = 0;
    // module coupé ou onglets masqués : seulement « Chat » et « History »
    private static final int[] ALL_TABS = {0, 1, 2, 3, HISTORY}, MINI_TABS = {0, HISTORY};
    private static final String[] MINI_LABELS = {"Chat", "History"};

    /** Ce qu'on retient d'un message affiché : catégorie, texte brut (sans heure ni tête), JSON pour la sauvegarde. */
    record Meta(Cat cat, String raw, JsonElement json, boolean divider) {}

    private static final Map<GuiMessage, Meta> META = Collections.synchronizedMap(new IdentityHashMap<>());
    /** Ordre d'arrivée : l'IdentityHashMap n'en a pas, c'est lui qui dit quels messages oublier. */
    private static final ArrayDeque<GuiMessage> ORDER = new ArrayDeque<>();
    private static final int KEEP = ChatHistory.MAX_MESSAGES + 200;

    // message en cours d'ajout (posé par les évènements de réception, lu par le mixin d'ajout)
    private static Cat pendingCat;
    private static GameProfile pendingSender;
    private static Cat currentCat = Cat.SYSTEM;
    private static String currentRaw = "";
    /** Message d'une session précédente en cours d'ajout (ChatHistory) : ni redécoré, ni journalisé, ni re-sauvegardé. */
    static Meta restoring;

    private static final Pattern PM_PATTERN = Pattern.compile(
            "(?i)(whispers to you|you whisper to|chuchote|te chuchote|vous chuchote|\\bmp\\b|\\[msg\\]|\\bfrom \\w+:|\\bto \\w+:|-> ?(me|moi)\\b|\\b(me|moi) ?->)");
    private static final Pattern NAME_PATTERN = Pattern.compile("^(?:\\[[^\\]]{1,24}\\] ?)*<?([A-Za-z0-9_]{3,16})>?(?: »|:| >| ») ");

    /** Message de joueur signé (évènement Fabric avant affichage). */
    public static boolean onChat(Component message, GameProfile sender, ChatType.Bound params) {
        if (gg.aurora.waypoint.WaypointShare.onMessage(message)) return false;
        boolean pm = params != null && params.chatType().unwrapKey()
                .map(k -> k == ChatType.MSG_COMMAND_INCOMING || k == ChatType.MSG_COMMAND_OUTGOING).orElse(false);
        if (pm && ClientModules.hidePm()) {
            maskedPm();
            return false;
        }
        pendingCat = pm ? Cat.PM : Cat.GLOBAL;
        pendingSender = sender;
        return true;
    }

    /** Message système / non signé (beaucoup de serveurs envoient le chat ainsi). */
    public static boolean onGame(Component message, boolean overlay) {
        if (overlay) return true;
        if (gg.aurora.waypoint.WaypointShare.onMessage(message)) return false;
        String s = message.getString();
        boolean pm = PM_PATTERN.matcher(s).find();
        if (pm && ClientModules.hidePm()) {
            maskedPm();
            return false;
        }
        pendingSender = null;
        if (pm) {
            pendingCat = Cat.PM;
        } else {
            Matcher m = NAME_PATTERN.matcher(s);
            PlayerInfo info = m.find() ? playerInfo(m.group(1)) : null;
            pendingCat = info != null ? Cat.GLOBAL : Cat.SYSTEM;
            if (info != null) pendingSender = info.getProfile();
        }
        return true;
    }

    private static void maskedPm() {
        Minecraft.getInstance().gui.getChat().addMessage(Component.literal("✉ Private message hidden (stream mode)").withStyle(ChatFormatting.DARK_GRAY));
    }

    private static PlayerInfo playerInfo(String name) {
        var conn = Minecraft.getInstance().getConnection();
        return conn == null ? null : conn.getPlayerInfo(name);
    }

    /** Transforme le message au moment de l'ajout : heure + tête du joueur. */
    public static Component decorate(Component msg) {
        if (restoring != null) {
            // déjà décoré lors de la session d'origine (heure d'origine comprise)
            currentCat = restoring.cat();
            currentRaw = restoring.raw();
            return msg;
        }
        currentCat = pendingCat != null ? pendingCat : Cat.SYSTEM;
        GameProfile sender = pendingSender;
        pendingCat = null;
        pendingSender = null;
        currentRaw = msg == null ? "" : msg.getString();
        if (msg == null || !ClientModules.CHAT.enabled) return msg;
        MutableComponent out = Component.empty();
        if (ClientModules.CHAT.flag("time", true)) {
            int fmt = (int) ClientModules.CHAT.opt("timeFmt", 0);
            String pattern = ClientModules.TIME_FORMATS[Math.max(0, Math.min(ClientModules.TIME_FORMATS.length - 1, fmt))];
            String time = LocalTime.now().format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH));
            out.append(Component.literal("[" + time + "] ")
                    .withStyle(Style.EMPTY.withColor(TextColor.fromRgb((int) ClientModules.CHAT.opt("timeColor", 0x6E6A80)))));
        }
        if (sender != null && ClientModules.CHAT.flag("heads", true)) {
            out.append(Component.object(new PlayerSprite(ResolvableProfile.createResolved(sender), true))).append(" ");
        }
        return out.getSiblings().isEmpty() ? msg : out.append(msg);
    }

    /** Message ajouté à l'historique : retient sa catégorie, son texte brut et sa forme sauvegardable. */
    public static void track(GuiMessage msg) {
        Meta m = restoring != null ? restoring : new Meta(currentCat, currentRaw, ChatHistory.encode(msg.content()), false);
        if (restoring == null) ChatHistory.dirty = true;
        synchronized (META) {
            META.put(msg, m);
            ORDER.addLast(msg);
            // un peu plus que l'historique du chat : on oublie les plus anciens, déjà sortis de la liste vanilla
            while (ORDER.size() > KEEP) META.remove(ORDER.pollFirst());
        }
    }

    static Meta meta(GuiMessage msg) {
        return META.get(msg);
    }

    /** Déconnexion : le chat est vidé, ses métadonnées aussi. */
    static void forget() {
        synchronized (META) {
            META.clear();
            ORDER.clear();
        }
    }

    public static boolean restoring() {
        return restoring != null;
    }

    /** Le message doit-il être affiché avec l'onglet courant ? */
    public static boolean visible(GuiMessage msg) {
        if (tab == HISTORY) return buildingHistory;
        if (!ClientModules.CHAT.enabled || !ClientModules.CHAT.flag("tabs", true) || tab == 0) return true;
        // le filtre peut passer avant l'enregistrement du message : on prend alors le message en cours
        Meta m = META.get(msg);
        if (m == null) m = restoring;
        if (m != null && m.divider()) return true;
        Cat c = m != null ? m.cat() : currentCat;
        return switch (tab) {
            case 1 -> c == Cat.GLOBAL;
            case 2 -> c == Cat.PM;
            default -> c == Cat.SYSTEM;
        };
    }

    public static void setTab(int t) {
        if (t == HISTORY && tab != HISTORY) lastTab = tab;
        tab = t;
        Minecraft.getInstance().gui.getChat().rescaleChat();
    }

    /** Écran de chat fermé : retour au chat reçu, sinon le HUD afficherait l'historique. */
    public static void onChatClosed() {
        if (tab == HISTORY) setTab(lastTab);
    }

    private static boolean fullTabs() {
        return ClientModules.CHAT.enabled && ClientModules.CHAT.flag("tabs", true);
    }

    // ---------------------------------------------------------------- onglet Historique

    /** Messages de l'onglet Historique, du plus récent au plus ancien (même ordre que allMessages). */
    private static final List<GuiMessage> HISTORY_VIEW = new ArrayList<>();
    /** Ligne « rien d'envoyé » : affichée, jamais copiée. */
    private static GuiMessage historyHint;
    private static boolean buildingHistory;
    private static final Style SENT_MSG = Style.EMPTY.withColor(TextColor.fromRgb(0xE4E1EE));
    private static final Style SENT_CMD = Style.EMPTY.withColor(TextColor.fromRgb(0x9AA6C8));

    /**
     * Remplace la reconstruction des lignes du chat quand l'onglet Historique est ouvert : les lignes viennent
     * des messages envoyés (retour à la ligne, défilement et rendu restent ceux de vanilla). true = géré.
     */
    public static boolean refreshHistory(ChatComponent chat) {
        if (tab != HISTORY) return false;
        ChatComponentAccessor acc = (ChatComponentAccessor) chat;
        acc.aurora$trimmed().clear();
        HISTORY_VIEW.clear();
        historyHint = null;
        int now = guiTicks();
        buildingHistory = true;
        try {
            var sent = chat.getRecentChat();
            if (sent.isEmpty()) {
                historyHint = message(now, Component.literal("Nothing sent yet: your messages and commands will show up here.")
                        .withStyle(ChatFormatting.DARK_GRAY));
                acc.aurora$display(historyHint);
            }
            for (String s : sent) {
                GuiMessage m = message(now, Component.literal(s).withStyle(s.startsWith("/") ? SENT_CMD : SENT_MSG));
                HISTORY_VIEW.add(m);
                acc.aurora$display(m);
            }
            Collections.reverse(HISTORY_VIEW);
        } finally {
            buildingHistory = false;
        }
        return true;
    }

    private static GuiMessage message(int addedTime, Component c) {
        //? if >=26.2 {
        /*return new GuiMessage(addedTime, c, null, net.minecraft.client.multiplayer.chat.GuiMessageSource.SYSTEM_CLIENT,
                net.minecraft.client.multiplayer.chat.GuiMessageTag.systemSinglePlayer());
        *///?} else {
        return new GuiMessage(addedTime, c, null, null);
        //?}
    }

    private static int guiTicks() {
        //? if >=26.2 {
        /*return Minecraft.getInstance().gui.hud.getGuiTicks();
        *///?} else {
        return Minecraft.getInstance().gui.getGuiTicks();
        //?}
    }

    // ---------------------------------------------------------------- onglets (dans l'écran de chat)

    private static final float[][] TAB_RECTS = new float[TABS.length][4];

    public static void renderTabs(GuiGraphics g, int mx, int my) {
        boolean full = fullTabs();
        int[] ids = full ? ALL_TABS : MINI_TABS;
        float x = 2, y = g.guiHeight() - 27, h = 11;
        for (int i = 0; i < TAB_RECTS.length; i++) {
            float[] r = TAB_RECTS[i];
            if (i >= ids.length) {
                r[2] = 0;
                continue;
            }
            String label = full ? TABS[ids[i]] : MINI_LABELS[i];
            float w = Draw.width(label, 0.72f) + 12;
            boolean sel = full ? ids[i] == tab : (ids[i] == HISTORY) == (tab == HISTORY);
            boolean hv = mx >= x && mx < x + w && my >= y && my < y + h;
            Draw.rrect(g, x, y, w, h, 3, sel ? Draw.withAlpha(Theme.accent(), 0.85f) : hv ? 0xA0302838 : 0x90000000);
            Draw.centered(g, label, x + w / 2, y + 2.5f, 0.72f, sel ? 0xFFFFFFFF : 0xFFC8C4D8);
            r[0] = x;
            r[1] = y;
            r[2] = w;
            r[3] = h;
            x += w + 2;
        }
    }

    /** Clic dans l'écran de chat, avant vanilla : onglets (gauche) ou copie (droit). true = clic consommé. */
    public static boolean click(double mx, double my, int button) {
        if (button == 0) {
            int[] ids = fullTabs() ? ALL_TABS : MINI_TABS;
            for (int i = 0; i < ids.length; i++) {
                float[] r = TAB_RECTS[i];
                if (r[2] > 0 && mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3]) {
                    setTab(ids[i]);
                    gg.aurora.ui.Sfx.click(1.2f);
                    return true;
                }
            }
        }
        // clic droit : copie même sur un lien ou une commande (vanilla n'en fait rien)
        if (button == 1 && ClientModules.CHAT.flag("copy", true)) return copyAt(mx, my);
        return false;
    }

    /**
     * Clic gauche que vanilla n'a pas utilisé (ChatScreen.mouseClicked a rendu false) : pas de lien, de commande,
     * d'insertion ni de suggestion sous la souris, on copie le message.
     */
    public static boolean copyClick(double mx, double my) {
        return ClientModules.CHAT.flag("copy", true) && copyAt(mx, my);
    }

    /** Copie le message sous la souris (géométrie identique au rendu du chat vanilla). */
    private static boolean copyAt(double mx, double my) {
        Minecraft mc = Minecraft.getInstance();
        var chat = mc.gui.getChat();
        ChatComponentAccessor acc = (ChatComponentAccessor) chat;
        double scale = acc.aurora$scale();
        int guiH = mc.getWindow().getGuiScaledHeight();
        double bottom = Math.floor((guiH - 40) / scale);
        int lineH = acc.aurora$lineHeight();
        double cy = my / scale, cx = mx / scale;
        if (cx < 0 || cx > acc.aurora$width() / scale + 8) return false;
        int fromBottom = (int) Math.floor((bottom - cy) / lineH);
        if (fromBottom < 0 || fromBottom >= chat.getLinesPerPage()) return false;
        var lines = acc.aurora$trimmed();
        int idx = fromBottom + acc.aurora$scroll();
        if (idx < 0 || idx >= lines.size()) return false;
        GuiMessage m = messageAt(lines, idx, acc.aurora$all());
        if (m == null || m == historyHint) return false;
        Meta meta = META.get(m);
        if (meta != null && meta.divider()) return false;
        String text = meta != null ? meta.raw() : m.content().getString();
        if (text == null || text.isBlank()) return false;
        mc.keyboardHandler.setClipboard(text);
        Toasts.push(Icons.COPY, "Copied", text.length() > 40 ? text.substring(0, 40) + "…" : text, false);
        return true;
    }

    /** Message d'une ligne affichée. */
    private static GuiMessage messageAt(List<GuiMessage.Line> lines, int idx, List<GuiMessage> all) {
        //? if >=26.2 {
        /*return lines.get(idx).parent();
        *///?} else {
        // les lignes vont du bas vers le haut ; la dernière ligne d'un message (endOfEntry) a le plus petit indice
        GuiMessage.Line line = lines.get(idx);
        int s = idx;
        while (s > 0 && !lines.get(s).endOfEntry()) s--;
        int ord = -1;
        for (int i = 0; i <= s; i++) if (lines.get(i).endOfEntry()) ord++;
        // ord = rang du message parmi ceux affichés, du plus récent au plus ancien
        boolean history = tab == HISTORY;
        List<GuiMessage> src = history ? HISTORY_VIEW : all;
        for (GuiMessage m : src) {
            if (!history && !visible(m)) continue;
            if (ord-- == 0) {
                if (m.addedTime() == line.addedTime()) return m;
                break;
            }
        }
        // repli (liste modifiée entre-temps) : premier message ajouté au même tick
        for (GuiMessage m : src) if (m.addedTime() == line.addedTime()) return m;
        return null;
        //?}
    }

    /** Joueur d'un UUID dans la liste des joueurs (pour les têtes). */
    public static GameProfile profile(UUID id) {
        var conn = Minecraft.getInstance().getConnection();
        if (conn == null) return null;
        PlayerInfo info = conn.getPlayerInfo(id);
        return info == null ? null : info.getProfile();
    }
}
