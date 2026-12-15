package gg.aurora.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import gg.aurora.module.CombatModules;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Armor pipelines ignore the hurt overlay. While a tinted hit is shown, each armor piece is drawn with the
 * entity pipeline and the body's hurt overlay, so helmet, chestplate, leggings and boots take exactly the body's tint.
 */
@Mixin(EquipmentLayerRenderer.class)
public class ArmorHitTintMixin {
    @Unique private static boolean aurora$tint;

    @Inject(method = D, at = @At("HEAD"), require = 0)
    private void aurora$captureState(CallbackInfo ci, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) Object state) {
        aurora$tint = CombatModules.armorHitTint(state);
    }

    @WrapOperation(method = D, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/rendertype/RenderTypes;armorCutoutNoCull(Lnet/minecraft/resources/Identifier;)Lnet/minecraft/client/renderer/rendertype/RenderType;"), require = 0)
    private RenderType aurora$overlayType(Identifier texture, Operation<RenderType> original) {
        return aurora$tint ? RenderTypes.entityTranslucent(texture) : original.call(texture);
    }

    @ModifyArg(method = D, at = @At(value = "INVOKE", target = SUBMIT), index = 5, require = 0)
    private int aurora$overlay(int overlay) {
        return aurora$tint ? OverlayTexture.pack(OverlayTexture.u(0), OverlayTexture.v(true)) : overlay;
    }

    //? if >=26.3 {
    /*@Unique private static final String SUBMIT = "Lnet/minecraft/client/renderer/OrderedSubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/UvMapping;I)V";
    *///?} else {
    @Unique private static final String SUBMIT = "Lnet/minecraft/client/renderer/OrderedSubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/TextureAtlasSprite;ILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V";
    //?}
    @Unique private static final String D = "renderLayers(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;II)V";
}
