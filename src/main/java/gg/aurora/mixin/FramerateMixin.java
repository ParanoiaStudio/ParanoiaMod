package gg.aurora.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import gg.aurora.module.ExtraModules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Menu FPS Cap : limite les FPS dans les menus. */
@Mixin(FramerateLimitTracker.class)
public class FramerateMixin {
    private static long aurora$focusedAt = System.currentTimeMillis();

    @Inject(method = "getFramerateLimit", at = @At("RETURN"), cancellable = true)
    private void aurora$menu(CallbackInfoReturnable<Integer> cir) {
        gg.aurora.DevWorld.sweepFrames++;
        if (gg.aurora.SelfTest.ENABLED || gg.aurora.DevWorld.UNCAPPED) {
            cir.setReturnValue(260);
            return;
        }
        int v = ExtraModules.menuFps(cir.getReturnValueI());
        int bg = gg.aurora.module.WorldModules.backgroundFps();
        boolean active = net.minecraft.client.Minecraft.getInstance().isWindowActive();
        long now = System.currentTimeMillis();
        if (active) aurora$focusedAt = now;
        if (bg > 0 && !active && now - aurora$focusedAt > 2000) v = Math.min(v, bg);
        int screen = gg.aurora.module.PerfModules.screenLimit();
        if (screen > 0 && (v >= 260 || screen < v)) v = screen;
        if (v != cir.getReturnValueI()) cir.setReturnValue(v);
    }
}
