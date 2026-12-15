package gg.aurora.mixin;

import gg.aurora.module.WorldModules;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Options;
import net.minecraft.client.renderer.CloudRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Custom Sky : nuages (affichage, couleur, opacité). */
public final class SkyExtrasMixins {
    private SkyExtrasMixins() {}

    @Mixin(CloudRenderer.class)
    public static class Clouds {
        //? if >=26.3 {
        /*@ModifyVariable(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
        *///?} else {
        @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, ordinal = 0)
        //?}
        private int aurora$cloudColor(int color) {
            return WorldModules.cloudColor(color);
        }
    }

    @Mixin(Options.class)
    public static class CloudOption {
        //? if >=26.2 {
        /*@Inject(method = "getCloudStatus", at = @At("RETURN"), cancellable = true)
        *///?} else {
        @Inject(method = "getCloudsType", at = @At("RETURN"), cancellable = true)
        //?}
        private void aurora$clouds(CallbackInfoReturnable<CloudStatus> cir) {
            if (WorldModules.skyHides("clouds")) cir.setReturnValue(CloudStatus.OFF);
        }
    }
}
