package gg.aurora.ui;

import gg.aurora.Settings;

/**
 * Palette de la DA Paranoia Studio (launcher, site) : surfaces noires neutres et plates, un seul accent
 * violet plein pour l'état actif. Le noir laisse le monde flouté derrière le menu lisible ; le violet vient
 * de l'emblème du studio. L'accent reste réglable dans les paramètres.
 */
public final class Theme {
    private Theme() {}

    public record Accent(String name, int color) {}

    public static final Accent[] ACCENTS = {
            new Accent("Paranoia", 0x7B2FDE),
            new Accent("Pink", 0xF27BD1),
            new Accent("Cyan", 0x5FD3F3),
            new Accent("Red", 0xF2545B),
            new Accent("Mint", 0x5EE6A8),
            new Accent("Amber", 0xF5B54A),
            new Accent("White", 0xE8E6F2),
    };

    public static final String NAME = "Paranoia";

    public static final int BG = 0x000000;
    public static final int PANEL = 0x111111;
    public static final int TILE = 0x171717;
    public static final int ROW = 0x1C1C1C;
    public static final int ROW_HOVER = 0x272727;
    public static final int TEXT = 0xFFFFFF;
    public static final int TEXT_DIM = 0xA6A6A6;
    public static final int TEXT_MUTED = 0x8C8C8C;

    public static int accent() {
        int i = Settings.accent;
        return ACCENTS[i >= 0 && i < ACCENTS.length ? i : 0].color();
    }

    /** Texte ou icône posé sur un aplat de cette couleur : noir sur les teintes claires, blanc sinon (contraste AA). */
    public static int on(int rgb) {
        double l = 0.2126 * lin(rgb >> 16 & 255) + 0.7152 * lin(rgb >> 8 & 255) + 0.0722 * lin(rgb & 255);
        return l > 0.179 ? 0x000000 : 0xFFFFFF;
    }

    /** Texte posé sur l'accent. */
    public static int onAccent() {
        return on(accent());
    }

    private static double lin(int c) {
        double v = c / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** Survol des tuiles : gris plus clair, l'accent reste réservé à l'état actif. */
    public static int tileHover() {
        return ROW_HOVER;
    }

    /** Variante claire de l'accent, pour du texte d'accent sur fond noir (le violet plein y est trop sombre). */
    public static int aurora() {
        return Draw.lerpColor(accent(), 0xFFFFFF, 0.45f);
    }
}
