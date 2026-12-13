package gg.aurora.ui;

import gg.aurora.Capes;
import gg.aurora.cosmetic.Cosmetics;
import gg.aurora.Settings;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.EntityType;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.minecraft.client.Minecraft;

/** 3D preview of {@link WardrobeScreen}: the player in a world, or the account skin with the picked cape outside one. */
final class WardrobeModel {
    private final WardrobeScreen screen;

    WardrobeModel(WardrobeScreen screen) {
        this.screen = screen;
    }

    final AvatarRenderState avatar = new AvatarRenderState();
    java.util.function.Supplier<net.minecraft.world.entity.player.PlayerSkin> skin;

    net.minecraft.world.entity.player.PlayerSkin capeBase, capeSkin;
    Capes.Cape capeFor;

    /** The account skin wearing the cape picked here (in game the player mixin does screen). */
    net.minecraft.world.entity.player.PlayerSkin withCape(net.minecraft.world.entity.player.PlayerSkin s) {
        Capes.Cape c = Capes.selected();
        if (!Settings.showCapes || s == null || c == null || !c.ready()) return s;
        if (s != capeBase || c != capeFor) {
            capeBase = s;
            capeFor = c;
            capeSkin = new net.minecraft.world.entity.player.PlayerSkin(s.body(), c.asset(), s.elytra(), s.model(), s.secure());
        }
        return capeSkin;
    }

    /** Elytra folded on the back, as when standing (the render state leaves them at 0: spread flat). */
    static void foldElytra(net.minecraft.client.renderer.entity.state.HumanoidRenderState s) {
        s.elytraRotX = 0.2617994f;
        s.elytraRotY = 0;
        s.elytraRotZ = -0.2617994f;
    }

    /** Hors partie : le personnage du compte (skin du profil), même cadrage que le joueur en jeu. */
    void renderAvatar(GuiGraphics g, int x0, int y0, int x1, int y1, float scale, float yawDeg, float pitchDeg) {
        var gp = Minecraft.getInstance().getGameProfile();
        if (skin == null) skin = Minecraft.getInstance().getSkinManager().createLookup(gp, false);
        AvatarRenderState s = avatar;
        s.skin = withCape(gg.aurora.Skins.mine(skin.get()));
        // Cape / Elytra toggle, as on the in-game player
        s.chestEquipment = screen.category == 0 && Settings.elytraCape
                ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ELYTRA) : net.minecraft.world.item.ItemStack.EMPTY;
        foldElytra(s);
        s.entityType = EntityType.PLAYER;
        s.id = gg.aurora.cosmetic.CosmeticsLayer.WARDROBE_ID;
        holdShield(s, true);
        s.showHat = s.showJacket = s.showLeftPants = s.showRightPants = s.showLeftSleeve = s.showRightSleeve = true;
        s.showCape = true;
        s.capeFlap = 0.15f;
        s.capeLean = 4f;
        s.ageInTicks = screen.time() * 20;
        s.scale = 1;
        s.ageScale = 1;
        s.boundingBoxWidth = 0.6f;
        s.boundingBoxHeight = 1.8f;
        s.eyeHeight = 1.62f;
        s.lightCoords = 15728880;
        s.outlineColor = 0;
        s.nameTag = null;
        s.bodyRot = 180f + yawDeg;
        s.yRot = 0;
        s.xRot = 0;
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf cam = new Quaternionf().rotateX((float) Math.toRadians(pitchDeg));
        rot.mul(cam);
        Draw.entity3d(g, s, scale, new Vector3f(0, 0.9f + 0.0625f, 0), rot, cam, x0, y0, x1, y1);
    }

    /** Shields page: a shield in the off hand, raised to block. Elsewhere the hands stay as they are. */
    void holdShield(net.minecraft.client.renderer.entity.state.HumanoidRenderState s, boolean clear) {
        boolean on = screen.category == 7 && screen.tab == 0 && WardrobeScreen.shownItem(Cosmetics.Type.SHIELD) != null;
        if (!on && !clear) return;
        var stack = on ? new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD) : net.minecraft.world.item.ItemStack.EMPTY;
        s.mainArm = net.minecraft.world.entity.HumanoidArm.RIGHT;
        s.leftHandItemStack = stack;
        // raised as when right-clicking: the item model takes its blocking variant
        gg.aurora.module.ShieldModules.previewBlocking = on;
        try {
            Minecraft.getInstance().getItemModelResolver().updateForTopItem(s.leftHandItemState, stack,
                    net.minecraft.world.item.ItemDisplayContext.THIRD_PERSON_LEFT_HAND, Minecraft.getInstance().level, null, 0);
        } finally {
            gg.aurora.module.ShieldModules.previewBlocking = false;
        }
        s.ticksUsingItem = on ? 20 : 0;
        s.leftArmPose = on ? net.minecraft.client.model.HumanoidModel.ArmPose.BLOCK : net.minecraft.client.model.HumanoidModel.ArmPose.EMPTY;
        s.isUsingItem = on;
        s.useItemHand = net.minecraft.world.InteractionHand.OFF_HAND;
    }

    /** Mini skin pet beside the player, feet on the same floor line. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    void renderMini(GuiGraphics g, gg.aurora.cosmetic.MiniSkinPet.Mini mini, float cx, float feetY, float scale) {
        EntityRenderer renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(mini.entity());
        EntityRenderState state = renderer.createRenderState(mini.entity(), 1f);
        state.lightCoords = 15728880;
        state.shadowPieces.clear();
        state.outlineColor = 0;
        state.nameTag = null;
        state.distanceToCameraSq = 0;
        float tall = 1.8f;
        if (state instanceof AvatarRenderState as) {
            as.bodyRot = 180f + screen.yaw.value;
            as.yRot = 0;
            as.xRot = 0;
            as.scoreText = null;
            as.ageInTicks = screen.time() * 20;
            as.walkAnimationSpeed = 0;
            tall = (1.8f + 0.5f * ((float) Settings.miniHead - 1)) * as.scale;
        }
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf cam = new Quaternionf().rotateX((float) Math.toRadians(screen.pitch.value));
        rot.mul(cam);
        float t = tall / 2f + 0.0625f, mid = feetY - t * 0.966f * scale, hh = (t + 0.6f) * scale, hw = 0.7f * scale;
        Draw.entity3d(g, state, scale, new Vector3f(0, t, 0), rot, cam, cx - hw, mid - hh, cx + hw, mid + hh);
    }

    /** Joueur en 3D avec rotation libre (même principe que l'inventaire, sans suivre la souris). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    void renderPlayer(GuiGraphics g, LocalPlayer player, int x0, int y0, int x1, int y1, float scale, float yawDeg, float pitchDeg) {
        EntityRenderer renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(player);
        EntityRenderState state = renderer.createRenderState(player, 1f);
        state.lightCoords = 15728880;
        state.shadowPieces.clear();
        state.outlineColor = 0;
        if (screen.category == 0 && Settings.elytraCape && state instanceof net.minecraft.client.renderer.entity.state.HumanoidRenderState hs) {
            hs.chestEquipment = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ELYTRA);
            foldElytra(hs);
        }
        if (state instanceof AvatarRenderState as) {
            // cosmetics drawn from the wardrobe's picks, aura and pet included
            as.id = gg.aurora.cosmetic.CosmeticsLayer.WARDROBE_ID;
            as.nameTag = null;
            holdShield(as, false);
        }
        if (state instanceof LivingEntityRenderState ls) {
            ls.bodyRot = 180f + yawDeg;
            ls.yRot = 0;
            ls.xRot = 0;
            ls.boundingBoxWidth /= ls.scale;
            ls.boundingBoxHeight /= ls.scale;
            ls.scale = 1f;
        }
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf cam = new Quaternionf().rotateX((float) Math.toRadians(pitchDeg));
        rot.mul(cam);
        Vector3f translation = new Vector3f(0, state.boundingBoxHeight / 2f + 0.0625f, 0);
        Draw.entity3d(g, state, scale, translation, rot, cam, x0, y0, x1, y1);
    }
}
