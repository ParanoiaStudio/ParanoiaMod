package gg.aurora.ui;

import gg.aurora.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * Sons de l'interface Paranoia, réunis ici pour garder une seule identité sonore (et un seul interrupteur :
 * Settings.sounds). Les alertes de jeu (hitmarker, durabilité, pings) gardent leurs propres sons.
 */
public final class Sfx {
    private Sfx() {}

    /** Clic de bouton. Convention des écrans : pitch > 1 pour avancer / activer, < 1 pour revenir / couper. */
    public static void click(float pitch) {
        // bois de cerisier : clic court et feutré, moins sec que le bouton vanilla
        play(SoundEvents.CHERRY_WOOD_BUTTON_CLICK_ON, 1.35f * pitch, 0.4f);
    }

    /** Entrée dans un menu principal. */
    public static void open() {
        play(SoundEvents.UI_TOAST_IN, 1.15f, 0.8f);
    }

    /** Notification ordinaire : un tintement bref, audible sans couper le jeu. */
    public static void toast() {
        play(SoundEvents.AMETHYST_BLOCK_CHIME, 1.6f, 0.55f);
    }

    /** Notification importante : deux timbres superposés pour se détacher d'une notification ordinaire. */
    public static void alert() {
        play(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.5f, 0.35f);
        play(SoundEvents.AMETHYST_BLOCK_CHIME, 1.2f, 0.6f);
    }

    private static void play(SoundEvent sound, float pitch, float volume) {
        if (!Settings.sounds) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) return;
        mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
    }
}
