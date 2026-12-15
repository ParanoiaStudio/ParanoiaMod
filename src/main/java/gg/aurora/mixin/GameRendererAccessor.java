package gg.aurora.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Champ de vision réel (effets, zoom) : sert à projeter les waypoints à l'écran. */
@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
    //? if <26.2 {
    @Invoker("getFov")
    float aurora$getFov(Camera camera, float partialTick, boolean useFovSetting);
    //?} else {
    /*
    @org.spongepowered.asm.mixin.Mutable
    @org.spongepowered.asm.mixin.gen.Accessor("mainRenderTarget")
    void aurora$setMainRenderTarget(com.mojang.blaze3d.pipeline.RenderTarget target);
    *///?}

    @org.spongepowered.asm.mixin.gen.Accessor("fogRenderer")
    net.minecraft.client.renderer.fog.FogRenderer aurora$fogRenderer();

    @org.spongepowered.asm.mixin.gen.Accessor("guiRenderer")
    net.minecraft.client.gui.render.GuiRenderer aurora$guiRenderer();
}
