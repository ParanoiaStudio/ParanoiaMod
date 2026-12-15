package gg.aurora.module;

import gg.aurora.ui.Icons;
import gg.aurora.ui.Rows;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Shield Fix : le bouclier n'apparaît levé (1re et 3e personne) que lorsqu'il bloque vraiment, après
 * le délai de levée — ce que tu vois correspond à ce que calcule le serveur. Aussi : design de bouclier porté.
 */
public final class ShieldModules {
    private ShieldModules() {}

    public static final Module FIX = Modules.register(new Module("shield_fix", "Shield Fix", Category.PVP, Icons.SHIELD, false))
            .withSettings(() -> List.of(
                    new Rows.Toggle("Real raise", "Shield raised only while it blocks", () -> ShieldModules.FIX.flag("real", true),
                            v -> ShieldModules.FIX.set("real", v)),
                    new Rows.Toggle("Other players too", "Shows when the opponent really blocks", () -> ShieldModules.FIX.flag("others", true),
                            v -> ShieldModules.FIX.set("others", v))));

    /** Wardrobe preview: the shield resolves its raised (blocking) model. */
    public static boolean previewBlocking;

    /** Design du bouclier en cours de rendu (texture), null = vanilla. */
    public static net.minecraft.resources.Identifier renderDesign;

    /** Design exclusif porté par ce joueur (bouclier tenu), ou null. */
    public static net.minecraft.resources.Identifier designFor(LivingEntity e, ItemStack stack) {
        if (stack == null || !stack.has(DataComponents.BLOCKS_ATTACKS) || !(e instanceof Player p)) return null;
        var item = gg.aurora.cosmetic.Cosmetics.worn(p, gg.aurora.cosmetic.Cosmetics.Type.SHIELD);
        if (item != null) return modelTexture(item);
        String code = gg.aurora.cosmetic.Cosmetics.remoteShield(p);
        return code == null ? null : gg.aurora.Media.remoteShield(p.getUUID(), code);
    }

    /** Model texture of a shield design: built-in, or imported by this player (null while it loads). */
    public static net.minecraft.resources.Identifier modelTexture(gg.aurora.cosmetic.Cosmetics.Item item) {
        if (gg.aurora.Shields.isImported(item.id())) return gg.aurora.Shields.model(item.id());
        return net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora", "textures/cosmetic/shield_model_" + item.id() + ".png");
    }

    /** Force le chargement (enregistrement des modules). */
    public static void init() {}

    /** Shield Fix : ce bouclier doit-il être affiché levé ? */
    public static boolean showRaised(LivingEntity e) {
        if (!FIX.enabled || !FIX.flag("real", true)) return true;
        if (!(e instanceof LocalPlayer) && !FIX.flag("others", true)) return true;
        return e.isBlocking();
    }
}
