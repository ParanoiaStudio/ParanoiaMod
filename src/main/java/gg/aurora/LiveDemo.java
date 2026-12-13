package gg.aurora;

import gg.aurora.module.Module;
import gg.aurora.ui.ClickGuiScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Set;

/**
 * Live preview: a demo item in the first-person hand when the player's own one shows nothing of the module
 * (empty hand, or no enchantment glint for Custom Glint). Display only: the real inventory is never touched.
 */
public final class LiveDemo {
    private LiveDemo() {}

    /** Modules seen on the held item. */
    private static final Set<String> HAND = Set.of("hand_pose", "hand_aura", "old_animations", "swing_animation", "custom_glint");
    private static ItemStack sword, shiny;

    /** Module shown in live preview right now, or null. */
    private static Module shown() {
        return Minecraft.getInstance().screen instanceof ClickGuiScreen s ? s.liveModule() : null;
    }

    /** What the first-person main hand should show instead of real, or real itself. */
    public static ItemStack hand(ItemStack real) {
        Module m = shown();
        if (m == null || !HAND.contains(m.id)) return real;
        if (m.id.equals("custom_glint")) {
            if (real.hasFoil()) return real;
            if (shiny == null) {
                shiny = new ItemStack(Items.DIAMOND_SWORD);
                shiny.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            }
            return shiny;
        }
        if (!real.isEmpty()) return real;
        if (sword == null) sword = new ItemStack(Items.DIAMOND_SWORD);
        return sword;
    }

    /** Label of the button that plays the module's animation, or null when it has none. */
    public static String playLabel(Module m) {
        return switch (m.id) {
            case "totem_anim" -> "Play the totem animation";
            case "swing_animation", "old_animations" -> "Play a swing";
            default -> null;
        };
    }

    public static String playHint(Module m) {
        return m.id.equals("totem_anim") ? "On your screen only" : "Like a click in the air";
    }

    /** Totem: on this screen only. Swing: an ordinary arm swing, seen by the server like a click in the air. */
    public static void play(Module m) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (m.id.equals("totem_anim")) mc.gameRenderer.displayItemActivation(new ItemStack(Items.TOTEM_OF_UNDYING));
        else mc.player.swing(InteractionHand.MAIN_HAND);
    }
}
