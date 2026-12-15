package gg.aurora.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import gg.aurora.ItemPacks;
import net.minecraft.client.renderer.entity.EndCrystalRenderer;
import net.minecraft.client.renderer.entity.state.EndCrystalRenderState;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Texture picker: each card's 3D crystal is drawn with that card's pack texture instead of the loaded one. */
@Mixin(EndCrystalRenderer.class)
public class CrystalPreviewMixin {
    //? if >=26.2 {
    /*@ModifyExpressionValue(method = "submit(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", require = 0, at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/renderer/entity/EndCrystalRenderer;END_CRYSTAL_LOCATION:Lnet/minecraft/resources/Identifier;"))
    private Identifier aurora$previewTexture(Identifier original, @Local(argsOnly = true) EndCrystalRenderState state) {
        Identifier tex = ItemPacks.CRYSTAL_PREVIEW.get(state);
        return tex != null ? tex : original;
    }
    *///?} else {
    @ModifyExpressionValue(method = "submit(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/CameraRenderState;)V", require = 0, at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/renderer/entity/EndCrystalRenderer;RENDER_TYPE:Lnet/minecraft/client/renderer/rendertype/RenderType;"))
    private net.minecraft.client.renderer.rendertype.RenderType aurora$previewTexture(net.minecraft.client.renderer.rendertype.RenderType original,
            @Local(argsOnly = true) EndCrystalRenderState state) {
        Identifier tex = ItemPacks.CRYSTAL_PREVIEW.get(state);
        return tex != null ? net.minecraft.client.renderer.rendertype.RenderTypes.entityCutoutNoCull(tex) : original;
    }
    //?}
}
