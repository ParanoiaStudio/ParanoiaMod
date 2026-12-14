package gg.aurora.ui;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

/**
 * Square icon buttons on both sides of the vanilla button column (Esc menu, vanilla title screen), the way
 * Flashback and Essential do it: vanilla buttons keep their place and their action.
 * <p>
 * Left side: the client (menu, wardrobe, mods, skins). Right side: people and sharing (friends, host, pictures), 3 and 3.
 * The skins button shows the head of the skin I wear instead of an icon.
 * Each button takes the first free slot next to a column row; a slot covered by another mod's widget
 * (Mod Menu, Flashback, Essential...) is skipped, first by moving one step outwards, then to the next row.
 * The real widget is a vanilla Button that draws nothing (click, keyboard focus and narration for free); the look is
 * drawn after the screen with Draw.
 */
public final class SideButtons {
    private SideButtons() {}

    private static final int SIZE = 20, GAP = 4, STEP = SIZE + GAP;

    /** icon null: the button draws my current skin's head. */
    private record Spec(String icon, String label, boolean left, Supplier<Screen> open) {}

    private static final class Side extends Button {
        final Spec spec;
        float hover;

        Side(Spec spec) {
            super(0, 0, SIZE, SIZE, Component.literal(spec.label), b -> {
                Screen next = spec.open.get();
                if (next != null) Minecraft.getInstance().setScreen(next);
            }, DEFAULT_NARRATION);
            this.spec = spec;
        }

        // drawn by render() after the screen, over every other widget
        //? if >=26.2 {
        /*@Override
        protected void extractContents(GuiGraphics g, int mx, int my, float delta) {}
        *///?} else {
        @Override
        protected void renderContents(GuiGraphics g, int mx, int my, float delta) {}
        //?}
    }

    /** both: the vanilla rows already hold « Paranoia Client » and « Mods », so only the other icons are added. */
    public static void pause(Screen screen, boolean both) {
        AbstractWidget ref = find(screen, "menu.returnToGame");
        if (ref == null) return; // F3+Esc: no menu
        List<Spec> specs = new ArrayList<>();
        if (!both) specs.add(new Spec(Icons.GHOST, "Paranoia Client", true, () -> new ClickGuiScreen(screen)));
        specs.add(new Spec(Icons.ARMOR, "Wardrobe", true, () -> new WardrobeScreen(screen)));
        if (!both) specs.add(new Spec(Icons.LAYERS, "Mods", true, () -> new ModsScreen(screen)));
        specs.add(new Spec(null, "Skins", true, () -> new SkinScreen(screen)));
        specs.add(new Spec(Icons.FRIENDS, "Friends", false, () -> new FriendsScreen(screen)));
        if (gg.aurora.Host.canHost()) specs.add(new Spec(Icons.GLOBE, "Host", false, () -> new HostScreen(screen)));
        specs.add(new Spec(Icons.IMAGE, "Pictures", false, () -> new PicturesScreen(screen)));
        attach(screen, specs);
    }

    /** both: Mod Menu's button already became « Mods » in the vanilla rows, no second one on the side. */
    public static void title(TitleScreen screen, boolean both) {
        if (find(screen, "menu.singleplayer") == null) return;
        List<Spec> specs = new ArrayList<>();
        specs.add(new Spec(Icons.GHOST, "Paranoia Client", true, () -> new ClickGuiScreen(screen)));
        specs.add(new Spec(Icons.ARMOR, "Wardrobe", true, () -> new WardrobeScreen(screen)));
        if (!both || !net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("modmenu"))
            specs.add(new Spec(Icons.LAYERS, "Mods", true, () -> new ModsScreen(screen)));
        specs.add(new Spec(null, "Skins", true, () -> new SkinScreen(screen)));
        specs.add(new Spec(Icons.FRIENDS, "Friends", false, () -> new FriendsScreen(screen)));
        if (gg.aurora.Host.available()) specs.add(new Spec(Icons.GLOBE, "Host world", false, () -> {
            gg.aurora.Host.hostNextWorld();
            return new SelectWorldScreen(screen);
        }));
        specs.add(new Spec(Icons.IMAGE, "Pictures", false, () -> new PicturesScreen(screen)));
        attach(screen, specs);
    }

    private static void attach(Screen screen, List<Spec> specs) {
        lookup = null; // the profile may have its textures by now (title screen right after launch)
        List<Side> mine = new ArrayList<>();
        for (Spec s : specs) mine.add(new Side(s));
        List<AbstractWidget> buttons = Screens.getButtons(screen);
        buttons.addAll(mine);
        layout(screen, mine);
        // mods that add their widgets after us (or move vanilla ones) get one more pass on the first tick
        boolean[] done = {false};
        ScreenEvents.beforeTick(screen).register(s -> {
            if (done[0]) return;
            done[0] = true;
            layout(s, mine);
        });
        ScreenEvents.afterRender(screen).register((s, g, mx, my, delta) -> render(g, s, mine, mx, my, delta));
    }

    /** Column = the widest vanilla Button; its rows are the distinct y of the buttons inside it. */
    private static void layout(Screen screen, List<Side> mine) {
        List<AbstractWidget> others = new ArrayList<>();
        for (AbstractWidget w : Screens.getButtons(screen)) if (!(w instanceof Side) && w.visible) others.add(w);
        AbstractWidget col = null;
        for (AbstractWidget w : others) if (w instanceof Button && w.getWidth() >= 150 && (col == null || w.getWidth() > col.getWidth())) col = w;
        for (Side b : mine) b.visible = false;
        if (col == null) return;
        int x0 = col.getX(), x1 = col.getX() + col.getWidth();
        List<Integer> rows = new ArrayList<>();
        others.stream().filter(w -> w instanceof Button && w.getX() >= x0 - 2 && w.getX() + w.getWidth() <= x1 + 2)
                .map(AbstractWidget::getY).sorted(Comparator.naturalOrder()).forEach(y -> {
                    if (rows.isEmpty() || y - rows.get(rows.size() - 1) >= SIZE) rows.add(y);
                });
        List<int[]> taken = new ArrayList<>();
        for (Side b : mine) {
            int[] slot = slot(screen, b.spec.left, x0, x1, rows, others, taken);
            if (slot == null) continue;
            b.setX(slot[0]);
            b.setY(slot[1]);
            b.visible = true;
            taken.add(slot);
        }
    }

    private static int[] slot(Screen screen, boolean left, int x0, int x1, List<Integer> rows, List<AbstractWidget> others, List<int[]> taken) {
        for (int step = 0; step < 3; step++) {
            for (int y : rows) {
                int x = left ? x0 - GAP - SIZE - step * STEP : x1 + GAP + step * STEP;
                if (x < 2 || x + SIZE > screen.width - 2 || y + SIZE > screen.height - 2) continue;
                if (free(x, y, others, taken)) return new int[]{x, y};
            }
        }
        return null;
    }

    private static boolean free(int x, int y, List<AbstractWidget> others, List<int[]> taken) {
        for (AbstractWidget w : others) if (hits(x, y, w.getX(), w.getY(), w.getWidth(), w.getHeight())) return false;
        for (int[] t : taken) if (hits(x, y, t[0], t[1], SIZE, SIZE)) return false;
        return true;
    }

    /** Overlap test with a 1 px margin, so neighbours never touch. */
    private static boolean hits(int x, int y, int ox, int oy, int ow, int oh) {
        return x < ox + ow + 1 && x + SIZE + 1 > ox && y < oy + oh + 1 && y + SIZE + 1 > oy;
    }

    private static long last = System.nanoTime();

    private static void render(GuiGraphics g, Screen screen, List<Side> mine, int mx, int my, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        Side tip = null;
        for (Side b : mine) {
            if (!b.visible) continue;
            boolean on = b.isHovered() || b.isFocused();
            b.hover = Draw.smooth(b.hover, on ? 1 : 0, 18, dt);
            float e = b.hover, x = b.getX(), y = b.getY();
            // the ghost emblem keeps its white body: on hover it gets a lighter tile instead of the white pill
            int bgOn = Icons.GHOST.equals(b.spec.icon) ? 0x3A3A3A : 0xFFFFFF;
            Draw.rrect(g, x, y, SIZE, SIZE, 6, Draw.withAlpha(Draw.lerpColor(Theme.TILE, bgOn, e), 0.92f + 0.08f * e));
            Draw.ring(g, x, y, SIZE, SIZE, 6, Draw.withAlpha(0xFFFFFF, 0.10f * (1 - e)));
            int fg = Draw.lerpColor(Theme.TEXT, 0x000000, e);
            if (b.spec.icon != null) Draw.icon(g, b.spec.icon, x + SIZE / 2f, y + SIZE / 2f, 11, Draw.withAlpha(fg, 1f));
            else {
                PlayerSkin skin = mySkin();
                if (skin != null) PlayerFaceRenderer.draw(g, skin, b.getX() + 3, b.getY() + 3, SIZE - 6);
                else Draw.icon(g, Icons.PERSON, x + SIZE / 2f, y + SIZE / 2f, 11, Draw.withAlpha(fg, 1f));
            }
            if (b.isFocused() && !b.isHovered()) Draw.ring(g, x - 1.5f, y - 1.5f, SIZE + 3, SIZE + 3, 7.5f, Draw.withAlpha(Theme.accent(), 0.9f));
            if (on) tip = b;
        }
        if (tip != null) tooltip(g, screen, tip);
    }

    private static Supplier<PlayerSkin> lookup;

    /** The skin I wear right now, as SkinScreen shows it: in game the player's (Paranoia skin included), else the account's + Settings.skin. */
    private static PlayerSkin mySkin() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) return mc.player.getSkin();
        if (lookup == null) lookup = mc.getSkinManager().createLookup(mc.getGameProfile(), false);
        return gg.aurora.Skins.mine(lookup.get());
    }

    /** Label pill on the outer side of the button; flipped inwards when it does not fit on screen. */
    private static void tooltip(GuiGraphics g, Screen screen, Side b) {
        float tw = Draw.width(b.spec.label, 1f), w = tw + 12, h = 16;
        float y = b.getY() + (SIZE - h) / 2f;
        float out = b.spec.left ? b.getX() - GAP - w : b.getX() + SIZE + GAP;
        float in = b.spec.left ? b.getX() + SIZE + GAP : b.getX() - GAP - w;
        float x = out >= 2 && out + w <= screen.width - 2 ? out : in;
        Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(Theme.PANEL, 0.96f));
        Draw.ring(g, x, y, w, h, h / 2, Draw.withAlpha(0xFFFFFF, 0.12f));
        Draw.text(g, b.spec.label, x + 6, y + h / 2 - 3.5f, 1f, Draw.withAlpha(Theme.TEXT, 1f));
    }

    /** Dev captures: keyboard focus on our i-th side button (shows the focus ring and the label). */
    public static void debugFocus(Screen screen, int i) {
        if (screen == null) return;
        int n = 0;
        for (AbstractWidget w : Screens.getButtons(screen)) if (w instanceof Side && n++ == i) screen.setFocused(w);
    }

    private static AbstractWidget find(Screen screen, String key) {
        for (AbstractWidget w : Screens.getButtons(screen))
            if (w.getMessage().getContents() instanceof TranslatableContents t && key.equals(t.getKey())) return w;
        return null;
    }
}
