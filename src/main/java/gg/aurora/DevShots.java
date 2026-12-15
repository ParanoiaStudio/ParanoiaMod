package gg.aurora;

import gg.aurora.ui.AuroraScreen;
import gg.aurora.ui.ParanoiaTitleScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
/**
 * Outil de développement : avec -Daurora.devshot=true, ouvre le menu, parcourt les écrans
 * et enregistre des captures dans screenshots/. Inactif en jeu normal.
 */
final class DevShots {
    private DevShots() {}

    static final boolean ENABLED = Boolean.getBoolean("aurora.devshot");
    /** Variante courte : carte Friends de l'écran titre avec des amis factices, échelles 2 et 4, puis la conversation. */
    static final boolean FRIENDS = Boolean.getBoolean("aurora.devfriends");
    private static final java.util.UUID NOTCH = java.util.UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final java.util.UUID JEB = java.util.UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final java.util.UUID DINNERBONE = java.util.UUID.fromString("61699b2e-d327-4a01-9f1e-0ea8c3f06bc6");
    private static int tick = -1, walkShots;
    private static ParanoiaTitleScreen title;
    private static AuroraScreen screen;

    static void tick(Minecraft mc) {
        if (!ENABLED && !FRIENDS) return;
        if (tick < 0) {
            if (mc.getOverlay() != null || !(mc.screen instanceof ParanoiaTitleScreen t)) return;
            title = t;
            tick = 0;
        }
        tick++;
        if (FRIENDS) {
            friends(mc);
            return;
        }
        if (tick > 42 && walkShots < 2 && title.walkProgress() > (walkShots == 0 ? 0.3f : 0.6f)) {
            shot(mc, walkShots == 0 ? "t_walk1" : "t_walk2");
            walkShots++;
        }
        switch (tick) {
            case 40 -> shot(mc, "t_splash");
            case 42 -> title.debugEnter();
            case 47 -> shot(mc, "t_enter_mid");
            case 110 -> title.debugMouse(0.85f, 0.15f);
            case 130 -> shot(mc, "t_menu");
            case 132 -> title.debugMouse(0.5f, 0.56f);
            case 150 -> shot(mc, "t_menu_hover");
            case 152 -> title.debugHoverPlayer();
            case 170 -> shot(mc, "t_player_hover");
            case 172 -> title.debugClickPlayer();
            case 175 -> shot(mc, "t_player_hop");
            case 199 -> {
                Settings.aura = gg.aurora.cosmetic.Cosmetics.of(gg.aurora.cosmetic.Cosmetics.Type.AURA).get(0).id();
                Settings.pet = "ovni";
                Settings.shieldDesign = "paranoia";
            }
            case 200 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(false); wardrobe(mc, 0, 2); }
            case 222 -> shot(mc, "w_s2_capes");
            case 224 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(false); wardrobe(mc, 3, 2); }
            case 246 -> shot(mc, "w_s2_auras");
            case 248 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(false); wardrobe(mc, 4, 2); }
            case 270 -> shot(mc, "w_s2_head");
            case 272 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(false); wardrobe(mc, 5, 2); }
            case 294 -> shot(mc, "w_s2_back");
            case 296 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(false); wardrobe(mc, 6, 2); }
            case 318 -> shot(mc, "w_s2_pets");
            case 320 -> { Settings.pet = "meduse"; wardrobe(mc, 6, 2); }
            case 342 -> shot(mc, "w_s2_pets_jelly");
            case 344 -> { Settings.pet = "dragon"; wardrobe(mc, 6, 2); }
            case 366 -> shot(mc, "w_s2_pets_dragon");
            case 368 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(false); wardrobe(mc, 7, 2); }
            case 390 -> shot(mc, "w_s2_shields");
            case 392 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(true); }
            case 414 -> shot(mc, "w_s2_rail");
            case 416 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(false); wardrobe(mc, 7, 4); }
            case 438 -> shot(mc, "w_s4_shields");
            case 440 -> { if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugRail(false); wardrobe(mc, 4, 4); }
            case 462 -> shot(mc, "w_s4_head");
            case 464 -> mc.stop();
            default -> {}
        }
    }

    private static void friends(Minecraft mc) {
        long now = System.currentTimeMillis();
        Friends.debugFake(java.util.List.of(
                new Friends.Friend(NOTCH, "_FISHIX_", true, "mcpvp.club", now, null),
                new Friends.Friend(JEB, "Neexik_off", true, "eu.mcpvp.club", now, null),
                new Friends.Friend(DINNERBONE, "Dinnerbone", true, null, now, null),
                new Friends.Friend(java.util.UUID.randomUUID(), "Offline_guy", false, null, now - 3_600_000, null)), JEB, 2);
        switch (tick) {
            case 42 -> {
                title.debugEnter();
                //? if <26.2 {
                org.lwjgl.glfw.GLFW.glfwSetWindowSize(mc.getWindow().handle(), 1920, 1080);
                //?}
            }
            case 60 -> scale(mc, 2);
            case 130 -> title.debugHoverHit("friend_");
            case 150 -> shot(mc, "f_s2_card");
            case 152 -> title.debugMouse(0.5f, 0.05f);
            case 154 -> scale(mc, 4);
            case 180 -> title.debugHoverHit("friend_");
            case 200 -> shot(mc, "f_s4_card");
            case 202 -> title.debugMouse(0.5f, 0.05f);
            case 204 -> scale(mc, 3);
            case 230 -> shot(mc, "f_s3_card");
            case 232 -> title.debugClickHit("friend_");
            case 260 -> shot(mc, "f_s3_chat");
            case 262 -> scale(mc, 2);
            case 290 -> shot(mc, "f_s2_chat");
            case 292 -> scale(mc, 4);
            case 320 -> shot(mc, "f_s4_chat");
            case 322 -> mc.setScreen(new gg.aurora.ui.FriendsScreen(title));
            case 346 -> shot(mc, "f_s4_settings");
            case 348 -> scale(mc, 2);
            case 372 -> shot(mc, "f_s2_settings");
            case 374 -> mc.stop();
            default -> {}
        }
    }

    private static void scale(Minecraft mc, int scale) {
        if (mc.options.guiScale().get() != scale) {
            mc.options.guiScale().set(scale);
            //? if <26.2 {
            mc.resizeDisplay();
            //?}
        }
    }

    private static void wardrobe(Minecraft mc, int category, int scale) {
        if (mc.options.guiScale().get() != scale) {
            mc.options.guiScale().set(scale);
            //? if <26.2 {
            mc.resizeDisplay();
            //?}
        }
        if (mc.screen instanceof gg.aurora.ui.WardrobeScreen w) w.debugCategory(category);
    }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), 1, msg -> {});
    }
}
