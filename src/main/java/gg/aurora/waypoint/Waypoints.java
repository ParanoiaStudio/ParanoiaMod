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

import java.util.ArrayList;

/**
 * Système de waypoints : un fichier par monde / serveur (config/aurora/waypoints), dossiers,
 * étiquettes projetées à l'écran (taille constante, toujours lisibles), surbrillance du bloc
 * qui épouse sa forme réelle (dalles, portes, échelles…), waypoint de mort automatique.
 */
public final class Waypoints {
    private Waypoints() {}
    private static boolean wasDead;

    public static KeyMapping openKey, addKey, toggleKey, zoneKey, quickKey, clearKey;
    /** Masquage global rapide (touche). */
    public static boolean hidden;

    public static void init(KeyMapping.Category category) {
        openKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoints", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, category));
        addKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_add", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, category));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_toggle", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), category));
        zoneKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_zone", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_U, category));
        quickKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_quick", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, category));
        clearKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurora.waypoint_clear", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), category));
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
        BlockPos pos = mc.player.blockPosition().below();
        HitResult hit = mc.player.pick(64, 0, false);
        if (hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK) pos = bh.getBlockPos();
        return create(mc, pos);
    }

    public static Waypoint create(Minecraft mc, BlockPos pos) {
        Waypoint w = new Waypoint();
        w.x = pos.getX();
        w.y = pos.getY();
        w.z = pos.getZ();
        w.dim = mc.level.dimension().identifier().toString();
        w.preset = Settings.wpDefaultPreset;
        w.style = LabelStyles.get(Settings.wpDefaultStyle) != null ? Settings.wpDefaultStyle : "";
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
            String msg = !hidden ? "Shown" : Settings.wpHideRange > 0 ? "Only within " + Settings.wpHideRange + " blocks" : "Hidden";
            Toasts.push(gg.aurora.ui.Icons.PIN, "Waypoints", msg, false);
        }
        while (clearKey.consumeClick()) if (mc.screen == null) clearPressed();
        quick(mc);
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

    // ===================================================================== touche rapide

    /** Quick key: tap = waypoint on the block under you (sneak: the aimed block), tap it again to remove it; hold and move = clump. */
    static boolean quickDown, quickPainting;
    private static BlockPos quickFirst;
    private static long clearAskedAt;

    /** Quick key pressed while a zone is being reselected block by block: adds / removes the aimed block. */
    private static boolean quickBlocks;

    /** Shift: the aimed block (and, held, a clump of aimed blocks: it replaced the old block-by-block key). */
    static BlockPos quickTarget(Minecraft mc) {
        return shiftDown(mc) || mc.player.isShiftKeyDown() ? target(mc) : mc.player.blockPosition().below();
    }

    private static boolean shiftDown(Minecraft mc) {
        return InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_LEFT_SHIFT) || InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_RIGHT_SHIFT);
    }

    private static void quick(Minecraft mc) {
        while (quickKey.consumeClick()) {
            // state is read from isDown below: clicks are only drained
        }
        if (mc.screen != null || mc.player == null || mc.level == null) {
            // a screen opened mid-press (chat, menu, Enter on the clump): the release must not create anything
            if (quickPainting) ZoneEditor.cancelBlocks();
            quickDown = quickPainting = quickBlocks = false;
            ZoneEditor.paintAdd = null;
            return;
        }
        boolean down = quickKey.isDown();
        if (down && !quickDown) {
            quickDown = true;
            quickPainting = false;
            quickFirst = null;
            if (ZoneEditor.zonePicking) return; // a corner zone is running: its own keys apply
            // a zone being reselected block by block ("Reselect"): add / remove the aimed block, hold to paint
            quickBlocks = ZoneEditor.blockPicking;
            if (quickBlocks) ZoneEditor.blockKeyPressed(mc);
            else quickFirst = quickTarget(mc);
            return;
        }
        if (down) {
            if (quickBlocks) {
                if (ZoneEditor.blockPicking && ZoneEditor.paintAdd != null) ZoneEditor.paint(mc);
                return;
            }
            if (quickFirst == null) return;
            BlockPos t = quickTarget(mc);
            if (!quickPainting && !t.equals(quickFirst) && !ZoneEditor.blockPicking && !ZoneEditor.zonePicking) {
                // the aim moved while held (Shift: aimed blocks, else the blocks under you): paint a clump
                ZoneEditor.cancelBlocks();
                ZoneEditor.blockPicking = true;
                ZoneEditor.PICKED.add(quickFirst.asLong());
                ZoneEditor.lastPaint = quickFirst;
                quickPainting = true;
            }
            if (quickPainting && ZoneEditor.blockPicking && !t.equals(ZoneEditor.lastPaint)) {
                ZoneEditor.lastPaint = t;
                ZoneEditor.addBlock(t.asLong(), false);
            }
            return;
        }
        if (!quickDown) return;
        quickDown = false;
        if (quickBlocks) {
            quickBlocks = false;
            ZoneEditor.paintAdd = null;
            return;
        }
        if (!quickPainting) {
            if (quickFirst != null) quickToggle(mc, quickFirst);
            return;
        }
        quickPainting = false;
        if (!ZoneEditor.blockPicking) return; // cancelled with Esc while painting
        if (ZoneEditor.PICKED.size() <= 1) {
            ZoneEditor.cancelBlocks();
            quickToggle(mc, quickFirst);
            return;
        }
        Waypoint w = create(mc, quickFirst);
        ZoneEditor.setBlocks(w, new ArrayList<>(ZoneEditor.PICKED));
        w.name = "Clump " + (WaypointStore.LIST.size() + 1);
        w.fill = Math.min(w.fill, 0.12f);
        ZoneEditor.cancelBlocks();
        WaypointStore.LIST.add(w);
        WaypointStore.save();
        Toasts.push(gg.aurora.ui.Icons.PIN, "Clump created", w.sizeText(), false);
    }

    private static void quickToggle(Minecraft mc, BlockPos p) {
        String dim = mc.level.dimension().identifier().toString();
        for (Waypoint o : WaypointStore.LIST) {
            if (o.area || o.temp || !o.dim.equals(dim) || o.x != p.getX() || o.y != p.getY() || o.z != p.getZ()) continue;
            if (WaypointStore.locked(o)) {
                Toasts.push(gg.aurora.ui.Icons.LOCK, "Waypoint locked", o.name, false);
                return;
            }
            WaypointStore.LIST.remove(o);
            WaypointStore.pruneGroups();
            WaypointStore.save();
            Toasts.push(gg.aurora.ui.Icons.PIN, "Waypoint removed", o.name, false);
            return;
        }
        Waypoint w = create(mc, p);
        WaypointStore.LIST.add(w);
        WaypointStore.save();
        Toasts.push(gg.aurora.ui.Icons.PIN, "Waypoint added", p.getX() + " " + p.getY() + " " + p.getZ(), false);
    }

    /** Clear key: a second press within 3 s removes every unlocked waypoint. */
    private static void clearPressed() {
        long n = WaypointStore.LIST.stream().filter(w -> !WaypointStore.locked(w)).count();
        if (n == 0) {
            Toasts.push(gg.aurora.ui.Icons.LOCK, "Waypoints", "Nothing to clear: every waypoint is locked", false);
            return;
        }
        if (System.currentTimeMillis() - clearAskedAt > 3000) {
            clearAskedAt = System.currentTimeMillis();
            Toasts.push(gg.aurora.ui.Icons.INFO, "Clear waypoints", "Press again to delete " + n + " unlocked waypoint" + (n == 1 ? "" : "s"), false);
            return;
        }
        clearAskedAt = 0;
        Toasts.push(gg.aurora.ui.Icons.PIN, "Waypoints cleared", WaypointStore.clearUnlocked() + " deleted · locked ones kept", false);
    }

    /** Hide key on: only what is within wpHideRange stays (0 = nothing). */
    static double hideLimit(double max) {
        return hidden ? Math.min(max, Settings.wpHideRange) : max;
    }
}
