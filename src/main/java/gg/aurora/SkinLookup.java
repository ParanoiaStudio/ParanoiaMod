package gg.aurora;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Recherche d'un joueur pour la fenêtre « Add a skin » : pseudo -> profil Mojang -> skin actuel (aperçu de la tête),
 * et l'historique de ses skins d'après laby.net et crafty.gg (API publiques, sans compte), fusionnés : chacun ne
 * connaît que les skins qu'il a vus passer. NameMC n'a pas d'API publique et ses pages sont derrière Cloudflare :
 * on ne l'ouvre que dans le navigateur ({@link #nameMc}).
 * Le réseau tourne hors du thread de rendu ; les textures sont créées sur le thread du jeu, au premier affichage.
 */
public final class SkinLookup {
    private SkinLookup() {}

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final Gson GSON = new Gson();
    private static final Map<String, Player> PLAYERS = new ConcurrentHashMap<>();
    private static final Map<String, History> HISTORIES = new ConcurrentHashMap<>();
    private static final List<Tex> TEXTURES = new ArrayList<>();
    private static int seq;

    public enum State { LOADING, FOUND, NOT_FOUND, NO_SKIN, ERROR }

    /** Un skin distant : téléchargé, mis en 64x64, puis texture créée au premier affichage. */
    public static final class Tex {
        public final boolean slim;
        private final String url;
        private volatile int[] px;
        private volatile boolean failed, started;
        private Identifier id;
        private PlayerSkin skin;

        Tex(String url, boolean slim) {
            this.url = url;
            this.slim = slim;
        }

        /** Skin déjà en mémoire (PNG fourni par l'API) : rien à télécharger. */
        static Tex of(int[] px, boolean slim) {
            Tex t = new Tex(null, slim);
            t.px = px;
            t.started = true;
            return t;
        }

        public boolean failed() {
            return failed;
        }

        /** Pixels 64x64 ARGB, ou null tant que ça charge. */
        public int[] pixels() {
            if (px == null) fetch();
            return px;
        }

        /** Skin prêt à dessiner, ou null tant qu'il charge (ou s'il a échoué). Thread du jeu. */
        public PlayerSkin skin() {
            if (skin != null) return skin;
            int[] p = pixels();
            if (p == null) return null;
            NativeImage img = new NativeImage(64, 64, true);
            for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) img.setPixel(x, y, p[y * 64 + x]);
            Skins.opaque(img);
            id = Identifier.fromNamespaceAndPath("aurora", "skin_lookup/" + (seq++));
            Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "Paranoia skin lookup", img));
            synchronized (TEXTURES) {
                TEXTURES.add(this);
            }
            skin = PlayerSkin.insecure(new ClientAsset.ResourceTexture(id, id), null, null, slim ? PlayerModelType.SLIM : PlayerModelType.WIDE);
            return skin;
        }

        private void fetch() {
            if (started) return;
            started = true;
            CompletableFuture.runAsync(this::loadNow, net.minecraft.util.Util.backgroundExecutor());
        }

        /** Télécharge tout de suite (thread réseau) ; null si ça échoue. */
        int[] loadNow() {
            if (px != null || failed) return px;
            started = true;
            try {
                HttpResponse<byte[]> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                if (r.statusCode() != 200 || r.body().length > 1 << 20) throw new java.io.IOException("status " + r.statusCode());
                int[] norm = decode(r.body());
                if (norm == null) throw new java.io.IOException("not a skin");
                px = norm;
            } catch (Exception e) {
                Aurora.LOGGER.debug("Skin lookup {}: {}", url, e.toString());
                failed = true;
            }
            return px;
        }

        private void release() {
            if (id != null) Minecraft.getInstance().getTextureManager().release(id);
            id = null;
            skin = null;
        }
    }

    /** Résultat d'un pseudo. name et id sont remplis dès que Mojang connaît le joueur (même sans skin). */
    public static final class Player {
        public volatile State state = State.LOADING;
        public volatile String name, id, error;
        public volatile Tex current;
        final long at = System.currentTimeMillis();
    }

    /** Un skin passé : texture, première et dernière fois vu (ms, 0 = inconnu), porté en ce moment. */
    public record Past(String hash, Tex tex, long first, long last, boolean active) {}

    public static final class History {
        public volatile State state = State.LOADING;
        public volatile String error;
        public volatile List<Past> skins = List.of();
        final long at = System.currentTimeMillis();
        volatile boolean refreshing;
    }

    public static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_]{1,16}");
    }

    /** Page NameMC du joueur (navigateur seulement). */
    public static String nameMc(String name) {
        return "https://namemc.com/profile/" + name;
    }

    /** Joueur demandé (lancé au premier appel, gardé en cache), ou null si le pseudo n'est pas valide. */
    public static Player player(String name) {
        String n = name == null ? "" : name.trim();
        if (!validName(n)) return null;
        String key = n.toLowerCase(Locale.ROOT);
        Player p = PLAYERS.get(key);
        // une erreur réseau se retente après 10 s
        if (p != null && !(p.state == State.ERROR && System.currentTimeMillis() - p.at > 10_000)) return p;
        if (PLAYERS.size() > 48) PLAYERS.clear();
        Player fresh = new Player();
        PLAYERS.put(key, fresh);
        CompletableFuture.runAsync(() -> resolve(n, fresh), net.minecraft.util.Util.backgroundExecutor());
        return fresh;
    }

    private static void resolve(String n, Player p) {
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create("https://api.mojang.com/users/profiles/minecraft/" + n))
                    .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 204 || r.statusCode() == 404) {
                p.state = State.NOT_FOUND;
                return;
            }
            if (r.statusCode() == 429) {
                p.error = "Mojang is busy, try again in a minute";
                p.state = State.ERROR;
                return;
            }
            if (r.statusCode() != 200) throw new java.io.IOException("profile " + r.statusCode());
            JsonObject who = GSON.fromJson(r.body(), JsonObject.class);
            String id = who.get("id").getAsString();
            p.name = who.get("name").getAsString();
            p.id = id;
            r = HTTP.send(HttpRequest.newBuilder(URI.create("https://sessionserver.mojang.com/session/minecraft/profile/" + id))
                    .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) throw new java.io.IOException("session " + r.statusCode());
            JsonObject prof = GSON.fromJson(r.body(), JsonObject.class);
            JsonObject skin = null;
            if (prof.has("properties")) {
                for (var e : prof.getAsJsonArray("properties")) {
                    JsonObject o = e.getAsJsonObject();
                    if (!"textures".equals(o.get("name").getAsString())) continue;
                    JsonObject tex = GSON.fromJson(new String(Base64.getDecoder().decode(o.get("value").getAsString()), StandardCharsets.UTF_8), JsonObject.class);
                    if (tex.has("textures") && tex.getAsJsonObject("textures").has("SKIN")) skin = tex.getAsJsonObject("textures").getAsJsonObject("SKIN");
                }
            }
            if (skin == null) {
                p.state = State.NO_SKIN;
                return;
            }
            boolean slim = skin.has("metadata") && skin.getAsJsonObject("metadata").has("model")
                    && "slim".equals(skin.getAsJsonObject("metadata").get("model").getAsString());
            String url = skin.get("url").getAsString().replaceFirst("^http://", "https://");
            if (!url.startsWith("https://textures.minecraft.net/texture/")) throw new java.io.IOException("unexpected skin host");
            p.current = new Tex(url, slim);
            p.state = State.FOUND;
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skin lookup of {} failed: {}", n, e.toString());
            p.error = "Mojang could not be reached";
            p.state = State.ERROR;
        }
    }

    /** Historique des skins d'un joueur (UUID sans tirets), du plus récent au plus ancien. Gardé 10 min. */
    public static History history(String id) {
        if (id == null || !id.matches("[0-9a-fA-F]{32}")) return null;
        String key = id.toLowerCase(Locale.ROOT);
        History h = HISTORIES.get(key);
        long age = h == null ? 0 : System.currentTimeMillis() - h.at;
        if (h != null && h.state == State.FOUND && age >= 10 * 60_000) {
            // périmé : on garde l'ancien à l'écran pendant que le nouveau arrive
            if (!h.refreshing) {
                h.refreshing = true;
                CompletableFuture.runAsync(() -> {
                    History n = new History();
                    loadHistory(key, n);
                    if (n.state != State.ERROR) HISTORIES.put(key, n);
                }, net.minecraft.util.Util.backgroundExecutor());
            }
            return h;
        }
        if (h != null && !(h.state == State.ERROR && age > 15_000)) return h;
        if (HISTORIES.size() > 32) HISTORIES.clear();
        History fresh = new History();
        HISTORIES.put(key, fresh);
        CompletableFuture.runAsync(() -> loadHistory(key, fresh), net.minecraft.util.Util.backgroundExecutor());
        return fresh;
    }

    private static void loadHistory(String id, History h) {
        List<Past> laby = fromLaby(id), crafty = fromCrafty(id);
        if (laby == null && crafty == null) {
            h.error = "laby.net and crafty.gg could not be reached";
            h.state = State.ERROR;
            return;
        }
        // un même skin peut venir des deux sites : on le reconnaît à ses pixels, et on garde les dates les plus larges
        Map<String, Past> byPixels = new java.util.LinkedHashMap<>();
        List<Past> all = new ArrayList<>();
        if (laby != null) all.addAll(laby);
        if (crafty != null) all.addAll(crafty);
        for (Past p : all) {
            int[] px = p.tex().loadNow();
            if (px == null) continue;
            byPixels.merge(pixelKey(px), p, (a, b) -> new Past(a.hash(), a.tex(), minKnown(a.first(), b.first()),
                    Math.max(a.last(), b.last()), a.active() || b.active()));
        }
        List<Past> out = new ArrayList<>(byPixels.values());
        out.sort(Comparator.comparing(Past::active).reversed().thenComparing(Comparator.comparingLong(Past::last).reversed()));
        h.skins = List.copyOf(out);
        h.state = State.FOUND;
    }

    /** Plus ancienne des deux dates, 0 = inconnue. */
    private static long minKnown(long a, long b) {
        return a == 0 ? b : b == 0 ? a : Math.min(a, b);
    }

    /** PNG -> pixels 64x64 ARGB, ou null si ce n'est pas un skin. */
    private static int[] decode(byte[] png) throws java.io.IOException {
        int w, h;
        int[] raw;
        try (NativeImage img = NativeImage.read(png)) {
            w = img.getWidth();
            h = img.getHeight();
            raw = img.getPixels();
        }
        return Skins.normalize(w, h, raw);
    }

    /** Même image, quelle que soit la source : les pixels transparents comptent tous pareil. */
    private static String pixelKey(int[] px) {
        int[] k = px.clone();
        for (int i = 0; i < k.length; i++) if ((k[i] >>> 24) == 0) k[i] = 0;
        return Integer.toHexString(java.util.Arrays.hashCode(k)) + ":" + k.length;
    }

    /** Skins de laby.net, ou null si le site ne répond pas. 404 = liste vide. */
    private static List<Past> fromLaby(String id) {
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create("https://laby.net/api/v3/user/" + id + "/textures"))
                    .timeout(Duration.ofSeconds(12)).header("accept", "application/json").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 404) return List.of();
            if (r.statusCode() != 200) throw new java.io.IOException("laby " + r.statusCode());
            JsonObject o = GSON.fromJson(r.body(), JsonObject.class);
            List<Past> out = new ArrayList<>();
            if (o != null && o.has("SKIN") && o.get("SKIN").isJsonArray()) {
                for (JsonElement e : o.getAsJsonArray("SKIN")) {
                    JsonObject s = e.getAsJsonObject();
                    String hash = str(s, "image_hash");
                    if (hash == null || !hash.matches("[0-9a-f]{32}")) continue;
                    boolean slim = s.has("slim_skin") && !s.get("slim_skin").isJsonNull() && s.get("slim_skin").getAsBoolean();
                    boolean active = s.has("active") && !s.get("active").isJsonNull() && s.get("active").getAsBoolean();
                    out.add(new Past(hash, new Tex("https://texture.laby.net/" + hash + ".png", slim), time(str(s, "first_seen_at")),
                            time(str(s, "last_seen_at")), active));
                }
            }
            return out;
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skin history of {} (laby.net) failed: {}", id, e.toString());
            return null;
        }
    }

    /** Skins de crafty.gg (PNG fournis dans la réponse), ou null si le site ne répond pas. 404 = liste vide. */
    private static List<Past> fromCrafty(String id) {
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create("https://api.crafty.gg/api/v2/players/" + id))
                    .timeout(Duration.ofSeconds(12)).header("accept", "application/json").header("User-Agent", "ParanoiaMod")
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 404) return List.of();
            if (r.statusCode() != 200) throw new java.io.IOException("crafty " + r.statusCode());
            JsonObject o = GSON.fromJson(r.body(), JsonObject.class);
            JsonObject data = o != null && o.has("data") && o.get("data").isJsonObject() ? o.getAsJsonObject("data") : null;
            List<Past> out = new ArrayList<>();
            if (data != null && data.has("skins") && data.get("skins").isJsonArray()) {
                for (JsonElement e : data.getAsJsonArray("skins")) {
                    JsonObject s = e.getAsJsonObject();
                    String b64 = str(s, "texture"), hash = str(s, "hash");
                    if (b64 == null || hash == null || b64.length() > 200_000) continue;
                    int[] px;
                    try {
                        px = decode(Base64.getDecoder().decode(b64));
                    } catch (Exception bad) {
                        continue;
                    }
                    if (px == null) continue;
                    boolean slim = s.has("slim") && !s.get("slim").isJsonNull() && s.get("slim").getAsBoolean();
                    long at = time(str(s, "changed_at"));
                    out.add(new Past(hash, Tex.of(px, slim), at, at, false));
                }
            }
            return out;
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skin history of {} (crafty.gg) failed: {}", id, e.toString());
            return null;
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    private static long time(String iso) {
        if (iso == null) return 0;
        try {
            return OffsetDateTime.parse(iso).toInstant().toEpochMilli();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Libère les textures (écran Skins fermé) ; les pixels restent en cache. Thread du jeu. */
    public static void releaseTextures() {
        synchronized (TEXTURES) {
            for (Tex t : TEXTURES) t.release();
            TEXTURES.clear();
        }
    }
}
