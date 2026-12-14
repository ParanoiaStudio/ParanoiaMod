package gg.aurora.module;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import gg.aurora.Aurora;
import gg.aurora.mixin.ChatComponentAccessor;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Historique du chat gardé d'une session à l'autre (toujours actif, hors module) : messages reçus par serveur
 * (ou monde solo), remis dans le chat à la connexion suivante sous un séparateur, et messages / commandes envoyés
 * (tous serveurs), rendus à la flèche haut et à l'onglet Historique. Fichiers dans config/aurora/chat.
 */
public final class ChatHistory {
    private ChatHistory() {}

    /** Messages gardés dans le chat (vanilla : 100), lignes affichées, messages envoyés retenus. */
    public static final int MAX_MESSAGES = 1000, MAX_LINES = 2000, MAX_SENT = 1000;
    /** Sauvegarde de sécurité en jeu (en cas de plantage), en ticks, seulement si de nouveaux messages sont arrivés. */
    private static final int SAVE_TICKS = 60 * 20;

    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("aurora/chat");
    private static final Path SENT = DIR.resolve("sent.json");
    private static final Gson GSON = new Gson();
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Paranoia chat history");
        t.setDaemon(true);
        return t;
    });
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH);

    // ---- session en cours (thread de rendu)
    private static String sessionKey;
    /** L'historique de la session a été relu (ou il n'y en avait pas) : avant, sauvegarder écraserait l'ancien. */
    private static boolean ready;
    static boolean dirty;
    private static int ticks;
    /** Messages envoyés, mis de côté pendant que vanilla les remplace par ses seules commandes à la déconnexion. */
    private static List<String> keptSent;
    private static final AtomicReference<List<String>> PENDING_SENT = new AtomicReference<>();

    // contexte d'encodage : celui des registres du serveur (objets, survols d'items), recréé à chaque connexion
    private static Object opsFor;
    private static DynamicOps<JsonElement> ops = JsonOps.INSTANCE;

    private static DynamicOps<JsonElement> ops() {
        var conn = Minecraft.getInstance().getConnection();
        if (conn != opsFor) {
            opsFor = conn;
            ops = conn == null ? JsonOps.INSTANCE : conn.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        }
        return ops;
    }

    /** Forme JSON du message (mise en forme gardée) ; à défaut son texte, qui reste un composant valide. */
    static JsonElement encode(Component c) {
        try {
            var r = ComponentSerialization.CODEC.encodeStart(ops(), c).result();
            if (r.isPresent()) return r.get();
        } catch (RuntimeException ignored) {
            // contenu non sérialisable : texte seul
        }
        return new JsonPrimitive(c.getString());
    }

    private static Component decode(DynamicOps<JsonElement> o, JsonElement json, String raw) {
        if (json != null) {
            try {
                var r = ComponentSerialization.CODEC.parse(o, json).result();
                if (r.isPresent()) return r.get();
            } catch (RuntimeException ignored) {
                // format d'une autre version : texte seul
            }
        }
        return Component.literal(raw);
    }

    /** « world:<dossier> » en solo, « server:<ip> » en multijoueur (comme LastPlace). */
    private static String key(Minecraft mc) {
        var sp = mc.getSingleplayerServer();
        if (sp != null) {
            Path root = sp.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
            return root == null ? null : "world:" + root;
        }
        var server = mc.getCurrentServer();
        return server != null ? "server:" + server.ip : null;
    }

    private static Path file(String key) {
        return DIR.resolve(key.replaceAll("[^A-Za-z0-9._-]", "_") + "-" + Integer.toHexString(key.hashCode()) + ".json");
    }

    // ---------------------------------------------------------------- messages reçus

    private record Saved(ChatPlus.Cat cat, String raw, JsonElement json) {}

    private record Loaded(long at, List<Saved> messages) {}

    /** Arrivée sur un serveur (fin de handleLogin) : relit l'historique de ce serveur hors du thread de rendu. */
    public static void onJoin() {
        Minecraft mc = Minecraft.getInstance();
        String key = key(mc);
        // reconfiguration (proxy) : même connexion, chat conservé par vanilla, rien à remettre
        if (key == null || key.equals(sessionKey)) return;
        sessionKey = key;
        ready = false;
        dirty = false;
        ticks = 0;
        Path f = file(key);
        IO.execute(() -> {
            Loaded l = read(f);
            mc.execute(() -> {
                if (!key.equals(sessionKey)) return; // déjà reparti
                if (l != null) restore(l);
                ready = true;
            });
        });
    }

    private static Loaded read(Path f) {
        if (!Files.isRegularFile(f)) return null;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            long at = root.has("at") ? root.get("at").getAsLong() : f.toFile().lastModified();
            List<Saved> out = new ArrayList<>();
            for (JsonElement e : root.getAsJsonArray("messages")) {
                JsonObject o = e.getAsJsonObject();
                ChatPlus.Cat cat;
                try {
                    cat = ChatPlus.Cat.valueOf(o.get("c").getAsString());
                } catch (RuntimeException bad) {
                    cat = ChatPlus.Cat.SYSTEM;
                }
                out.add(new Saved(cat, o.has("r") ? o.get("r").getAsString() : "", o.get("j")));
            }
            return new Loaded(at, out);
        } catch (IOException | RuntimeException e) {
            Aurora.LOGGER.warn("Historique du chat : lecture impossible ({})", f.getFileName(), e);
            return null;
        }
    }

    /** Remet les anciens messages sous les nouveaux, avec un séparateur entre les deux. */
    private static void restore(Loaded l) {
        Minecraft mc = Minecraft.getInstance();
        ChatComponent chat = mc.gui.getChat();
        ChatComponentAccessor acc = (ChatComponentAccessor) chat;
        int before = acc.aurora$all().size();
        // place laissée par les messages déjà arrivés, sinon vanilla supprimerait les plus anciens : les nouveaux
        int room = MAX_MESSAGES - before - 1;
        boolean hidePm = ClientModules.hidePm();
        List<Saved> list = l.messages();
        int from = Math.max(0, list.size() - room);
        DynamicOps<JsonElement> o = ops();
        int added = 0;
        try {
            for (int i = from; i < list.size(); i++) {
                Saved s = list.get(i);
                if (hidePm && s.cat() == ChatPlus.Cat.PM) continue; // mode stream : pas de MP d'une autre session à l'écran
                ChatPlus.restoring = new ChatPlus.Meta(s.cat(), s.raw(), s.json(), false);
                chat.addMessage(decode(o, s.json(), s.raw()));
                added++;
            }
            if (added == 0) return;
            String when = LocalDateTime.ofInstant(Instant.ofEpochMilli(l.at()), ZoneId.systemDefault()).format(WHEN);
            ChatPlus.restoring = new ChatPlus.Meta(ChatPlus.Cat.SYSTEM, "", null, true);
            chat.addMessage(Component.literal("— previous session · " + when + " —").withStyle(ChatFormatting.DARK_GRAY));
            added++;
        } finally {
            ChatPlus.restoring = null;
        }
        if (before > 0) {
            // des messages sont arrivés avant la relecture : les anciens passent derrière eux
            List<GuiMessage> all = acc.aurora$all();
            List<GuiMessage> old = new ArrayList<>(all.subList(0, added));
            all.subList(0, added).clear();
            all.addAll(old);
            chat.rescaleChat();
        }
    }

    /** Écrit les messages du chat (du plus ancien au plus récent) ; sync à la fermeture du jeu. */
    private static void saveChat(ChatComponent chat, boolean sync) {
        if (sessionKey == null || !ready) return;
        dirty = false;
        ticks = 0;
        List<GuiMessage> all = ((ChatComponentAccessor) chat).aurora$all();
        JsonArray arr = new JsonArray();
        for (int i = Math.min(all.size(), MAX_MESSAGES) - 1; i >= 0; i--) {
            GuiMessage m = all.get(i);
            ChatPlus.Meta meta = ChatPlus.meta(m);
            if (meta != null && meta.divider()) continue; // un seul séparateur : celui de la prochaine session
            JsonObject o = new JsonObject();
            o.addProperty("c", (meta != null ? meta.cat() : ChatPlus.Cat.SYSTEM).name());
            o.addProperty("r", meta != null ? meta.raw() : m.content().getString());
            o.add("j", meta != null && meta.json() != null ? meta.json() : encode(m.content()));
            arr.add(o);
        }
        JsonObject root = new JsonObject();
        root.addProperty("v", 1);
        root.addProperty("at", System.currentTimeMillis());
        root.add("messages", arr);
        Path f = file(sessionKey);
        if (sync) write(f, root);
        else IO.execute(() -> write(f, root));
    }

    /** ChatComponent.tick : sauvegarde de sécurité. */
    public static void tick(ChatComponent chat) {
        if (!dirty || !ready || sessionKey == null || ++ticks < SAVE_TICKS) return;
        saveChat(chat, false);
    }

    /** Avant ChatComponent.clearMessages ; all = déconnexion (F3+D ne vide que les messages). */
    public static void beforeClear(ChatComponent chat, boolean all) {
        if (!all) {
            dirty = true; // le chat vidé à la main sera sauvegardé vide
            return;
        }
        // jeu en cours de fermeture : le thread d'écriture ne survivrait pas à System.exit
        if (dirty) saveChat(chat, !Minecraft.getInstance().isRunning());
        sessionKey = null;
        ready = false;
        dirty = false;
        opsFor = null;
        ops = JsonOps.INSTANCE;
        ChatPlus.forget();
        keptSent = new ArrayList<>(chat.getRecentChat());
    }

    /** Après ChatComponent.clearMessages : vanilla a remis ses seules commandes, on rend tout ce qui a été envoyé. */
    public static void afterClear(ChatComponent chat, boolean all) {
        if (!all || keptSent == null) return;
        var recent = chat.getRecentChat();
        recent.clear();
        recent.addAll(keptSent);
        keptSent = null;
    }

    // ---------------------------------------------------------------- messages envoyés

    /** Création du chat (démarrage du jeu) : petit fichier, lu tout de suite pour la flèche haut. */
    public static void loadSent(ChatComponent chat) {
        if (!Files.isRegularFile(SENT)) return;
        try (Reader r = Files.newBufferedReader(SENT, StandardCharsets.UTF_8)) {
            JsonArray a = JsonParser.parseReader(r).getAsJsonArray();
            List<String> list = new ArrayList<>(a.size());
            for (int i = Math.max(0, a.size() - MAX_SENT); i < a.size(); i++) list.add(a.get(i).getAsString());
            var recent = chat.getRecentChat();
            recent.clear();
            recent.addAll(list);
        } catch (IOException | RuntimeException e) {
            Aurora.LOGGER.warn("Historique du chat : messages envoyés illisibles", e);
        }
    }

    /** Après ChatComponent.addRecentChat : écriture groupée hors du thread de rendu. */
    public static void saveSent(ChatComponent chat) {
        if (PENDING_SENT.getAndSet(List.copyOf(chat.getRecentChat())) != null) return; // écriture déjà prévue
        IO.execute(() -> {
            List<String> list = PENDING_SENT.getAndSet(null);
            if (list == null) return;
            JsonArray a = new JsonArray();
            for (String s : list) a.add(s);
            write(SENT, a);
        });
    }

    private static void write(Path f, JsonElement json) {
        try {
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(json), StandardCharsets.UTF_8);
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            Aurora.LOGGER.warn("Historique du chat : écriture impossible ({})", f.getFileName(), e);
        }
    }
}
