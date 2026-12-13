package gg.aurora.waypoint;

import com.mojang.blaze3d.platform.InputConstants;
import gg.aurora.Settings;
import gg.aurora.ui.Toasts;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.lwjgl.glfw.GLFW;

/**
 * Système de waypoints : un fichier par monde / serveur (config/aurora/waypoints), dossiers,
 * étiquettes projetées à l'écran (taille constante, toujours lisibles), surbrillance du bloc
 * qui épouse sa forme réelle (dalles, portes, échelles…), waypoint de mort automatique.
 */
public final class Waypoints {
    private Waypoints() {}
    private static boolean wasDead;

    public static KeyMapping openKey, addKey, toggleKey, zoneKey, blockKey;
    /** Masquage global rapide (touche). */
    public static boolean hidden;

    public static void init(KeyMapping.Category category) {
        openKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoints", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, category));
        addKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_add", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, category));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_toggle", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), category));
        zoneKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_zone", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_U, category));
        blockKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_zone_blocks", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_I, category));
        Pings.init(category);
    }

    /** Bloc visé par la caméra (jusqu'à 160 blocs), ou la position du joueur. */
    public static BlockPos target(Minecraft mc) {
        HitResult hit = mc.player.pick(160, 0, false);
        if (hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK) return bh.getBlockPos();
        return mc.player.blockPosition().below();
    }

    // ===================================================================== création

    private static final int[] PALETTE = {0xFFFFFF, 0xE8473E, 0xFF9A2E, 0xFFD43A, 0x34C759, 0x3AB7F0, 0x6B5CFF, 0xFF5FB0};

    /** Nouveau waypoint pré-rempli : bloc visé (ou position du joueur), réglages par défaut. */
    public static Waypoint create(Minecraft mc) {
        Waypoint w = new Waypoint();
        BlockPos pos = mc.player.blockPosition().below();
        HitResult hit = mc.player.pick(64, 0, false);
        if (hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK) pos = bh.getBlockPos();
        w.x = pos.getX();
        w.y = pos.getY();
        w.z = pos.getZ();
        w.dim = mc.level.dimension().identifier().toString();
        w.preset = Settings.wpDefaultPreset;
        w.fill = Settings.wpFill;
        w.outline = Settings.wpOutline;
        w.walls = Settings.wpThroughWalls;
        w.color = PALETTE[(int) (Math.random() * PALETTE.length)];
        Item item = mc.level.getBlockState(pos).getBlock().asItem();
        w.icon = item == Items.AIR ? "minecraft:grass_block" : BuiltInRegistries.ITEM.getKey(item).toString();
        w.name = "Waypoint " + (WaypointStore.LIST.size() + 1);
        return w;
    }

    public static ItemStack iconStack(Waypoint w) {
        try {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(w.icon));
            return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
        } catch (Exception e) {
            return ItemStack.EMPTY;
        }
    }

    // ===================================================================== tick

    public static void tick(Minecraft mc) {
        Pings.tick(mc);
        String k = WaypointStore.currentKey(mc);
        if (k == null) {
            WaypointStore.flush();
            WaypointStore.key = null;
            return;
        }
        if (!k.equals(WaypointStore.key)) {
            WaypointStore.flush();
            WaypointStore.key = k;
            WaypointStore.load(mc, k);
        }
        if (WaypointStore.dirty && System.currentTimeMillis() - WaypointStore.dirtyAt > 1500) WaypointStore.flush();
        while (openKey.consumeClick()) if (mc.screen == null) mc.setScreen(new WaypointsScreen(null, null));
        while (addKey.consumeClick()) if (mc.screen == null && mc.player != null) mc.setScreen(new WaypointsScreen(null, create(mc)));
        while (zoneKey.consumeClick()) if (mc.screen == null && mc.player != null) ZoneEditor.zoneKeyPressed(mc);
        while (blockKey.consumeClick()) if (mc.screen == null && mc.player != null) ZoneEditor.blockKeyPressed(mc);
        if (ZoneEditor.blockPicking && ZoneEditor.paintAdd != null && blockKey.isDown() && mc.screen == null && mc.player != null) ZoneEditor.paint(mc);
        if (!blockKey.isDown()) ZoneEditor.paintAdd = null;
        // Entrée = même effet que la touche zone, Retour arrière = annule le dernier coin (fronts montants)
        boolean enter = mc.screen == null && (InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_ENTER)
                || InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_KP_ENTER));
        boolean back = mc.screen == null && InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_BACKSPACE);
        if (ZoneEditor.zonePicking && mc.player != null) {
            if (enter && !ZoneEditor.enterWas) ZoneEditor.zoneKeyPressed(mc);
            else if (back && !ZoneEditor.backWas) ZoneEditor.zoneUndo();
        } else if (ZoneEditor.blockPicking && mc.player != null) {
            if (enter && !ZoneEditor.enterWas) ZoneEditor.confirmBlocks(mc);
            else if (back && !ZoneEditor.backWas) ZoneEditor.blocksUndo();
        }
        ZoneEditor.enterWas = enter;
        ZoneEditor.backWas = back;
        if ((ZoneEditor.zonePicking || ZoneEditor.blockPicking) && mc.player != null && mc.player.isShiftKeyDown() && mc.options.keyAttack.isDown()) {
            ZoneEditor.cancelZone();
            ZoneEditor.cancelBlocks();
            Toasts.push(gg.aurora.ui.Icons.PIN, "Zone", "Selection cancelled", false);
        }
        while (toggleKey.consumeClick()) {
            hidden = !hidden;
            Toasts.push(gg.aurora.ui.Icons.PIN, "Waypoints", hidden ? "Hidden" : "Shown", false);
        }
        if (mc.player == null) return;
        boolean dead = mc.player.isDeadOrDying();
        if (dead && !wasDead && Settings.wpEnabled && Settings.wpDeath) {
            WaypointStore.LIST.removeIf(w -> w.temp);
            Waypoint w = new Waypoint();
            BlockPos p = mc.player.blockPosition();
            w.x = p.getX();
            w.y = p.getY();
            w.z = p.getZ();
            w.dim = mc.level.dimension().identifier().toString();
            w.name = "Death";
            w.color = 0xE8473E;
            w.icon = "minecraft:skeleton_skull";
            w.preset = 1;
            w.block = false;
            w.temp = true;
            WaypointStore.LIST.add(w);
            WaypointStore.save();
        }
        wasDead = dead;
        // waypoint de mort atteint : retiré
        if (!dead && mc.level.getGameTime() % 10 == 0) {
            String dim = mc.level.dimension().identifier().toString();
            boolean removed = WaypointStore.LIST.removeIf(w -> w.temp && w.dim.equals(dim)
                    && mc.player.distanceToSqr(w.x + 0.5, w.y + 0.5, w.z + 0.5) < 9);
            if (removed) WaypointStore.save();
        }
    }
}
