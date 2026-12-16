package gg.aurora.nametag;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.aurora.Aurora;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Push channel to the profile server, the way Essential keeps its connection manager: one WebSocket, a subscription
 * to every player we can see (tab list and friends), and the server sends a player's new profile to its subscribers
 * as soon as it is published, plus a nudge when a message or friend change is waiting for us. After a reconnect every
 * subscription is sent again, since updates may have been missed. While it is down, {@link NametagSync} and
 * {@link gg.aurora.Friends} poll as before.
 */
public final class LiveSync {
    private LiveSync() {}

    private static final int MAX_SUBS = 1000;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();

    private static volatile WebSocket ws;
    private static volatile boolean connecting;
    private static volatile long retryAt;
    private static int fails, ticks;
    /** What the server has for this socket; game thread only. */
    private static final Set<UUID> subscribed = new HashSet<>();
    /** Sends are chained: the JDK WebSocket refuses a send while the previous one is still going. */
    private static CompletableFuture<?> sending = CompletableFuture.completedFuture(null);

    public static boolean connected() {
        return ws != null;
    }

    /** Game thread, every tick. */
    public static void tick(Minecraft mc) {
        if (++ticks % 10 != 0 || mc.getUser() == null) return;
        WebSocket s = ws;
        if (s == null) {
            connect();
            return;
        }
        // keeps the connection alive; the server answers without waking up
        if (ticks % 600 == 0) send(s, "ping");
        syncSubscriptions(mc, s);
    }

    private static void syncSubscriptions(Minecraft mc, WebSocket s) {
        Set<UUID> wanted = new HashSet<>();
        UUID self = mc.getUser().getProfileId();
        if (mc.getConnection() != null) {
            for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
                if (wanted.size() >= MAX_SUBS) break;
                wanted.add(info.getProfile().id());
            }
        }
        for (var f : gg.aurora.Friends.all()) if (wanted.size() < MAX_SUBS) wanted.add(f.id());
        wanted.remove(self);
        List<UUID> add = new ArrayList<>(), remove = new ArrayList<>();
        for (UUID u : wanted) if (!subscribed.contains(u)) add.add(u);
        for (UUID u : subscribed) if (!wanted.contains(u)) remove.add(u);
        if (add.isEmpty() && remove.isEmpty()) return;
        JsonObject m = new JsonObject();
        m.addProperty("t", "sub");
        m.add("add", ids(add));
        m.add("remove", ids(remove));
        subscribed.addAll(add);
        remove.forEach(subscribed::remove);
        send(s, m.toString());
    }

    private static JsonArray ids(List<UUID> list) {
        JsonArray a = new JsonArray();
        for (UUID u : list) a.add(u.toString().replace("-", ""));
        return a;
    }

    private static synchronized void send(WebSocket s, String text) {
        sending = sending.handle((r, e) -> null).thenCompose(x -> s.sendText(text, true)).exceptionally(e -> {
            drop(s);
            return null;
        });
    }

    private static void connect() {
        if (connecting || System.currentTimeMillis() < retryAt) return;
        connecting = true;
        String url = NametagSync.base().replaceFirst("^http", "ws") + "/v2/ws";
        Thread t = new Thread(() -> {
            try {
                if (!gg.aurora.Friends.ensureSession()) throw new IllegalStateException("no session");
                WebSocket s = HTTP.newWebSocketBuilder().header("authorization", "Bearer " + gg.aurora.Friends.token())
                        .buildAsync(URI.create(url), new Listener()).get();
                Minecraft.getInstance().execute(() -> {
                    // a fresh socket has no subscription on the server, and nudges sent before it opened were lost
                    subscribed.clear();
                    fails = 0;
                    ws = s;
                    gg.aurora.Friends.nudged("inbox");
                    gg.aurora.Friends.nudged("social");
                });
            } catch (Exception e) {
                fails++;
                retryAt = System.currentTimeMillis() + Math.min(60_000, 2_000L << Math.min(5, fails - 1));
                Aurora.LOGGER.debug("Live profiles unavailable: {}", e.toString());
            } finally {
                connecting = false;
            }
        }, "Paranoia live profiles");
        t.setDaemon(true);
        t.start();
    }

    private static void drop(WebSocket s) {
        if (ws != s) return;
        ws = null;
        fails++;
        retryAt = System.currentTimeMillis() + Math.min(60_000, 2_000L << Math.min(5, fails - 1));
    }

    private static final class Listener implements WebSocket.Listener {
        private final StringBuilder part = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket s, CharSequence data, boolean last) {
            part.append(data);
            if (last) {
                String text = part.toString();
                part.setLength(0);
                if (!text.equals("pong")) handle(text);
            }
            s.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket s, int code, String reason) {
            drop(s);
            return null;
        }

        @Override
        public void onError(WebSocket s, Throwable error) {
            drop(s);
        }
    }

    private static void handle(String text) {
        JsonObject m;
        try {
            m = JsonParser.parseString(text).getAsJsonObject();
        } catch (RuntimeException e) {
            return;
        }
        long now = System.currentTimeMillis();
        String t = m.has("t") ? m.get("t").getAsString() : "";
        if (t.equals("profile") && m.get("profile") instanceof JsonObject p && m.has("uuid")) {
            UUID id = uuid(m.get("uuid").getAsString());
            if (id != null) NametagSync.store(id, p, now);
        } else if (t.equals("profiles") && m.get("asked") instanceof JsonArray asked) {
            JsonObject profiles = m.get("profiles") instanceof JsonObject o ? o : new JsonObject();
            for (JsonElement e : asked) {
                String raw = e.getAsString();
                UUID id = uuid(raw);
                if (id != null) NametagSync.store(id, profiles.get(raw) instanceof JsonObject o ? o : null, now);
            }
        } else if (t.equals("live") && m.get("live") instanceof JsonObject s && m.has("uuid")) {
            UUID id = uuid(m.get("uuid").getAsString());
            long at = m.has("now") ? m.get("now").getAsLong() : now;
            if (id != null) Minecraft.getInstance().execute(() -> gg.aurora.module.Live.received(id, s, at));
        } else if (t.equals("nudge") && m.has("what")) {
            gg.aurora.Friends.nudged(m.get("what").getAsString());
        }
    }

    private static UUID uuid(String raw) {
        if (raw == null || !raw.matches("[0-9a-f]{32}")) return null;
        return UUID.fromString(raw.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
    }
}
