package gg.aurora.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import gg.aurora.module.ShieldModules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Design de bouclier porté, en 3e personne (le tien et ceux des autres). */
@Mixin(ItemInHandLayer.class)
public class ItemInHandLayerMixin {
    @Inject(method = "submitArmWithItem", at = @At("HEAD"))
    private void aurora$tintHead(ArmedEntityRenderState state, ItemStackRenderState item, ItemStack stack, HumanoidArm arm, PoseStack pose,
                                 SubmitNodeCollector collector, int light, CallbackInfo ci) {
        ShieldModules.renderDesign = null;
        var level = Minecraft.getInstance().level;
        if (state instanceof AvatarRenderState av && av.id == gg.aurora.cosmetic.CosmeticsLayer.WARDROBE_ID) {
            var sel = gg.aurora.cosmetic.Cosmetics.Type.SHIELD;
            var it = gg.aurora.cosmetic.Cosmetics.shown(sel) ? gg.aurora.cosmetic.Cosmetics.find(sel, gg.aurora.cosmetic.Cosmetics.selected(sel)) : null;
            if (it != null && stack != null && stack.has(net.minecraft.core.component.DataComponents.BLOCKS_ATTACKS))
                ShieldModules.renderDesign = ShieldModules.modelTexture(it);
        } else if (state instanceof AvatarRenderState av && level != null && level.getEntity(av.id) instanceof LivingEntity le) {
            ShieldModules.renderDesign = ShieldModules.designFor(le, stack);
        }
    }

    @Inject(method = "submitArmWithItem", at = @At("TAIL"))
    private void aurora$tintTail(ArmedEntityRenderState state, ItemStackRenderState item, ItemStack stack, HumanoidArm arm, PoseStack pose,
                                 SubmitNodeCollector collector, int light, CallbackInfo ci) {
        ShieldModules.renderDesign = null;
    }
}
