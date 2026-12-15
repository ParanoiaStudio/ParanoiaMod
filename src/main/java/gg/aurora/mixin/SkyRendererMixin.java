package gg.aurora.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import gg.aurora.Aurora;
import gg.aurora.module.WorldModules;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.SkyRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Custom Sky : couleur du ciel, étoiles toujours visibles et ambiances en couches (panorama de fond,
 * couche lumineuse additive animée, planète).
 */
@Mixin(SkyRenderer.class)
public class SkyRendererMixin {

    /** Ambiance : ciel procédural (shader) dessiné juste après le ciel vanilla. */
    @Inject(method = "renderSkyDisc", at = @At("TAIL"))
    private void aurora$ambience(CallbackInfo ci) {
        aurora$drawAmbience();
    }

    /** The End has its own sky pass: the chosen ambience covers it too (the Nether has no sky). */
    @Inject(method = "renderEndSky", at = @At("TAIL"))
    private void aurora$endAmbience(CallbackInfo ci) {
        aurora$drawAmbience();
    }

    @Unique
    private static void aurora$drawAmbience() {
        //? if >=26.2 {
        /*// TODO 26.2 : plus de tampons immédiats (bufferSource) ; le ciel d'ambiance est à redessiner via une passe de rendu.
        // En attendant il est coupé : le ciel vanilla s'affiche.
        *///?} else {
        int mode = WorldModules.ambience();
        if (mode <= 0 || mode > gg.aurora.module.WorldModules.AMBIENCES.length - 1 || aurora$skyFailed) return;
        long skyT = gg.aurora.Prof.start();
        var mc = net.minecraft.client.Minecraft.getInstance();
        org.joml.Matrix4fStack mv = com.mojang.blaze3d.systems.RenderSystem.getModelViewStack();
        mv.pushMatrix();
        mv.identity();
        mv.rotate(aurora$rot.set(mc.gameRenderer.getMainCamera().rotation()).conjugate());
        mv.rotateY(WorldModules.skySpin());
        float alpha = WorldModules.ambienceAlpha();
        boolean anim = gg.aurora.Settings.anim();
        // temps en secondes (modulo une heure pour garder la précision des flottants), figé sans animations
        float secs = anim ? (float) ((System.currentTimeMillis() % 3_600_000L) / 1000.0) : 120f;
        try {
            if (mode == 8) {
                RenderType user = gg.aurora.render.SkyFx.userType(mc);
                if (user != null && !gg.aurora.render.SkyFx.drawSphere(mc, true, alpha)) {
                    var bb = aurora$begin(user);
                    gg.aurora.render.SkyFx.sphereTex(bb, 10f, Math.round(255 * alpha));
                    aurora$end(user, bb);
                }
            } else if (gg.aurora.render.SkyFx.useTexture()) {
                // ciel précalculé en texture (cache, ou pack de shaders : dessiné comme un « ciel texturé »)
                if (gg.aurora.render.SkyFx.drawSphere(mc, false, alpha)) return;
                RenderType type = gg.aurora.render.SkyFx.texType();
                var bb = aurora$begin(type);
                gg.aurora.render.SkyFx.sphereTex(bb, 10f, Math.round(255 * alpha));
                aurora$end(type, bb);
            } else {
                RenderType type = gg.aurora.render.SkyFx.type();
                var bb = aurora$begin(type);
                gg.aurora.render.SkyFx.sphere(bb, 10f, secs, mode, Math.round(255 * alpha));
                aurora$end(type, bb);
            }
        } catch (RuntimeException e) {
            // moteur de rendu incompatible (shader refusé) : ciel vanilla plutôt qu'un crash
            aurora$skyFailed = true;
            Aurora.LOGGER.error("Ciel personnalisé désactivé : shader refusé par le moteur de rendu", e);
        } finally {
            mv.popMatrix();
            gg.aurora.Prof.stop(gg.aurora.Prof.SKY, skyT);
        }
        //?}
    }

    @Unique
    private static boolean aurora$skyFailed;

    //? if <26.2 {
    // Tampon à nous : via la source du jeu (enveloppée par ImmediatelyFast), le ciel allouait des centaines de Mo/s sous VulkanMod.
    @Unique
    private static com.mojang.blaze3d.vertex.ByteBufferBuilder aurora$skyBytes;
    @Unique
    private static final org.joml.Quaternionf aurora$rot = new org.joml.Quaternionf();

    @Unique
    private static com.mojang.blaze3d.vertex.BufferBuilder aurora$begin(RenderType type) {
        if (aurora$skyBytes == null) aurora$skyBytes = new com.mojang.blaze3d.vertex.ByteBufferBuilder(type.bufferSize());
        return new com.mojang.blaze3d.vertex.BufferBuilder(aurora$skyBytes, type.mode(), type.format());
    }

    @Unique
    private static void aurora$end(RenderType type, com.mojang.blaze3d.vertex.BufferBuilder bb) {
        var mesh = bb.build();
        if (mesh != null) type.draw(mesh);
    }
    //?}

    @Unique
    private static void aurora$vertex(VertexConsumer vc, float x, float y, float z, float u, float v, int a) {
        vc.addVertex(x, y, z).setColor(255, 255, 255, a).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0).setNormal(0, 1, 0);
    }

    /** Custom Sky : soleil, lune et lueur du lever/coucher masquables. */
    @Inject(method = "renderSun", at = @At("HEAD"), cancellable = true)
    private void aurora$sun(CallbackInfo ci) {
        if (WorldModules.skyHides("sun")) ci.cancel();
    }

    @Inject(method = "renderMoon", at = @At("HEAD"), cancellable = true)
    private void aurora$moon(CallbackInfo ci) {
        if (WorldModules.skyHides("moon")) ci.cancel();
    }

    @Inject(method = "renderSunriseAndSunset", at = @At("HEAD"), cancellable = true)
    private void aurora$sunrise(CallbackInfo ci) {
        if (WorldModules.skyHides("sunrise")) ci.cancel();
    }

    /** Ambiance active : pas de soleil, de lune ni d'étoiles vanilla par-dessus le panorama. */
    @Inject(method = "renderSunMoonAndStars", at = @At("HEAD"), cancellable = true)
    private void aurora$hideCelestial(CallbackInfo ci) {
        //? if <26.2 {
        if (WorldModules.ambience() > 0) ci.cancel();
        //?}
    }

    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void aurora$sky(ClientLevel level, float partialTick, Camera camera, SkyRenderState state, CallbackInfo ci) {
        //? if >=26.3 {
        /*// 26.3+ : couleur du ciel en vecteur (0..1)
        var v = state.skyColor;
        int rgb = WorldModules.skyColor(net.minecraft.util.ARGB.colorFromFloat(1f, v.x(), v.y(), v.z()));
        state.skyColor = new org.joml.Vector3f((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f);
        *///?} else {
        state.skyColor = WorldModules.skyColor(state.skyColor);
        //?}
        if (WorldModules.starsAlways()) state.starBrightness = Math.max(state.starBrightness, 0.8f);
        state.starBrightness = WorldModules.starBrightness(state.starBrightness);
        state.starAngle += WorldModules.skySpin();
        // ciels avec leurs propres étoiles : pas d'étoiles vanilla
        if (WorldModules.ambience() >= 1) state.starBrightness = 0;
    }
}
