package gg.aurora;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Historique de mes skins enregistré par le serveur Paranoia, et images publiques téléchargées (skins, GIF du chat). */
public final class PlayerPages {
    private PlayerPages() {}

    private static final int GIF_FRAMES = 24;

    public record Skin(String url, String model, long seen) {}

    /** Mes skins connus du serveur ; error non nul si la lecture a échoué. */
    public record History(List<Skin> skins, String error) {}

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Paranoia pages");
        t.setDaemon(true);
        return t;
    });
    private static volatile History history;
    private static volatile boolean loading;

    /** L'historique de mes skins, null tant qu'il se charge. */
    public static History history() {
        if (history != null || loading) return history;
        loading = true;
        EXEC.execute(() -> {
            History out;
            try {
                if (!Friends.ensureSession()) out = error(Friends.status.isEmpty() ? "Not connected" : Friends.status);
                else {
                    Friends.Res r = Friends.http("GET", "/v2/page", null);
                    out = r.code() == 200 && r.body() != null ? parse(r.body()) : error(r.message());
                }
            } catch (Exception e) {
                out = error("Server unreachable");
            }
            history = out;
            loading = false;
        });
        return null;
    }

    public static void refresh() {
        history = null;
    }

    private static History error(String msg) {
        return new History(List.of(), msg == null ? "Unavailable" : msg);
    }

    private static History parse(JsonObject o) {
        List<Skin> skins = new ArrayList<>();
        if (o.has("skins") && o.get("skins").isJsonArray()) for (var e : o.getAsJsonArray("skins")) {
            JsonObject s = e.getAsJsonObject();
            skins.add(new Skin(s.get("url").getAsString(), s.get("model").getAsString(), s.get("seen").getAsLong()));
        }
        return new History(skins, null);
    }

    private static boolean skinReported;

    /** Signale au serveur le skin Mojang actuel (une fois par session) : l'historique démarre à partir de là. */
    public static void reportSkin() {
        if (skinReported) return;
        skinReported = true;
        EXEC.execute(() -> {
            try {
                Minecraft mc = Minecraft.getInstance();
                var tex = mc.services().sessionService().getTextures(mc.getGameProfile());
                if (tex == null || tex.skin() == null) return;
                JsonObject b = new JsonObject();
                b.addProperty("url", tex.skin().getUrl());
                b.addProperty("model", "slim".equals(tex.skin().getMetadata("model")) ? "slim" : "wide");
                if (Friends.ensureSession()) Friends.http("POST", "/v2/page/skin", b);
            } catch (Exception e) {
                Aurora.LOGGER.debug("Skin report: {}", e.toString());
                skinReported = false;
            }
        });
    }

    /** Image animée ou fixe : une texture par image, délais en ms. */
    public record Anim(List<Identifier> frames, int[] delays, int w, int h, boolean failed) {
        public Identifier at(long ms) {
            if (frames.size() == 1) return frames.get(0);
            int total = 0;
            for (int d : delays) total += Math.max(20, d);
            long t = ms % Math.max(1, total);
            for (int i = 0; i < frames.size(); i++) {
                t -= Math.max(20, delays[i]);
                if (t < 0) return frames.get(i);
            }
            return frames.get(frames.size() - 1);
        }
    }

    private static final Map<String, Anim> IMAGES = new ConcurrentHashMap<>();
    private static final Anim LOADING_IMG = new Anim(List.of(), new int[0], 0, 0, false), FAILED_IMG = new Anim(List.of(), new int[0], 0, 0, true);
    private static int seq;

    /** Image publique (avatar ou bannière Discord, skin Mojang). */
    public static Anim remoteImage(String url) {
        if (url == null || !(url.startsWith("https://cdn.discordapp.com/") || url.startsWith("http://textures.minecraft.net/") || url.startsWith("https://textures.minecraft.net/")
                || url.startsWith("https://static.klipy.com/")))
            return FAILED_IMG;
        return load("url:" + url, () -> {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET().build();
            HttpResponse<byte[]> r = Friends.HTTP.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() != 200 || r.body().length > 4 << 20) throw new java.io.IOException("status " + r.statusCode());
            return r.body();
        });
    }

    private interface Fetch {
        byte[] get() throws Exception;
    }

    private static Anim load(String key, Fetch fetch) {
        Anim a = IMAGES.get(key);
        if (a != null) return a == LOADING_IMG ? null : a;
        IMAGES.put(key, LOADING_IMG);
        EXEC.execute(() -> {
            try {
                byte[] bytes = fetch.get();
                boolean gif = bytes.length > 3 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F';
                List<NativeImage> imgs = new ArrayList<>();
                int[] delays;
                int w, h;
                if (gif) {
                    Path tmp = Files.createTempFile("paranoia-page-", ".gif");
                    CapeImport.Frames f;
                    try {
                        Files.write(tmp, bytes);
                        f = CapeImport.decode(tmp);
                    } finally {
                        Files.deleteIfExists(tmp);
                    }
                    w = f.w();
                    h = f.h();
                    int n = Math.min(GIF_FRAMES, f.argb().size());
                    delays = new int[n];
                    for (int i = 0; i < n; i++) {
                        NativeImage img = new NativeImage(w, h, false);
                        int[] px = f.argb().get(i);
                        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.setPixel(x, y, px[y * w + x]);
                        imgs.add(img);
                        delays[i] = f.delays()[i];
                    }
                } else {
                    NativeImage img = NativeImage.read(bytes);
                    w = img.getWidth();
                    h = img.getHeight();
                    imgs.add(img);
                    delays = new int[]{100};
                }
                int fw = w, fh = h;
                Minecraft.getInstance().execute(() -> {
                    List<Identifier> ids = new ArrayList<>();
                    for (NativeImage img : imgs) {
                        Identifier id = Identifier.fromNamespaceAndPath("aurora", "dynamic/page_" + (seq++));
                        Minecraft.getInstance().getTextureManager().register(id, new gg.aurora.render.SharpTexture(() -> "Paranoia page image", img));
                        ids.add(id);
                    }
                    IMAGES.put(key, new Anim(ids, delays, fw, fh, false));
                });
            } catch (Exception e) {
                Aurora.LOGGER.debug("Page image {}: {}", key, e.toString());
                IMAGES.put(key, FAILED_IMG);
            }
        });
        return null;
    }

    /** Skin de l'historique en PlayerSkin (texture téléchargée depuis Mojang), ou null tant qu'il charge. */
    public static PlayerSkin skinOf(Skin s) {
        Anim a = remoteImage(s.url());
        if (a == null || a.failed() || a.frames().isEmpty()) return null;
        Identifier id = a.frames().get(0);
        if (a.h() == 32) {
            Anim up = IMAGES.get("legacy:" + s.url());
            if (up == null) {
                Anim converted = legacy(a, "legacy:" + s.url());
                if (converted == null) return null;
                up = converted;
            }
            id = up.frames().get(0);
        }
        return PlayerSkin.insecure(new ClientAsset.ResourceTexture(id, id), null, null, "slim".equals(s.model()) ? PlayerModelType.SLIM : PlayerModelType.WIDE);
    }

    private static Anim legacy(Anim a, String key) {
        var tm = Minecraft.getInstance().getTextureManager();
        if (!(tm.getTexture(a.frames().get(0)) instanceof DynamicTexture d) || d.getPixels() == null) return null;
        NativeImage src = d.getPixels();
        NativeImage out = new NativeImage(64, 64, true);
        out.copyFrom(src);
        copyMirrored(src, out, 4, 16, 4, 4, 20, 48);
        copyMirrored(src, out, 8, 16, 4, 4, 24, 48);
        copyMirrored(src, out, 0, 20, 4, 12, 24, 52);
        copyMirrored(src, out, 4, 20, 4, 12, 20, 52);
        copyMirrored(src, out, 8, 20, 4, 12, 16, 52);
        copyMirrored(src, out, 12, 20, 4, 12, 28, 52);
        copyMirrored(src, out, 44, 16, 4, 4, 36, 48);
        copyMirrored(src, out, 48, 16, 4, 4, 40, 48);
        copyMirrored(src, out, 40, 20, 4, 12, 40, 52);
        copyMirrored(src, out, 44, 20, 4, 12, 36, 52);
        copyMirrored(src, out, 48, 20, 4, 12, 32, 52);
        copyMirrored(src, out, 52, 20, 4, 12, 44, 52);
        Identifier id = Identifier.fromNamespaceAndPath("aurora", "dynamic/page_" + (seq++));
        tm.register(id, new DynamicTexture(() -> "Paranoia legacy skin", out));
        Anim anim = new Anim(List.of(id), new int[]{100}, 64, 64, false);
        IMAGES.put(key, anim);
        return anim;
    }

    private static void copyMirrored(NativeImage src, NativeImage dst, int sx, int sy, int w, int h, int dx, int dy) {
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) dst.setPixel(dx + (w - 1 - x), dy + y, src.getPixel(sx + x, sy + y));
    }
}
