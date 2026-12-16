package gg.aurora;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import gg.aurora.nametag.NametagSync;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Skins Paranoia : un skin choisi dans le jeu (fichier PNG, skin d'un autre pseudo, presse-papiers), porté sans
 * toucher au compte Mojang. Les autres joueurs du mod le voient : le PNG passe par le serveur Paranoia
 * ({@link Media#sharedSkinCode}) et le profil partagé porte son code « u_… » et le modèle (Classic / Slim).
 * Les skins sont rangés dans config/aurora/skins, toujours en 64x64 (les anciens 64x32 sont convertis à l'import).
 */
public final class Skins {
    private Skins() {}

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final Gson GSON = new Gson();

    private static volatile List<String> saved = List.of();
    /** Texture de chaque skin enregistré (aperçus et le mien), chargée au premier affichage. */
    private static final Map<String, PlayerSkin> LOADED = new ConcurrentHashMap<>();
    private static final java.util.Set<String> BROKEN = ConcurrentHashMap.newKeySet();
    private static int seq;
    /** Nom choisi par le joueur pour chaque skin (le fichier garde son nom) : config/aurora/skins/names.json. */
    private static final Map<String, String> LABELS = new ConcurrentHashMap<>();

    static {
        scan();
    }

    public static Path folder() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("aurora/skins");
    }

    /** Fichier du skin enregistré sous ce nom, ou null. */
    public static Path file(String name) {
        if (name == null || name.isBlank() || !name.matches("[a-z0-9_-]{1,32}")) return null;
        Path p = folder().resolve(name + ".png");
        return Files.isRegularFile(p) ? p : null;
    }

    /** Skins enregistrés, du plus récent au plus ancien. */
    public static List<String> saved() {
        return saved;
    }

    private static List<String> split(String csv) {
        List<String> out = new ArrayList<>();
        for (String s : csv.split(",")) if (!s.isBlank() && !out.contains(s.trim())) out.add(s.trim());
        return out;
    }

    /**
     * Bibliothèque dans son ordre rangé (Settings.skinRecent, gardé tel quel), puis les skins jamais rangés, du plus
     * récent import au plus ancien. Porter un skin ne le déplace pas ; un nouvel import arrive en tête.
     */
    public static List<String> library() {
        List<String> all = saved, out = new ArrayList<>();
        for (String n : split(Settings.skinRecent)) if (all.contains(n)) out.add(n);
        for (String n : all) if (!out.contains(n)) out.add(n);
        return out;
    }

    public static List<String> favorites() {
        List<String> out = new ArrayList<>();
        for (String n : split(Settings.skinFavorites)) if (saved.contains(n)) out.add(n);
        return out;
    }

    public static boolean favorite(String name) {
        return split(Settings.skinFavorites).contains(name);
    }

    public static void toggleFavorite(String name) {
        List<String> f = split(Settings.skinFavorites);
        if (!f.remove(name)) f.add(0, name);
        Settings.skinFavorites = String.join(",", f);
        Config.save();
    }

    private static Path labelsFile() {
        return folder().resolve("names.json");
    }

    private static void loadLabels() {
        LABELS.clear();
        try {
            Path f = labelsFile();
            if (!Files.isRegularFile(f)) return;
            JsonObject o = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), JsonObject.class);
            if (o != null) for (var e : o.entrySet()) if (e.getValue().isJsonPrimitive()) LABELS.put(e.getKey(), e.getValue().getAsString());
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skins : noms illisibles : {}", e.toString());
        }
    }

    private static void saveLabels() {
        JsonObject o = new JsonObject();
        for (var e : new java.util.TreeMap<>(LABELS).entrySet()) o.addProperty(e.getKey(), e.getValue());
        try {
            Files.createDirectories(folder());
            Files.writeString(labelsFile(), GSON.toJson(o), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skins : noms non enregistrés : {}", e.toString());
        }
    }

    /** Nom affiché d'un skin enregistré : celui choisi par le joueur, sinon le nom du fichier. */
    public static String label(String name) {
        String l = name == null ? null : LABELS.get(name);
        return l != null ? l : name;
    }

    /** Renomme un skin (32 caractères au plus). Vide = revient au nom du fichier. */
    public static void rename(String name, String label) {
        if (file(name) == null) return;
        String l = label == null ? "" : label.strip().replaceAll("\\s+", " ");
        if (l.length() > 32) l = l.substring(0, 32).strip();
        if (l.isEmpty() || l.equals(name)) LABELS.remove(name);
        else LABELS.put(name, l);
        saveLabels();
    }

    /**
     * Fige l'ordre de la bibliothèque d'avant l'import (order) ; un nouveau skin arrive en tête, un skin remplacé
     * garde sa place.
     */
    private static void placeNew(String name, List<String> order) {
        List<String> o = new ArrayList<>(order);
        if (!o.contains(name)) o.add(0, name);
        Settings.skinRecent = String.join(",", o);
    }

    public static void scan() {
        List<Path> files = new ArrayList<>();
        try {
            Files.createDirectories(folder());
            try (var list = Files.list(folder())) {
                list.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png")).forEach(files::add);
            }
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skins : dossier illisible : {}", e.toString());
        }
        files.sort((a, b) -> Long.compare(stamp(b), stamp(a)));
        List<String> out = new ArrayList<>();
        for (Path p : files) {
            String n = p.getFileName().toString();
            n = n.substring(0, n.length() - 4);
            if (n.matches("[a-z0-9_-]{1,32}")) out.add(n);
        }
        saved = List.copyOf(out);
        loadLabels();
    }

    private static long stamp(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    private static PlayerModelType model(boolean slim) {
        return slim ? PlayerModelType.SLIM : PlayerModelType.WIDE;
    }

    /**
     * Skin enregistré prêt à afficher (aperçus de l'écran Skin), ou null tant qu'il charge. Le modèle est celui du
     * réglage pour le skin porté, sinon celui deviné d'après les pixels.
     */
    public static PlayerSkin of(String name) {
        PlayerSkin s = LOADED.get(name);
        if (s != null || BROKEN.contains(name)) return s;
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) return null;
        Path f = file(name);
        if (f == null) {
            BROKEN.add(name);
            return null;
        }
        try (var in = Files.newInputStream(f)) {
            NativeImage img = NativeImage.read(in);
            if (img.getWidth() != 64 || img.getHeight() != 64) {
                img.close();
                BROKEN.add(name);
                return null;
            }
            boolean slim = slim(img.getPixels());
            opaque(img);
            Identifier id = Identifier.fromNamespaceAndPath("aurora", "skin/" + name + "_" + (seq++));
            mc.getTextureManager().register(id, new DynamicTexture(() -> "Paranoia skin", img));
            s = PlayerSkin.insecure(new ClientAsset.ResourceTexture(id, id), null, null, model(slim));
            LOADED.put(name, s);
            return s;
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skins : « {} » illisible : {}", name, e.toString());
            BROKEN.add(name);
            return null;
        }
    }

    /** Oublie la texture d'un skin (remplacé ou supprimé). Thread du jeu. */
    private static void unload(String name) {
        BROKEN.remove(name);
        PlayerSkin s = LOADED.remove(name);
        if (s != null) Minecraft.getInstance().getTextureManager().release(s.body().texturePath());
    }

    /** Skin + modèle déjà combinés, par skin d'origine (getSkin est appelé plusieurs fois par joueur et par image). */
    private static final Map<PlayerSkin, Object[]> WORN = new IdentityHashMap<>();

    private static PlayerSkin with(PlayerSkin s, ClientAsset.Texture body, PlayerModelType m) {
        Object[] c = WORN.get(s);
        if (c != null && c[0] == body && c[1] == m) return (PlayerSkin) c[2];
        if (WORN.size() > 256) WORN.clear();
        PlayerSkin out = new PlayerSkin(body, s.cape(), s.elytra(), m, s.secure());
        WORN.put(s, new Object[]{body, m, out});
        return out;
    }

    /** Mon skin d'origine (compte Mojang) remplacé par le skin Paranoia choisi, s'il y en a un. */
    public static PlayerSkin mine(PlayerSkin s) {
        if (s == null || Settings.skin.isEmpty()) return s;
        PlayerSkin own = of(Settings.skin);
        return own == null ? s : with(s, own.body(), model(Settings.skinSlim));
    }

    /** Skin affiché pour ce joueur : le mien, ou celui qu'un autre joueur du mod partage (selon mon réglage). */
    public static PlayerSkin worn(AbstractClientPlayer p, PlayerSkin s) {
        if (s == null) return null;
        if (p == Minecraft.getInstance().player) return mine(s);
        var prof = NametagSync.profile(p.getUUID());
        if (prof == null || prof.skin() == null || prof.skin().isEmpty()) return s;
        ClientAsset.Texture body = Media.remoteSkin(p.getUUID(), prof.skin());
        return body == null ? s : with(s, body, model("slim".equals(prof.skinModel())));
    }

    public static void select(String name) {
        Settings.skin = name == null ? "" : name;
        PlayerSkin s = name == null || name.isEmpty() ? null : of(name);
        if (s != null) Settings.skinSlim = s.model() == PlayerModelType.SLIM;
        changed();
    }

    /** Retour au skin du compte Mojang. */
    public static void reset() {
        Settings.skin = "";
        changed();
    }

    public static void setSlim(boolean slim) {
        Settings.skinSlim = slim;
        changed();
    }

    public static void delete(String name) {
        Path f = file(name);
        if (f == null) return;
        try {
            Files.deleteIfExists(f);
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skins : suppression impossible : {}", e.toString());
            return;
        }
        unload(name);
        if (name.equals(Settings.skin)) Settings.skin = "";
        List<String> favs = split(Settings.skinFavorites), recent = split(Settings.skinRecent);
        favs.remove(name);
        recent.remove(name);
        Settings.skinFavorites = String.join(",", favs);
        Settings.skinRecent = String.join(",", recent);
        if (LABELS.remove(name) != null) saveLabels();
        scan();
        changed();
    }

    private static void changed() {
        Config.save();
        Media.sharedSkinCode();
        NametagSync.markDirty();
        if (Settings.skinMojang && !Settings.skin.isEmpty() && onRemoteServer(Minecraft.getInstance())) {
            Toasts.push(Icons.INFO, "Skin", "Mod players see it now, everyone else after you rejoin this server", false);
        }
    }

    private static final String SERVICES = "https://api.minecraftservices.com/minecraft/profile";
    private static volatile boolean mojangBusy;
    private static volatile long mojangRetryAt;
    private static int mojangTicks;

    /** Le skin porté est-il déjà sur le compte Minecraft ? */
    public static boolean onAccount() {
        String want = wanted();
        return want != null && want.equals(Settings.skinMojangApplied);
    }

    /** Sur un serveur multijoueur (pas en solo) : un changement de skin Mojang n'y serait vu qu'à la reconnexion. */
    private static boolean onRemoteServer(Minecraft mc) {
        return mc.getConnection() != null && !mc.isLocalServer();
    }

    /** Ce qui doit être sur le compte Minecraft (« nom|modèle|date du fichier »), ou null s'il n'y a rien à envoyer. */
    private static String wanted() {
        if (Settings.skin.isEmpty()) return null;
        Path f = file(Settings.skin);
        return f == null ? null : Settings.skin + "|" + (Settings.skinSlim ? "slim" : "classic") + "|" + stamp(f);
    }

    /**
     * Comme Essential : le skin choisi est mis tout de suite sur le compte Minecraft (API officielle de Mojang), même
     * en jeu. Les joueurs du mod reçoivent l'empreinte de la texture (m_…) et la lisent sur textures.minecraft.net ;
     * les autres le voient à la connexion suivante. Le jeton du jeu ne part que vers Mojang.
     */
    public static void tick(Minecraft mc) {
        if (++mojangTicks % 5 != 0 || !Settings.skinMojang || mojangBusy || System.currentTimeMillis() < mojangRetryAt) return;
        String want = wanted();
        if (want != null && want.equals(Settings.skinMojangApplied) && Settings.skinMojangHash.isEmpty() && !hashAsked && mc.getUser() != null) {
            hashAsked = true;
            readAccountHash(mc, mc.getUser().getAccessToken());
            return;
        }
        if (want == null || want.equals(Settings.skinMojangApplied) || mc.getUser() == null) return;
        String token = mc.getUser().getAccessToken();
        if (token == null || token.length() < 20) {
            mojangRetryAt = Long.MAX_VALUE;
            return;
        }
        Path f = file(Settings.skin);
        boolean slim = Settings.skinSlim, first = Settings.skinMojangApplied.isEmpty();
        mojangBusy = true;
        Thread t = new Thread(() -> {
            try {
                if (first) keepAccountSkin(token);
                HttpResponse<String> res = uploadToMojang(token, Files.readAllBytes(f), slim);
                int code = res.statusCode();
                if (code == 200) {
                    String hash = activeTextureHash(res.body());
                    mc.execute(() -> {
                        Settings.skinMojangApplied = want;
                        Settings.skinMojangHash = hash;
                        Config.save();
                        NametagSync.markDirty();
                    });
                } else if (code == 401) {
                    mojangRetryAt = System.currentTimeMillis() + 10 * 60_000;
                    fail("Minecraft session expired: restart the game to apply your skin to your account");
                } else {
                    mojangRetryAt = System.currentTimeMillis() + (code == 429 ? 60_000 : 5 * 60_000);
                    Aurora.LOGGER.warn("Skin refused by Mojang ({})", code);
                }
            } catch (Exception e) {
                mojangRetryAt = System.currentTimeMillis() + 60_000;
                Aurora.LOGGER.warn("Skin not sent to Mojang: {}", e.toString());
            } finally {
                mojangBusy = false;
            }
        }, "Paranoia skin upload");
        t.setDaemon(true);
        t.start();
    }

    private static boolean hashAsked;

    /** Skin appliqué avant que son empreinte soit gardée : relue une fois sur le profil du compte. */
    private static void readAccountHash(Minecraft mc, String token) {
        if (token == null || token.length() < 20) return;
        Thread t = new Thread(() -> {
            try {
                HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(SERVICES)).timeout(Duration.ofSeconds(10))
                        .header("authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
                String hash = r.statusCode() == 200 ? activeTextureHash(r.body()) : "";
                if (!hash.isEmpty()) mc.execute(() -> {
                    Settings.skinMojangHash = hash;
                    Config.save();
                    NametagSync.markDirty();
                });
            } catch (Exception e) {
                Aurora.LOGGER.debug("Skin hash not read: {}", e.toString());
            }
        }, "Paranoia skin hash");
        t.setDaemon(true);
        t.start();
    }

    /** Empreinte de la texture active dans la réponse de Mojang (url …/texture/<hash>), vide si absente. */
    static String activeTextureHash(String profileJson) {
        try {
            JsonObject prof = GSON.fromJson(profileJson, JsonObject.class);
            for (var e : prof.getAsJsonArray("skins")) {
                JsonObject sk = e.getAsJsonObject();
                if (!"ACTIVE".equals(sk.get("state").getAsString())) continue;
                String u = sk.get("url").getAsString();
                String hash = u.substring(u.lastIndexOf('/') + 1);
                return hash.matches("[0-9a-f]{32,64}") ? hash : "";
            }
        } catch (RuntimeException ignored) {
        }
        return "";
    }

    /** POST multipart du PNG et du modèle sur le compte. Renvoie la réponse (profil avec la nouvelle texture). */
    private static HttpResponse<String> uploadToMojang(String token, byte[] png, boolean slim) throws Exception {
        String b = "----ParanoiaSkin" + Long.toHexString(System.nanoTime());
        var out = new java.io.ByteArrayOutputStream();
        out.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\n" + (slim ? "slim" : "classic") + "\r\n"
                + "--" + b + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(png);
        out.write(("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(SERVICES + "/skins")).timeout(Duration.ofSeconds(20))
                .header("authorization", "Bearer " + token).header("content-type", "multipart/form-data; boundary=" + b)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
        return r;
    }

    /**
     * Avant le tout premier envoi : copie le skin actuel du compte dans la bibliothèque (« mojang_… »), pour qu'il
     * ne soit jamais perdu.
     */
    private static void keepAccountSkin(String token) {
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(SERVICES)).timeout(Duration.ofSeconds(10))
                    .header("authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) return;
            JsonObject prof = GSON.fromJson(r.body(), JsonObject.class);
            if (!prof.has("skins")) return;
            for (var e : prof.getAsJsonArray("skins")) {
                JsonObject sk = e.getAsJsonObject();
                if (!sk.has("state") || !"ACTIVE".equals(sk.get("state").getAsString())) continue;
                String u = sk.get("url").getAsString().replaceFirst("^http://", "https://");
                if (!u.startsWith("https://textures.minecraft.net/texture/")) return;
                String tail = u.substring(u.lastIndexOf('/') + 1).replaceAll("[^a-z0-9]", "");
                String name = "mojang_" + tail.substring(0, Math.min(10, tail.length()));
                if (file(name) != null) return;
                HttpResponse<byte[]> png = HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(10)).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                if (png.statusCode() != 200 || png.body().length > 1 << 20) return;
                int[] px;
                int w, h;
                try (NativeImage img = NativeImage.read(png.body())) {
                    w = img.getWidth();
                    h = img.getHeight();
                    px = img.getPixels();
                }
                int[] norm = normalize(w, h, px);
                if (norm == null) return;
                Files.createDirectories(folder());
                Files.write(folder().resolve(name + ".png"), Media.png(64, 64, norm));
                Minecraft.getInstance().execute(Skins::scan);
                return;
            }
        } catch (Exception e) {
            Aurora.LOGGER.warn("Account skin not kept: {}", e.toString());
        }
    }

    private static void fail(String msg) {
        Toasts.push(Icons.INFO, "Skin", msg, true);
    }

    /** Fichier PNG choisi sur le PC. */
    public static void importDialog() {
        Thread t = new Thread(() -> {
            String path = Compat.fileDialog(false, "Import a skin", "", "PNG skin (64x64)", "png");
            if (path == null) return;
            Path src = Path.of(path);
            try {
                if (Files.size(src) > 1L << 20) {
                    fail("The file is over 1 MB");
                    return;
                }
                String base = src.getFileName().toString().replaceFirst("(?i)\\.png$", "");
                add(base, Files.readAllBytes(src), null);
            } catch (Exception e) {
                Aurora.LOGGER.warn("Skin import failed", e);
                fail("This file is not a readable PNG");
            }
        }, "Paranoia skin import");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Un ancien skin Mojang de l'historique (textures.minecraft.net) : copié dans la bibliothèque puis porté, ou
     * simplement porté s'il y est déjà.
     */
    public static void importHistory(String url, boolean slim) {
        String u = url == null ? "" : url.replaceFirst("^http://", "https://");
        if (!u.startsWith("https://textures.minecraft.net/texture/")) {
            fail("This skin cannot be downloaded");
            return;
        }
        String tail = u.substring(u.lastIndexOf('/') + 1).replaceAll("[^a-z0-9]", "");
        String name = "mojang_" + tail.substring(0, Math.min(10, tail.length()));
        if (file(name) != null) {
            select(name);
            setSlim(slim);
            return;
        }
        Thread t = new Thread(() -> {
            try {
                HttpResponse<byte[]> png = HTTP.send(HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(10)).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                if (png.statusCode() != 200 || png.body().length > 1 << 20) throw new java.io.IOException("skin " + png.statusCode());
                add(name, png.body(), slim);
            } catch (Exception e) {
                Aurora.LOGGER.warn("History skin not fetched: {}", e.toString());
                fail("Mojang could not be reached, try again");
            }
        }, "Paranoia skin fetch");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Skin déjà téléchargé par la fenêtre « Add a skin » (pixels 64x64 de {@link SkinLookup}) : enregistré sous
     * « pseudo_empreinte » puis porté. Le même skin déjà dans la bibliothèque est simplement porté, à sa place.
     */
    public static void importPixels(String player, String label, int[] px, boolean slim) {
        if (px == null || px.length != 64 * 64) {
            fail("This skin is still loading");
            return;
        }
        String base = player.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
        String name = (base.isEmpty() ? "skin" : base) + "_" + String.format("%06x", java.util.Arrays.hashCode(px) & 0xFFFFFF);
        if (file(name) != null) {
            select(name);
            setSlim(slim);
            Toasts.push(Icons.CHECK, "Skin", "Now wearing « " + label(name) + " »", false);
            return;
        }
        int[] copy = px.clone();
        Thread t = new Thread(() -> {
            try {
                save(name, Media.png(64, 64, copy), slim, label);
            } catch (Exception e) {
                Aurora.LOGGER.warn("Skin not saved", e);
                fail("This skin could not be saved");
            }
        }, "Paranoia skin save");
        t.setDaemon(true);
        t.start();
    }

    /** Image copiée (Ctrl+C sur un PNG de skin). */
    public static void importClipboard() {
        CapeImport.Frames f = Media.clipboardImage();
        if (f == null || f.argb().isEmpty()) {
            fail("Copy a skin image first");
            return;
        }
        try {
            int[] px = normalize(f.w(), f.h(), f.argb().get(0));
            if (px == null) {
                fail("A skin is a 64x64 (or 64x32) image");
                return;
            }
            save("pasted", Media.png(64, 64, px), slim(px), null);
        } catch (Exception e) {
            Aurora.LOGGER.warn("Skin paste failed", e);
            fail("This image could not be read");
        }
    }

    /** PNG reçu (fichier ou Mojang) : vérifié, mis au format 64x64, enregistré puis porté. slim null = deviné. */
    private static void add(String name, byte[] bytes, Boolean slim) throws Exception {
        int w, h;
        int[] px;
        try (NativeImage img = NativeImage.read(bytes)) {
            w = img.getWidth();
            h = img.getHeight();
            px = img.getPixels();
        }
        int[] out = normalize(w, h, px);
        if (out == null) {
            fail("A skin is a 64x64 (or 64x32) image");
            return;
        }
        save(name, Media.png(64, 64, out), slim != null ? slim : slim(out), null);
    }

    /** Enregistre le PNG puis le porte. label : nom affiché d'un nouveau skin (null = nom du fichier). */
    private static void save(String name, byte[] png, boolean slim, String label) throws Exception {
        String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "_").replaceAll("^_+|_+$", "");
        if (slug.isEmpty()) slug = "skin";
        if (slug.length() > 32) slug = slug.substring(0, 32);
        Files.createDirectories(folder());
        boolean existed = file(slug) != null;
        Files.write(folder().resolve(slug + ".png"), png);
        String done = slug;
        Minecraft.getInstance().execute(() -> {
            List<String> before = new ArrayList<>(library());
            if (!existed) before.remove(done);
            unload(done);
            scan();
            if (label != null && !existed) {
                LABELS.put(done, label);
                saveLabels();
            }
            placeNew(done, before);
            Settings.skin = done;
            Settings.skinSlim = slim;
            changed();
            Toasts.push(Icons.CHECK, "Skin", "Now wearing « " + label(done) + " »", false);
        });
    }

    /** Pixels ARGB au format 64x64 (un 64x32 est converti comme le fait le jeu), ou null si ce n'est pas un skin. */
    static int[] normalize(int w, int h, int[] px) {
        if (w != 64 || h != 64 && h != 32) return null;
        int[] out = new int[64 * 64];
        System.arraycopy(px, 0, out, 0, 64 * h);
        if (h == 32) {
            mirror(out, 4, 16, 4, 4, 20, 48);
            mirror(out, 8, 16, 4, 4, 24, 48);
            mirror(out, 0, 20, 4, 12, 24, 52);
            mirror(out, 4, 20, 4, 12, 20, 52);
            mirror(out, 8, 20, 4, 12, 16, 52);
            mirror(out, 12, 20, 4, 12, 28, 52);
            mirror(out, 44, 16, 4, 4, 36, 48);
            mirror(out, 48, 16, 4, 4, 40, 48);
            mirror(out, 40, 20, 4, 12, 40, 52);
            mirror(out, 44, 20, 4, 12, 36, 52);
            mirror(out, 48, 20, 4, 12, 32, 52);
            mirror(out, 52, 20, 4, 12, 44, 52);
        }
        return out;
    }

    private static void mirror(int[] px, int sx, int sy, int w, int h, int dx, int dy) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) px[(dy + y) * 64 + dx + (w - 1 - x)] = px[(sy + y) * 64 + sx + x];
        }
    }

    /**
     * Couche de base rendue opaque avant d'en faire une texture, comme le jeu le fait pour les skins Mojang : la
     * transparence n'est permise que sur la seconde couche (pas de skin invisible).
     */
    static void opaque(NativeImage img) {
        int[][] zones = {{0, 0, 32, 16}, {0, 16, 64, 32}, {16, 48, 48, 64}};
        for (int[] z : zones) {
            for (int y = z[1]; y < z[3]; y++) {
                for (int x = z[0]; x < z[2]; x++) img.setPixel(x, y, img.getPixel(x, y) | 0xFF000000);
            }
        }
    }

    /** Bras fins (Alex) : les deux dernières colonnes de l'arrière du bras droit sont vides. */
    static boolean slim(int[] px) {
        for (int y = 20; y < 32; y++) {
            if ((px[y * 64 + 54] >>> 24) != 0 || (px[y * 64 + 55] >>> 24) != 0) return false;
        }
        return true;
    }
}
