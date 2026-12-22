package gg.aurora.mixin;

import com.mojang.blaze3d.textures.FilterMode;
import gg.aurora.render.SmoothFonts;
import net.minecraft.client.gui.font.FontTexture;
import net.minecraft.client.gui.font.GlyphRenderTypes;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.render.state.GlyphRenderState;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Supplier;

/**
 * Le jeu échantillonne tous les glyphes en NEAREST : parfait pour la police pixel, mais Inter et Space Grotesk
 * (atlas suréchantillonné, affiché à une autre taille) en ressortent crénelées. Seuls les atlas de nos polices
 * passent en LINEAR ; la police vanilla reste nette au pixel.
 */
public final class SmoothFontMixins {
    private SmoothFontMixins() {}

    //? if >=26.3 {
    /*static final String CLAMP = "Lcom/mojang/blaze3d/systems/SamplerCache;getClampToEdge(Lcom/mojang/renderpearl/api/textures/FilterMode;)Lcom/mojang/renderpearl/api/textures/GpuSampler;";
    *///?} else {
    static final String CLAMP = "Lcom/mojang/blaze3d/systems/SamplerCache;getClampToEdge(Lcom/mojang/blaze3d/textures/FilterMode;)Lcom/mojang/blaze3d/textures/GpuSampler;";
    //?}

    @Mixin(FontTexture.class)
    public abstract static class Atlas {
        @Inject(method = "<init>(Ljava/util/function/Supplier;Lnet/minecraft/client/gui/font/GlyphRenderTypes;Z)V", at = @At("TAIL"), require = 0)
        private void aurora$mark(Supplier<String> name, GlyphRenderTypes types, boolean colored, CallbackInfo ci) {
            String n = name.get();
            if (n.startsWith("aurora:ui") || n.startsWith("aurora:title") || n.startsWith("aurora:gothic"))
                SmoothFonts.VIEWS.add(((AbstractTexture) (Object) this).getTextureView());
        }
    }

    @Mixin(GlyphRenderState.class)
    public abstract static class Glyph {
        @Shadow public abstract TextRenderable renderable();

        @ModifyArg(method = "textureSetup()Lnet/minecraft/client/gui/render/TextureSetup;",
                at = @At(value = "INVOKE", target = CLAMP), require = 0)
        private FilterMode aurora$smooth(FilterMode mode) {
            return SmoothFonts.VIEWS.contains(renderable().textureView()) ? FilterMode.LINEAR : mode;
        }
    }
}
