package gg.aurora.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.ClientMannequin;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerSkin;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A player model drawn in a GUI box (in a world or from the title screen), with a chosen skin and a frozen pose. Used by {@link ProfileScreen}. */
final class SkinPreview {
    private Poser poser;

    /** Modèle joueur hors du monde, avec le skin voulu et une pose figée. */
    private static final class Poser extends ClientMannequin {
        PlayerSkin skin;

        Poser(net.minecraft.world.level.Level level) {
            super(level, Minecraft.getInstance().playerSkinRenderCache());
        }

        @Override
        public PlayerSkin getSkin() {
            return skin;
        }

        @Override
        public Component belowNameDisplay() {
            return null;
        }

        @Override
        public boolean isPickable() {
            return false;
        }
    }

    private final AvatarRenderState offline = new AvatarRenderState();

    /** Draws {@code skin} in the box, turned by {@code yaw} degrees, in pose {@code pose} (PlayerPages.POSE_NAMES), at time {@code t} in ticks. */
    void draw(GuiGraphics g, PlayerSkin skin, float yaw, int pose, float t, float x0, float y0, float x1, float y1) {
        if (skin == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        EntityRenderState state;
        if (minecraft.level == null) {
            // hors du monde : pas d'entité, on remplit l'état de rendu à la main
            AvatarRenderState s = offline;
            s.entityType = EntityType.PLAYER;
            s.showHat = s.showJacket = s.showLeftPants = s.showRightPants = s.showLeftSleeve = s.showRightSleeve = true;
            s.scale = 1;
            s.ageScale = 1;
            s.boundingBoxWidth = 0.6f;
            s.boundingBoxHeight = 1.8f;
            s.eyeHeight = 1.62f;
            s.isCrouching = false;
            s.isFallFlying = false;
            s.walkAnimationPos = 0;
            //? if >=26.3 {
            /*s.swingAnimation = 0;
            *///?} else {
            s.attackTime = 0;
            //?}
            state = s;
        } else {
            if (poser == null || poser.level() != minecraft.level) {
                poser = new Poser(minecraft.level);
                // le rendu des objets tenus lit l'id de l'entité : un id négatif, hors de ceux du monde
                poser.setId(-4242);
            }
            poser.skin = skin;
            poser.tickCount++;
            poser.avatarState().tick(poser.position(), net.minecraft.world.phys.Vec3.ZERO);
            var renderer = minecraft.getEntityRenderDispatcher().getRenderer(poser);
            state = renderer.createRenderState(poser, 1f);
        }
        state.lightCoords = 15728880;
        if (state.shadowPieces != null) state.shadowPieces.clear();
        state.outlineColor = 0;
        state.nameTag = null;
        state.distanceToCameraSq = 0;
        if (state instanceof AvatarRenderState as) {
            as.bodyRot = 180f + yaw;
            as.yRot = 0;
            as.xRot = 0;
            as.scoreText = null;
            as.ageInTicks = t;
            as.walkAnimationSpeed = 0;
            as.skin = skin;
            as.showCape = false;
            switch (pose) {
                case 1 -> {
                    as.walkAnimationSpeed = 1f;
                    as.walkAnimationPos = t * 0.6f;
                }
                case 2 -> as.isCrouching = true;
                case 3 -> {
                    //? if >=26.3 {
                    /*as.swingAnimation = (t / 8f) % 1f;
                    *///?} else {
                    as.attackArm = HumanoidArm.RIGHT;
                    as.attackTime = (t / 8f) % 1f;
                    //?}
                }
                case 4 -> {
                    as.isFallFlying = true;
                    as.fallFlyingTimeInTicks = 20;
                    as.xRot = -70;
                }
                default -> {
                }
            }
        }
        Quaternionf rot = new Quaternionf().rotateZ((float) Math.PI);
        Quaternionf cam = new Quaternionf().rotateX((float) Math.toRadians(6));
        rot.mul(cam);
        float tall = pose == 2 ? 1.5f : pose == 4 ? 1.2f : 1.85f;
        float scale = (y1 - y0) / (tall * 1.35f);
        Draw.entity3d(g, state, scale, new Vector3f(0, tall / 2f + 0.0625f, 0), rot, cam, Math.round(x0), Math.round(y0), Math.round(x1), Math.round(y1));
    }
}
