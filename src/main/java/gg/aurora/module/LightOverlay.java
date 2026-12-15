package gg.aurora.module;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Rows;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Light: the light level Minecraft itself uses (0 to 15) written on every visible block face,
 * read from the face's neighbour block, rescanned 4 times a second so torches and day/night show up live.
 */
public final class LightOverlay {
    private LightOverlay() {}

    public static final String[] MODES = {"Combined", "Block light", "Sky light"};

    public static final Module LIGHT = Modules.register(new Module("light_level", "Light", Category.VISUALS, Icons.SUN, false))
            .withSettings(() -> List.of(
                    new Rows.Info("On each face", "The level mobs and plants see, read from the game"),
                    new Rows.Choice("Light", MODES, () -> (int) LightOverlay.LIGHT.opt("mode", 0), i -> LightOverlay.LIGHT.set("mode", i)),
                    new Rows.Slider("Distance", null, 3, 16, 1, () -> LightOverlay.LIGHT.opt("radius", 8), v -> LightOverlay.LIGHT.set("radius", v),
                            v -> Math.round(v) + " blocks"),
                    new Rows.Toggle("Top faces only", "Where mobs can spawn: less text on screen",
                            () -> LightOverlay.LIGHT.flag("topOnly", false), v -> LightOverlay.LIGHT.set("topOnly", v)),
                    new Rows.Toggle("Hide bright faces", "Only levels below 8", () -> LightOverlay.LIGHT.flag("darkOnly", false),
                            v -> LightOverlay.LIGHT.set("darkOnly", v))));

    public static void init() {}

    private static final int MAX = 4096;
    private static final Direction[] DIRS = Direction.values();
    /** x, y, z, direction, level per face; rebuilt by scan(), read every frame. */
    private static int[] faces = new int[0];
    private static int count;
    private static int age;

    /** Every 5 ticks: light updates (torch placed, sunrise) show within a quarter of a second. */
    public static void tick(Minecraft mc) {
        if (!LIGHT.enabled || mc.level == null || mc.player == null) {
            count = 0;
            return;
        }
        if (age++ % 5 == 0) scan(mc);
    }

    private static void scan(Minecraft mc) {
        var level = mc.level;
        int r = (int) LIGHT.opt("radius", 8), mode = (int) LIGHT.opt("mode", 0);
        boolean topOnly = LIGHT.flag("topOnly", false), darkOnly = LIGHT.flag("darkOnly", false);
        BlockPos c = mc.player.blockPosition();
        int[] out = faces.length == MAX * 5 ? faces : new int[MAX * 5];
        int n = 0;
        var pos = new BlockPos.MutableBlockPos();
        var side = new BlockPos.MutableBlockPos();
        scan:
        for (int dy = -r; dy <= r; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r * r) continue;
                    pos.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    var state = level.getBlockState(pos);
                    if (state.isAir() || !state.isSolidRender()) continue;
                    for (Direction d : DIRS) {
                        if (topOnly && d != Direction.UP) continue;
                        side.setWithOffset(pos, d);
                        if (level.getBlockState(side).isSolidRender()) continue;
                        int v = switch (mode) {
                            case 1 -> level.getBrightness(LightLayer.BLOCK, side);
                            case 2 -> level.getBrightness(LightLayer.SKY, side);
                            default -> level.getMaxLocalRawBrightness(side);
                        };
                        if (darkOnly && v >= 8) continue;
                        int i = n * 5;
                        out[i] = pos.getX();
                        out[i + 1] = pos.getY();
                        out[i + 2] = pos.getZ();
                        out[i + 3] = d.ordinal();
                        out[i + 4] = v;
                        if (++n >= MAX) break scan;
                    }
                }
            }
        }
        faces = out;
        count = n;
    }

    /** 0 red (hostile mobs spawn at block light 0), then orange, yellow, green as the face gets brighter. */
    private static int color(int v) {
        if (v == 0) return 0xFFFF4A4A;
        if (v < 8) return 0xFFFFA23A;
        if (v < 12) return 0xFFF5E05A;
        return 0xFF7CF08A;
    }

    //? if >=26.2 {
    /*public static void renderWorld(PoseStack pose, net.minecraft.client.renderer.SubmitNodeCollector out, Vec3 cam) {
    *///?} else {
    public static void renderWorld(PoseStack pose, MultiBufferSource out, Vec3 cam) {
    //?}
        if (!LIGHT.enabled || count == 0 || out == null) return;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        float yaw = Math.round(mc.gameRenderer.getMainCamera().yRot() / 90f) * 90f;
        float s = 0.025f;
        int[] f = faces;
        for (int k = 0; k < count; k++) {
            int i = k * 5;
            Direction d = DIRS[f[i + 3]];
            double fx = f[i] + 0.5 + d.getStepX() * 0.5, fy = f[i + 1] + 0.5 + d.getStepY() * 0.5, fz = f[i + 2] + 0.5 + d.getStepZ() * 0.5;
            if ((cam.x - fx) * d.getStepX() + (cam.y - fy) * d.getStepY() + (cam.z - fz) * d.getStepZ() <= 0) continue;
            pose.pushPose();
            pose.translate(fx - cam.x + d.getStepX() * 0.01, fy - cam.y + d.getStepY() * 0.01, fz - cam.z + d.getStepZ() * 0.01);
            switch (d) {
                case UP -> {
                    pose.mulPose(Axis.YP.rotationDegrees(180 - yaw));
                    pose.mulPose(Axis.XP.rotationDegrees(-90));
                }
                case DOWN -> {
                    pose.mulPose(Axis.YP.rotationDegrees(-yaw));
                    pose.mulPose(Axis.XP.rotationDegrees(90));
                }
                default -> pose.mulPose(Axis.YP.rotation((float) Math.atan2(d.getStepX(), d.getStepZ())));
            }
            pose.scale(s, -s, s);
            String t = Integer.toString(f[i + 4]);
            //? if >=26.2 {
            /*out.submitText(pose, -font.width(t) / 2f, -4, net.minecraft.util.FormattedCharSequence.forward(t, net.minecraft.network.chat.Style.EMPTY),
                    false, Font.DisplayMode.POLYGON_OFFSET, 0xF000F0, color(f[i + 4]), 0x60000000, 0);
            *///?} else {
            font.drawInBatch(t, -font.width(t) / 2f, -4, color(f[i + 4]), false, pose.last().pose(), out,
                    Font.DisplayMode.POLYGON_OFFSET, 0x60000000, 0xF000F0);
            //?}
            pose.popPose();
        }
    }
}
