package gg.aurora;

import com.google.gson.JsonObject;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.util.HttpUtil;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Inviter des amis dans son monde solo, façon Essential. Le monde est ouvert en LAN ; e4mc (embarqué
 * dans le jar) le rend joignable par une adresse xxx.e4mc.link, sans port à ouvrir. L'adresse part
 * dans l'invitation (serveur Paranoia, server/src/host.js), et seuls les invités sont mis en whitelist.
 */
public final class Host {
    private Host() {}

    public record Invite(String name, String address) {}

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Paranoia-Host");
        t.setDaemon(true);
        return t;
    });

    private static volatile boolean hosting, hostNext;
    private static volatile String domain;
    /** Amis invités dans notre monde : uuid → pseudo. */
    private static final Map<UUID, String> INVITED = new ConcurrentHashMap<>();
    /** Amis qui nous invitent dans leur monde (rempli par Friends.sync). */
    private static volatile Map<UUID, Invite> invites = Map.of();

    /** Le tunnel e4mc est-il là ? Sans lui, le monde ne serait joignable qu'en réseau local. */
    public static boolean available() {
        var loader = net.fabricmc.loader.api.FabricLoader.getInstance();
        // client de dev : e4mc n'y tourne pas (jars imbriqués), le menu Host reste visible pour tester l'interface
        return loader.isModLoaded("e4mc") || loader.isDevelopmentEnvironment();
    }

    public static boolean canHost() {
        return available() && Minecraft.getInstance().getSingleplayerServer() != null;
    }

    /** Adresse du serveur multijoueur en cours, null en solo ou hors partie. */
    public static String serverAddress() {
        Minecraft mc = Minecraft.getInstance();
        var data = mc.getCurrentServer();
        return mc.getSingleplayerServer() == null && data != null && !data.isLan() ? data.ip.trim().toLowerCase(java.util.Locale.ROOT) : null;
    }

    /** « Invite friend » : vers le serveur où l'on joue, ou dans son monde solo (whitelist + e4mc). */
    public static boolean canInvite() {
        return canHost() || serverAddress() != null;
    }

    public static boolean invited(UUID friend) {
        return INVITED.containsKey(friend);
    }

    public static boolean invitedBy(UUID host) {
        return invites.containsKey(host);
    }

    /** Adresse e4mc du monde, null tant que le tunnel n'est pas ouvert. */
    public static String domain() {
        return domain;
    }

    public static boolean hosting() {
        return hosting;
    }

    public static void cancelHostNext() {
        hostNext = false;
    }

    /** « Host World » sur l'écran titre : la fenêtre d'invitation s'ouvre dès que le monde choisi est chargé. */
    public static void hostNextWorld() {
        hostNext = true;
    }

    /** Appelé par E4mcDomainMixin quand e4mc a ouvert son tunnel. */
    public static void domainAssigned(String d) {
        domain = d;
    }

    // ======================================================== hôte

    /** Ouvre le monde solo aux invités (LAN + tunnel e4mc, whitelist active). Null si c'est fait. Thread du jeu. */
    public static String open() {
        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return "Open a solo world first";
        if (!server.isPublished()) {
            domain = null;
            // mêmes réglages par défaut que « Ouvrir au LAN »
            //? if >=26.3 {
            /*if (!server.publishServer(net.minecraft.server.MinecraftServer.MultiplayerScope.LAN, server.getWorldData().isAllowCommands(), HttpUtil.getAvailablePort())) {
            *///?} else if >=26.2 {
            /*if (!server.publishServer(net.minecraft.server.MinecraftServer.MultiplayerScope.LAN, server.getDefaultGameType(), server.getWorldData().isAllowCommands(), HttpUtil.getAvailablePort())) {
            *///?} else {
            if (!server.publishServer(server.getDefaultGameType(), server.getWorldData().isAllowCommands(), HttpUtil.getAvailablePort())) {
            //?}
                return "Could not open the world";
            }
        }
        hosting = true;
        // l'adresse e4mc est publique : seuls les invités passent (le propriétaire est toujours accepté par e4mc)
        server.execute(() -> server.setUsingWhitelist(true));
        return null;
    }

    /** Ouvre le monde (au premier appel) et invite l'ami. Thread du jeu. */
    public static void invite(Friends.Friend f, Consumer<String> done) {
        Minecraft mc = Minecraft.getInstance();
        String serverIp = serverAddress();
        if (serverIp == null) {
            String failed = open();
            if (failed != null) {
                done.accept(failed);
                return;
            }
            IntegratedServer server = mc.getSingleplayerServer();
            server.execute(() -> server.getPlayerList().getWhiteList().add(new UserWhiteListEntry(new NameAndId(f.id(), f.name()))));
        }
        EXEC.execute(() -> {
            String err = null;
            try {
                // e4mc met quelques secondes à obtenir son adresse
                for (int i = 0; serverIp == null && domain == null && i < 100; i++) Thread.sleep(150);
                String d = serverIp != null ? serverIp : domain;
                if (d == null) err = "e4mc tunnel did not start";
                else if (!Friends.ensureSession()) err = Friends.status;
                else {
                    JsonObject b = new JsonObject();
                    b.addProperty("to", f.id().toString().replace("-", ""));
                    b.addProperty("address", d);
                    Friends.Res r = Friends.http("POST", "/v2/host/invite", b);
                    if (r.code() != 200) err = r.message();
                    else INVITED.put(f.id(), f.name());
                }
            } catch (Exception e) {
                err = "Server unreachable";
                Aurora.LOGGER.warn("Host : {}", e.toString());
            }
            String e2 = err;
            mc.execute(() -> done.accept(e2));
        });
    }

    /** Invités pas encore partis (copie). */
    public static Map<UUID, String> invitedNames() {
        return Map.copyOf(INVITED);
    }

    /** Retire un invité : sorti de la whitelist et du monde. Thread du jeu. */
    public static void remove(UUID id) {
        String name = INVITED.remove(id);
        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            if (name != null) server.getPlayerList().getWhiteList().remove(new NameAndId(id, name));
            var p = server.getPlayerList().getPlayer(id);
            if (p != null) p.connection.disconnect(Component.literal("Removed from the world"));
        });
    }

    /**
     * « Stop Hosting » : on ne peut pas refermer un monde ouvert au LAN, mais whitelist vide = plus personne
     * n'entre (le propriétaire passe toujours). Les invités sont sortis et l'invitation retirée côté serveur.
     */
    public static void stop() {
        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        for (UUID id : INVITED.keySet()) remove(id);
        hosting = false;
        if (server != null) {
            UUID me = Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getUUID() : null;
            server.execute(() -> {
                for (var p : List.copyOf(server.getPlayerList().getPlayers())) {
                    if (!p.getUUID().equals(me)) p.connection.disconnect(Component.literal("The host stopped hosting"));
                }
            });
        }
        EXEC.execute(() -> {
            try {
                Friends.http("POST", "/v2/host/close", new JsonObject());
            } catch (Exception ignored) {
            }
        });
    }

    /** Thread du jeu, chaque tick : les invitations tombent quand le monde se ferme. */
    public static void tick(Minecraft mc) {
        if (hostNext && mc.player != null && mc.screen == null) {
            hostNext = false;
            if (mc.getSingleplayerServer() != null) {
                open();
                mc.setScreen(new gg.aurora.ui.HostScreen(null));
            }
        }
        if (!hosting) return;
        IntegratedServer server = mc.getSingleplayerServer();
        if (server != null && server.isPublished()) return;
        hosting = false;
        domain = null;
        INVITED.clear();
        EXEC.execute(() -> {
            try {
                Friends.http("POST", "/v2/host/close", new JsonObject());
            } catch (Exception ignored) {
            }
        });
    }

    // ======================================================== invité

    /** Invitations reçues (thread du jeu) : prévient pour chaque nouvelle. */
    static void receive(Map<UUID, Invite> fresh) {
        Minecraft mc = Minecraft.getInstance();
        for (Map.Entry<UUID, Invite> e : fresh.entrySet()) {
            if (invites.containsKey(e.getKey())) continue;
            String name = e.getValue().name();
            Toasts.push(Icons.GLOBE, name + " invites you", "Open Friends to join them", true);
            if (mc.player != null) mc.gui.getChat().addMessage(Component.empty()
                    .append(Component.literal(name + " invites you to play  ").withStyle(Style.EMPTY.withColor(0xBDB8D6)))
                    .append(Component.literal("[Join]").withStyle(Style.EMPTY.withColor(0x5EE6A8).withBold(true)
                            .withClickEvent(new ClickEvent.RunCommand("/paranoia joinworld " + name))
                            .withHoverEvent(new HoverEvent.ShowText(Component.literal("Join " + name))))));
        }
        invites = Map.copyOf(fresh);
    }

    public static UUID findHost(String name) {
        for (Map.Entry<UUID, Invite> e : invites.entrySet()) if (e.getValue().name().equalsIgnoreCase(name)) return e.getKey();
        return null;
    }

    /** Rejoint le monde d'un ami qui nous a invité. Thread du jeu. */
    public static void join(UUID host) {
        Invite inv = invites.get(host);
        if (inv == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) mc.disconnectFromWorld(Component.literal("Join " + inv.name()));
        ConnectScreen.startConnecting(new JoinMultiplayerScreen(new TitleScreen()), mc, ServerAddress.parseString(inv.address()),
                new ServerData(inv.name(), inv.address(), ServerData.Type.OTHER), false, null);
    }
}
