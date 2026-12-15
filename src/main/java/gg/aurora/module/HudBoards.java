package gg.aurora.module;

import gg.aurora.ui.Draw;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Rows;
import gg.aurora.ui.Theme;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Scoreboard et barre de boss en widgets du HUD : déplaçables dans l'éditeur, taille réglable. Activés, ils
 * remplacent le rendu vanilla ; désactivés, le jeu dessine les siens comme d'habitude.
 */
public final class HudBoards {
    private HudBoards() {}

    /** Élément vanilla de la barre de boss (capturé au remplacement) et le temps de la dernière image. */
    public static net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement bossBarElement;
    public static DeltaTracker delta;

    private static final String[] STYLES = {"Vanilla", "Paranoia"};
    private static final String[] NUMBER_COLORS = {"Server", "Accent", "Grey", "White"};
    private static final Comparator<PlayerScoreEntry> ORDER = Comparator.comparing(PlayerScoreEntry::value, Comparator.reverseOrder())
            .thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER);

    public static final HudModule SCOREBOARD = Modules.register(new HudModule("custom_scoreboard", "Scoreboard", Category.HUD, Icons.LIST, false, 1f, 0.5f, () -> null) {
        @Override
        public void render(GuiGraphics g, boolean preview) {
            scoreboard(this, g, preview);
        }

        @Override
        public List<Rows.Row> ownSettings() {
            var m = this;
            return List.of(
                    new Rows.Choice("Style", STYLES, () -> (int) m.opt("style", 1), i -> m.set("style", i)),
                    new Rows.Slider("Background opacity", null, 0, 1, 0.05, () -> m.opt("bg", 0.45), v -> m.set("bg", v), HudBoards::pct),
                    new Rows.Toggle("Title", "Objective name at the top", () -> m.flag("title", true), v -> m.set("title", v)),
                    new Rows.Toggle("Score numbers", "The red numbers on the right", () -> m.flag("numbers", true), v -> m.set("numbers", v)),
                    new Rows.Choice("Number color", NUMBER_COLORS, () -> (int) m.opt("num_color", 0), i -> m.set("num_color", i)),
                    new Rows.Toggle("Text shadow", null, () -> m.flag("shadow", false), v -> m.set("shadow", v)),
                    new Rows.Slider("Line spacing", null, 9, 14, 1, () -> m.opt("spacing", 9), v -> m.set("spacing", v), v -> Math.round(v) + " px"),
                    new Rows.Slider("Max lines", null, 1, 15, 1, () -> m.opt("max", 15), v -> m.set("max", v), v -> String.valueOf(Math.round(v))));
        }

        @Override
        public List<Rows.Row> settings() {
            return boardSettings(this);
        }
    });

    public static final HudModule BOSSBAR = Modules.register(new HudModule("custom_bossbar", "Boss Bar", Category.HUD, Icons.SKULL, false, 0.5f, 0.01f, () -> null) {
        @Override
        public void render(GuiGraphics g, boolean preview) {
            bossBar(this, g, preview);
        }

        @Override
        public List<Rows.Row> ownSettings() {
            return List.of();
        }

        @Override
        public List<Rows.Row> settings() {
            return boardSettings(this);
        }
    });

    public static void init() {}

    /** Vanilla scoreboard/boss bar drawn by the game? (Hidden by the Hide modules or replaced by ours.) */
    public static boolean vanillaScoreboard() {
        return !Modules.HIDE_SCOREBOARD.enabled && !SCOREBOARD.enabled;
    }

    public static boolean vanillaBossBar() {
        return !Modules.HIDE_BOSSBAR.enabled && !BOSSBAR.enabled;
    }

    private static List<Rows.Row> boardSettings(HudModule m) {
        List<Rows.Row> rows = new ArrayList<>(m.ownSettings());
        rows.add(new Rows.Slider("Size", null, 0.5, 3, 0.05, () -> m.scale, v -> m.scale = (float) v, HudBoards::pct));
        rows.add(new Rows.Button("Move on screen", "Opens the HUD editor", Icons.MOVE, () -> {
            var mc = Minecraft.getInstance();
            mc.setScreen(new gg.aurora.ui.HudEditScreen(mc.screen));
        }));
        return rows;
    }

    private static String pct(double v) {
        return Math.round(v * 100) + " %";
    }

    private static Objective sidebar(Minecraft mc) {
        Scoreboard sb = mc.level.getScoreboard();
        PlayerTeam team = sb.getPlayersTeam(mc.player.getScoreboardName());
        if (team != null) {
            Object c = team.getColor();
            if (c instanceof java.util.Optional<?> o) c = o.orElse(null);
            if (c instanceof Enum<?> e) {
                try {
                    Objective o = sb.getDisplayObjective(DisplaySlot.valueOf("TEAM_" + e.name()));
                    if (o != null) return o;
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return sb.getDisplayObjective(DisplaySlot.SIDEBAR);
    }

    /** In the HUD editor a widget with nothing to show still draws its sample, so it can be grabbed and moved. */
    private static boolean editing() {
        return Minecraft.getInstance().screen instanceof gg.aurora.ui.HudEditScreen;
    }

    private static void scoreboard(HudModule m, GuiGraphics g, boolean preview) {
        Minecraft mc = Minecraft.getInstance();
        preview |= editing();
        if (Modules.HIDE_SCOREBOARD.enabled && !preview) return;
        Objective obj = mc.level == null || mc.player == null ? null : sidebar(mc);
        int max = (int) Math.round(m.opt("max", 15));
        Component title;
        List<Component[]> rows = new ArrayList<>();
        if (obj != null) {
            Scoreboard sb = mc.level.getScoreboard();
            NumberFormat nf = obj.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
            sb.listPlayerScores(obj).stream().filter(e -> !e.isHidden()).sorted(ORDER).limit(max).forEach(e -> rows.add(new Component[]{
                    PlayerTeam.formatNameForTeam(sb.getPlayersTeam(e.owner()), e.ownerName()), e.formatValue(nf)}));
            title = obj.getDisplayName();
        } else if (preview) {
            title = Component.literal("Paranoia");
            String[][] fake = {{"Kills", "12"}, {"Deaths", "3"}, {"Streak", "5"}, {"Coins", "840"}};
            for (int i = 0; i < Math.min(max, fake.length); i++) {
                rows.add(new Component[]{Component.literal(fake[i][0]),
                        Component.literal(fake[i][1]).withStyle(net.minecraft.ChatFormatting.RED)});
            }
        } else {
            return;
        }

        Font font = mc.font;
        boolean paranoia = m.opt("style", 1) >= 1, showTitle = m.flag("title", true), numbers = m.flag("numbers", true);
        boolean shadow = m.flag("shadow", false), bg = m.showBg;
        int numColor = (int) m.opt("num_color", 0);
        int lh = (int) Math.round(m.opt("spacing", 9));
        int pad = paranoia ? 5 : 1, spacer = font.width(": ");
        int nameW = 0, scoreW = 0;
        for (Component[] r : rows) {
            nameW = Math.max(nameW, font.width(r[0]));
            if (numbers) scoreW = Math.max(scoreW, font.width(r[1]));
        }
        int titleW = showTitle ? font.width(title) : 0;
        int w = Math.max(titleW, nameW + (scoreW > 0 ? spacer + scoreW : 0)) + pad * 2;
        int titleH = showTitle ? lh + (paranoia ? 5 : 1) : 0;
        int h = titleH + rows.size() * lh + (paranoia ? pad : 0);
        if (paranoia && !showTitle) h += pad;
        m.lastW = w;
        m.lastH = h;
        int x0 = m.px(g), y0 = m.py(g);
        float op = (float) m.opt("bg", 0.45);
        if (bg && op > 0) {
            if (paranoia) {
                Draw.rrect(g, x0, y0, w, h, 6, Draw.withAlpha(Theme.PANEL, op));
                Draw.ring(g, x0, y0, w, h, 6, Draw.withAlpha(0xFFFFFF, 0.08f * Math.min(1, op * 2)));
            } else {
                if (showTitle) Draw.rect(g, x0, y0, w, titleH, Draw.withAlpha(0x000000, Math.min(1, op + 0.1f)));
                Draw.rect(g, x0, y0 + titleH, w, h - titleH, Draw.withAlpha(0x000000, op));
            }
        }
        int y = y0 + (paranoia && !showTitle ? pad : 0);
        if (showTitle) {
            int ty = y0 + (paranoia ? 4 : 1);
            g.drawString(font, title, x0 + (w - titleW) / 2, ty, 0xFFFFFFFF, shadow);
            if (paranoia) Draw.rrect(g, x0 + pad, y0 + titleH - 2.5f, w - pad * 2, 1, 0.5f, Draw.withAlpha(Theme.accent(), 0.8f));
            y = y0 + titleH;
        }
        int accent = 0xFF000000 | Theme.aurora();
        for (Component[] r : rows) {
            int ty = y + (lh - 8) / 2;
            g.drawString(font, r[0], x0 + pad, ty, 0xFFFFFFFF, shadow);
            if (numbers) {
                int sx = x0 + w - pad - font.width(r[1]);
                if (numColor == 0) g.drawString(font, r[1], sx, ty, 0xFFFFFFFF, shadow);
                else g.drawString(font, r[1].getString(), sx, ty, numColor == 1 ? accent : numColor == 2 ? 0xFF000000 | Theme.TEXT_DIM : 0xFFFFFFFF, shadow);
            }
            y += lh;
        }
    }

    private static final int BAR_W = 182, PER_BAR = 19;

    private static void bossBar(HudModule m, GuiGraphics g, boolean preview) {
        Minecraft mc = Minecraft.getInstance();
        preview |= editing();
        if (Modules.HIDE_BOSSBAR.enabled && !preview) return;
        int n = ((gg.aurora.mixin.BossHealthOverlayAccessor) mc.gui.getBossOverlay()).aurora$events().size();
        m.lastW = BAR_W;
        m.lastH = Math.max(1, n) * PER_BAR - 2;
        int x0 = m.px(g), y0 = m.py(g);
        if (n == 0 || bossBarElement == null || delta == null) {
            if (!preview) return;
            Component name = Component.literal("Ender Dragon");
            g.drawString(mc.font, name, x0 + (BAR_W - mc.font.width(name)) / 2, y0, 0xFFFFFFFF, true);
            Draw.rect(g, x0, y0 + 9, BAR_W, 5, 0xFF2A0F2E);
            Draw.rect(g, x0, y0 + 9, BAR_W * 0.7f, 5, 0xFFE040FB);
            return;
        }
        g.pose().pushMatrix();
        g.pose().translate(x0 - (g.guiWidth() / 2 - 91), y0 - 3);
        bossBarElement.render(g, delta);
        g.pose().popMatrix();
    }
}
