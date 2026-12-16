package gg.aurora.module;

import static gg.aurora.render.FxRender.quad;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gg.aurora.Friends;
import gg.aurora.nametag.NametagSync;
import gg.aurora.render.FxRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * État « en direct » partagé entre joueurs du client : trois points au-dessus de la tête quand un
 * joueur écrit un message privé, et pings.
 */
public final class Live {
    private Live() {}

    /** until: the server keeps "typing" 4 s after the last key, pushes or polls refresh it. */
    private record State(boolean typing, long until) {}

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Paranoia-Live");
        t.setDaemon(true);
        return t;
    });
    private static long nextPoll, lastTypingSent;
    private static volatile boolean polling;

    /** J'écris dans les messages privés (appelé à chaque touche ; envoyé au plus toutes les 2 s). */
    public static void typed() {
        long now = System.currentTimeMillis();
        if (now - lastTypingSent > 2000) {
            lastTypingSent = now;
            Friends.sendLive(true);
        }
    }

    public static void stoppedTyping() {
        if (lastTypingSent != 0) {
            lastTypingSent = 0;
            Friends.sendLive(false);
        }
    }

    public static void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null) {
            STATES.clear();
            return;
        }
        long now = System.currentTimeMillis();
        STATES.values().removeIf(s -> s.until() < now);
        // pushed by LiveSync while the socket is up
        if (gg.aurora.nametag.LiveSync.connected() || now < nextPoll || polling) return;
        nextPoll = now + 1500;
        List<UUID> ids = new ArrayList<>();
        for (Player p : mc.level.players()) {
            if (p == mc.player || p.distanceToSqr(mc.player) > 160 * 160) continue;
            if (NametagSync.profile(p.getUUID()) != null) ids.add(p.getUUID());
        }
        if (ids.isEmpty()) {
            STATES.clear();
            return;
        }
        polling = true;
        EXEC.execute(() -> {
            try {
                JsonObject o = Friends.fetchLive(ids);
                if (o == null) return;
                long serverNow = o.has("now") ? o.get("now").getAsLong() : System.currentTimeMillis();
                JsonObject live = o.has("live") ? o.getAsJsonObject("live") : new JsonObject();
                for (UUID id : ids) {
                    String key = id.toString().replace("-", "");
                    if (live.get(key) instanceof JsonObject s) apply(id, s, serverNow);
                    else STATES.remove(id);
                }
            } catch (Exception ignored) {
            } finally {
                polling = false;
            }
        });
    }

    /** State pushed by the server (game thread); same reach as the polling: players within 160 blocks. */
    public static void received(UUID id, JsonObject s, long serverNow) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        Player p = mc.level.getPlayerByUUID(id);
        if (p == null || p == mc.player || p.distanceToSqr(mc.player) > 160 * 160) return;
        apply(id, s, serverNow);
    }

    private static void apply(UUID id, JsonObject s, long serverNow) {
        if (s.has("typing") && s.get("typing").getAsBoolean()) STATES.put(id, new State(true, System.currentTimeMillis() + 4000));
        else STATES.remove(id);
        if (s.get("ping") instanceof JsonObject pg) {
            long at = pg.has("at") ? pg.get("at").getAsLong() : serverNow;
            gg.aurora.waypoint.Pings.received(id, pg, Math.max(0, serverNow - at));
        }
    }

    private static final Identifier WHITE = Identifier.fromNamespaceAndPath("aurora", "textures/cosmetic/white.png");
    private static final Identifier GLOW = Identifier.fromNamespaceAndPath("aurora", "textures/ui/glow.png");

    public static void renderWorld(PoseStack pose, MultiBufferSource consumers, Vec3 cam, float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (consumers == null || mc.level == null || STATES.isEmpty()) return;
        Quaternionf rot = mc.gameRenderer.getMainCamera().rotation();
        Vector3f right = rot.transform(new Vector3f(1, 0, 0)), up = rot.transform(new Vector3f(0, 1, 0));
        Matrix4f m = pose.last().pose();
        RenderType bg = net.minecraft.client.renderer.rendertype.RenderTypes.entityTranslucent(WHITE), dots = FxRender.additive(GLOW);
        boolean any = false;
        float time = (System.currentTimeMillis() % 100000) / 1000f;
        for (Player p : mc.level.players()) {
            State s = STATES.get(p.getUUID());
            if (s == null || !s.typing() || p.isInvisible()) continue;
            any = true;
            double x = Mth.lerp(pt, p.xo, p.getX()) - cam.x, y = Mth.lerp(pt, p.yo, p.getY()) + p.getBbHeight() + 0.75 - cam.y,
                    z = Mth.lerp(pt, p.zo, p.getZ()) - cam.z;
            VertexConsumer b = consumers.getBuffer(bg);
            quad(b, m, right, up, (float) x, (float) y, (float) z, 0.32f, 0.14f, 0xB0101018);
            VertexConsumer d = consumers.getBuffer(dots);
            for (int i = 0; i < 3; i++) {
                float bounce = (float) Math.max(0, Math.sin(time * 6 - i * 0.9)) * 0.04f;
                float ox = (i - 1) * 0.18f;
                float px = (float) x + right.x * ox + up.x * bounce, py = (float) y + right.y * ox + up.y * bounce, pz = (float) z + right.z * ox + up.z * bounce;
                quad(d, m, right, up, px, py, pz, 0.07f, 0.07f, 0xF0FFFFFF);
            }
        }
        if (any && consumers instanceof MultiBufferSource.BufferSource bs) {
            bs.endBatch(bg);
            bs.endBatch(dots);
        }
    }

}
