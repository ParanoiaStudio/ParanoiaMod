package gg.aurora.waypoint;

import gg.aurora.Config;
import gg.aurora.Settings;
import gg.aurora.ui.Draw;
import gg.aurora.ui.Icons;
import gg.aurora.ui.RowPanel;
import gg.aurora.ui.Rows;
import gg.aurora.ui.SubScreen;
import gg.aurora.ui.Theme;
import gg.aurora.ui.WaypointRows;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Label styles: the player's own presets (parts, sizes, colors, rules), with a live preview. */
public class LabelStyleScreen extends SubScreen {
    private final RowPanel panel;
    private LabelStyles.Style current;
    private final Waypoint sample = new Waypoint();

    public LabelStyleScreen(Screen parent) {
        super(parent, "Label styles");
        panel = new RowPanel(() -> dt, new RowPanel.Callbacks() {
            public void pointer() {
                pointer = true;
            }

            public void sound(float pitch) {
                click(pitch);
            }

            public void changed() {
                LabelStyles.save();
                Config.save();
            }
        });
        sample.name = "Base";
        sample.color = 0x4DA3FF;
        sample.icon = "minecraft:red_bed";
        sample.iconType = 1;
        List<LabelStyles.Style> all = LabelStyles.all();
        show(all.isEmpty() ? null : all.get(0));
    }

    private void show(LabelStyles.Style s) {
        current = s;
        List<Rows.Row> rows = new ArrayList<>();
        if (s != null) {
            rows.add(new Rows.TextField("Name", "Style name", 24, () -> s.name, v -> s.name = v));
            rows.add(new Rows.Choice("Layout", LabelStyles.LAYOUTS, () -> s.layout, i -> s.layout = i));
            rows.add(new Rows.Toggle("Background", null, () -> s.background, v -> s.background = v));
            rows.add(new Rows.Slider("Background opacity", null, 0.1, 1, 0.05, () -> s.bgOpacity, v -> s.bgOpacity = (float) v,
                    v -> Math.round(v * 100) + " %"));
            rows.add(new Rows.Slider("Padding", null, 0, 8, 1, () -> s.padding, v -> s.padding = (int) Math.round(v), v -> Math.round(v) + " px"));
            rows.add(new Rows.Toggle("Highlight the block", "Off: the label alone, like a base marker", () -> s.block, v -> s.block = v));
            part(rows, "Icon", Icons.PIN, s.icon, false);
            part(rows, "Name", Icons.PENCIL, s.title, true);
            part(rows, "Distance", Icons.RULER, s.distance, true);
            rows.add(new WaypointRows.Header("This style", Icons.LAYERS));
            rows.add(new Rows.Button(Settings.wpDefaultStyle.equals(s.id) ? "Default for new waypoints" : "Use for new waypoints",
                    "Waypoints you create next get this style", Icons.CHECK, () -> {
                Settings.wpDefaultStyle = s.id;
                Config.save();
                show(s);
            }));
            rows.add(new Rows.Button("Duplicate", null, Icons.COPY, () -> {
                LabelStyles.Style c = s.copy();
                c.name = s.name + " (copy)";
                LabelStyles.all().add(LabelStyles.all().indexOf(s) + 1, c);
                LabelStyles.save();
                show(c);
            }));
            rows.add(new Rows.Button("Delete", "Its waypoints go back to the built-in style they had", Icons.TRASH, () -> {
                int i = LabelStyles.all().indexOf(s);
                LabelStyles.all().remove(s);
                if (Settings.wpDefaultStyle.equals(s.id)) Settings.wpDefaultStyle = "";
                LabelStyles.save();
                Config.save();
                List<LabelStyles.Style> all = LabelStyles.all();
                show(all.isEmpty() ? null : all.get(Math.max(0, Math.min(all.size() - 1, i))));
            }));
        }
        panel.setRows(rows);
    }

    private static void part(List<Rows.Row> rows, String title, String icon, LabelStyles.Part p, boolean text) {
        rows.add(new WaypointRows.Header(title, icon));
        rows.add(new Rows.Choice("Show", LabelStyles.SHOW, () -> p.show, i -> p.show = i));
        rows.add(new Rows.Toggle("Hide within 10 blocks", null, () -> p.hideNear, v -> p.hideNear = v));
        rows.add(new Rows.Slider("Size", null, 0.5, 2, 0.1, () -> p.scale, v -> p.scale = (float) v, v -> String.format(Locale.ROOT, "%.1fx", v)));
        rows.add(new Rows.Choice("Color", LabelStyles.COLORS, () -> p.colorMode, i -> p.colorMode = i));
        rows.add(new Rows.ColorRow("Custom color", () -> p.color, v -> p.color = v & 0xFFFFFF));
        if (text) rows.add(new Rows.Toggle("Text shadow", null, () -> p.shadow, v -> p.shadow = v));
    }

    @Override
    protected float maxW() {
        return 580;
    }

    @Override
    protected float maxH() {
        return 330;
    }

    private static final float SIDE_W = 120, ROW_H = 18;

    @Override
    protected void renderPage(GuiGraphics g, int mx, int my, float a) {
        Draw.text(g, "Label styles", wx + 8 + Draw.width("Back", 1f) + 36, wy + 11, 1.05f, Draw.withAlpha(Theme.TEXT, a));
        Draw.rrect(g, wx + 8, wy + 28, ww - 16, 0.6f, 0.3f, Draw.withAlpha(0xFFFFFF, 0.07f * a));
        // left: the styles, in the order they show in the style menu
        float sx = wx + 10, sy = wy + 36;
        List<LabelStyles.Style> all = LabelStyles.all();
        for (int i = 0; i < all.size(); i++) {
            LabelStyles.Style s = all.get(i);
            float y = sy + i * (ROW_H + 2);
            boolean on = s == current, hv = inside(mx, my, sx, y, SIDE_W, ROW_H);
            pointer |= hv && !on;
            if (on || hv) Draw.rrect(g, sx, y, SIDE_W, ROW_H, 3, Draw.withAlpha(on ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
            String n = s.name.isEmpty() ? "Untitled" : s.name;
            while (n.length() > 1 && Draw.width(n, 0.85f) > SIDE_W - (on ? 30 : 12)) n = n.substring(0, n.length() - 2) + "…";
            Draw.text(g, n, sx + 6, y + 5, 0.85f, Draw.withAlpha(on ? Theme.TEXT : Theme.TEXT_DIM, a));
            if (on) { // reorder: up / down
                Draw.icon(g, Icons.CARET_DOWN, sx + SIDE_W - 9, y + ROW_H / 2, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
                g.pose().pushMatrix();
                g.pose().translate(sx + SIDE_W - 20, y + ROW_H / 2);
                g.pose().rotate((float) Math.PI);
                Draw.icon(g, Icons.CARET_DOWN, 0, 0, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
                g.pose().popMatrix();
            }
        }
        float ny = sy + all.size() * (ROW_H + 2);
        boolean nhv = inside(mx, my, sx, ny, SIDE_W, ROW_H);
        pointer |= nhv;
        Draw.rrect(g, sx, ny, SIDE_W, ROW_H, 3, Draw.withAlpha(nhv ? Theme.ROW_HOVER : Theme.ROW, 0.6f * a));
        Draw.text(g, "+ New style", sx + 6, ny + 5, 0.85f, Draw.withAlpha(Theme.TEXT, a));

        float cx = sx + SIDE_W + 10, cw = wx + ww - 10 - cx;
        if (current == null) {
            float cy = wy + wh / 2 - 20;
            Draw.centered(g, "No style of your own yet", cx + cw / 2, cy, 1f, Draw.withAlpha(Theme.TEXT, a));
            Draw.centered(g, "« + New style »: pick what the label shows, its size, colors and when it appears",
                    cx + cw / 2, cy + 13, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            return;
        }
        // live preview: up close, aimed at, not aimed at
        float ph = 84, py = wy + 36;
        Draw.rrect(g, cx, py, cw, ph, 6, Draw.withAlpha(0x2A3340, 0.95f * a));
        Draw.rrect(g, cx, py + ph * 0.74f, cw, ph * 0.26f, 6, Draw.withAlpha(0x3B4A33, 0.9f * a));
        sample.style = current.id;
        String[] what = {"6 m, aimed at", "40 m, aimed at", "40 m, not aimed at"};
        double[] dist = {6, 40, 40};
        g.enableScissor((int) cx, (int) py, (int) (cx + cw), (int) (py + ph));
        for (int i = 0; i < 3; i++) {
            float x = cx + cw * (1 + 2 * i) / 6f;
            WaypointHud.drawAt(g, font, sample, x, py + ph * 0.7f, dist[i], i < 2, a);
            Draw.centered(g, what[i], x, py + ph - 13, 0.7f, Draw.withAlpha(0xFFFFFF, 0.9f * a));
        }
        g.disableScissor();
        panel.render(g, cx - 6, py + ph + 4, cw + 12, wy + wh - 8 - (py + ph + 4), mx, my, a);
    }

    @Override
    protected boolean clickPage(double mx, double my) {
        float sx = wx + 10, sy = wy + 36;
        List<LabelStyles.Style> all = LabelStyles.all();
        for (int i = 0; i < all.size(); i++) {
            float y = sy + i * (ROW_H + 2);
            if (!inside(mx, my, sx, y, SIDE_W, ROW_H)) continue;
            LabelStyles.Style s = all.get(i);
            if (s == current && mx >= sx + SIDE_W - 26) { // reorder arrows of the selected row
                int to = mx < sx + SIDE_W - 14 ? i - 1 : i + 1;
                if (to >= 0 && to < all.size()) {
                    all.remove(i);
                    all.add(to, s);
                    LabelStyles.save();
                }
            } else show(s);
            click(1.05f);
            return true;
        }
        if (inside(mx, my, sx, sy + all.size() * (ROW_H + 2), SIDE_W, ROW_H)) {
            LabelStyles.Style s = new LabelStyles.Style();
            s.name = "Style " + (all.size() + 1);
            all.add(s);
            LabelStyles.save();
            show(s);
            click(1.1f);
            return true;
        }
        return panel.click(mx, my);
    }

    @Override
    protected boolean onDragged(MouseButtonEvent event, double dx, double dy) {
        return panel.drag(event.x(), event.y()) || super.onDragged(event, dx, dy);
    }

    @Override
    protected boolean onReleased(MouseButtonEvent event) {
        panel.release();
        return super.onReleased(event);
    }

    @Override
    protected boolean onScrolled(double mx, double my, double sx, double sy) {
        panel.scroll(mx, my, sy);
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (event.isAllowedChatCharacter() && panel.charTyped(event.codepointAsString())) return true;
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (panel.focused() != null && panel.keyPressed(event.key(), event.modifiers())) return true;
        return super.keyPressed(event);
    }
}
