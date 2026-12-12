package gg.aurora.waypoint;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import gg.aurora.Settings;
import gg.aurora.ui.Draw;
import gg.aurora.ui.Icons;
import gg.aurora.ui.ItemPickerScreen;
import gg.aurora.ui.Spring;
import gg.aurora.ui.Theme;
import gg.aurora.ui.WaypointRows;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;

/**
 * Waypoints menu. Left: search, dimension filter, folders and waypoints (drag a waypoint onto a folder
 * to move it). Right: a single editor card where every setting has a fixed place, nothing to scroll:
 * name and preview on top, position and folder on the left, style, color and icon on the right,
 * display toggles below, actions at the bottom.
 */
public class WaypointsScreen extends Screen {
    private static final String[] DIMS = {"All", "World", "Nether", "End"};
    private static final String[] DIM_IDS = {"", "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"};
    private static final float ROW_H = 22, FOLDER_H = 18;
    /** List line for the waypoints outside any folder (also a drop target). */
    private static final Object NO_FOLDER = new Object();

    private final Screen parent;
    /** Waypoint being created (not in the list yet), or null. */
    private Waypoint creating;
    private Object selected;
    private final Spring open = new Spring(0, 160, 0.85f);
    private long last = System.nanoTime();
    private float dt;
    private boolean pointer;
    private String search = "";
    private boolean searchFocus;
    private int dimFilter;
    private float scroll, scrollTarget;
    /** Delete confirmation pending (2nd click). */
    private long confirmDeleteUntil, confirmMergeUntil;
    // drag & drop of a waypoint onto a folder
    private Waypoint drag;
    private double dragX, dragY;
    private boolean dragging;

    // ---- editor: inline text fields
    private record Field(String key, Supplier<String> get, Consumer<String> set, int max, boolean numeric) {}

    private Field focus;
    private String buf = "";
    /** Fields drawn this frame, in Tab order. */
    private final List<Field> fieldOrder = new ArrayList<>();
    // ---- editor: slider being dragged
    private DoubleConsumer slide;
    private float slideX, slideW;
    // ---- editor: share bar open
    private boolean sharing;
    private String shareTo = "";
    // ---- editor: fallback scroll when the card is taller than the panel (zone + highlight on a small GUI scale)
    private float cardScroll, cardMax;
    /** 0 = compact, 1 = airy: grows while there is free space under the card, so it fills the panel. */
    private float breath;

    private float L(float compact, float airy) {
        return compact + (airy - compact) * breath;
    }
    private float clipTop = -1e9f, clipBottom = 1e9f;

    // ---- multi-selection: long press + sweep, Ctrl / Shift + click
    private final java.util.LinkedHashSet<Waypoint> multi = new java.util.LinkedHashSet<>();
    private java.util.Set<Waypoint> sweepBase = new java.util.HashSet<>();
    private Waypoint pressWp, lastClicked;
    /** Checked row pressed in selection mode: unchecked on release, unless it was dragged or swept. */
    private Waypoint pendingToggle;
    private long pressAt;
    private boolean sweeping;
    private int sweepAnchor = -1;
    private static final long HOLD_MS = 350;
    /** Group editing: the card edits this stand-in, changes are copied to every selected waypoint. */
    private Waypoint proxy, snap;

    private record Line(Object item, int depth, float y, float h) {}

    private final List<Line> lines = new ArrayList<>();
    private float wx, wy, ww, wh, lx, ly, lw, lh, ex, ey, ew, eh;
    /** Clickable areas of this frame (buttons, chips, swatches, fields). */
    private final List<float[]> actionRects = new ArrayList<>();
    private final List<Runnable> actionRuns = new ArrayList<>();

    public WaypointsScreen(Screen parent, Waypoint create) {
        super(Component.literal("Waypoints"));
        this.parent = parent;
        this.creating = create;
        select(create);
    }

    /** Opens the list with an existing waypoint selected (after reselecting a zone's corners). */
    public static WaypointsScreen editing(Waypoint w) {
        WaypointsScreen s = new WaypointsScreen(null, null);
        s.select(w);
        return s;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void click(float pitch) {
        if (Settings.sounds) minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.3f));
    }

    private static boolean inside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private void select(Object o) {
        selected = o;
        confirmDeleteUntil = 0;
        focus = null;
        sharing = false;
        cardScroll = 0;
        styleOpen = false;
        hexEdit = false;
        multi.clear();
    }

    private void changed() {
        if (!multi.isEmpty()) {
            syncBulk();
            return;
        }
        if (creating == null || selected != creating) Waypoints.save();
    }

    /** Copies what was changed on the group card to every selected waypoint. */
    private void syncBulk() {
        if (proxy == null || snap == null || multi.isEmpty()) return;
        boolean any = false;
        for (Waypoint w : multi) {
            if (!proxy.folder.equals(snap.folder)) w.folder = proxy.folder;
            if (proxy.preset != snap.preset && proxy.preset >= 0) w.preset = proxy.preset;
            if (proxy.color != snap.color && proxy.color >= 0) w.color = proxy.color & 0xFFFFFF;
            if (proxy.iconType != snap.iconType && proxy.iconType >= 0) w.iconType = proxy.iconType;
            if (!proxy.icon.equals(snap.icon)) w.icon = proxy.icon;
            if (proxy.visible != snap.visible) w.visible = proxy.visible;
            if (proxy.block != snap.block) w.block = proxy.block;
            if (proxy.walls != snap.walls) w.walls = proxy.walls;
            if (proxy.fill != snap.fill) w.fill = proxy.fill;
            if (proxy.outline != snap.outline) w.outline = proxy.outline;
            any = true;
        }
        snap = proxy.copy();
        if (any) Waypoints.save();
    }

    /** Waypoints of the list in display order (only what the search / filter shows). */
    private List<Waypoint> shownWaypoints() {
        List<Waypoint> r = new ArrayList<>();
        for (Line l : lines) if (l.item() instanceof Waypoint w) r.add(w);
        return r;
    }

    private void addRange(Waypoint from, Waypoint to) {
        List<Waypoint> ws = shownWaypoints();
        int i = ws.indexOf(from), j = ws.indexOf(to);
        if (i < 0 || j < 0) {
            multi.add(to);
            return;
        }
        for (int k = Math.min(i, j); k <= Math.max(i, j); k++) multi.add(ws.get(k));
    }

    private static boolean keyDown(int key) {
        return com.mojang.blaze3d.platform.InputConstants.isKeyDown(net.minecraft.client.Minecraft.getInstance().getWindow(), key);
    }

    private static boolean ctrl() {
        return keyDown(GLFW.GLFW_KEY_LEFT_CONTROL) || keyDown(GLFW.GLFW_KEY_RIGHT_CONTROL);
    }

    private static boolean shift() {
        return keyDown(GLFW.GLFW_KEY_LEFT_SHIFT) || keyDown(GLFW.GLFW_KEY_RIGHT_SHIFT);
    }

    /** Line under the mouse in the list, or -1. */
    private int lineAt(double my) {
        float listY = ly + 43;
        for (int i = 0; i < lines.size(); i++) {
            float ry = listY + lines.get(i).y() - scroll;
            if (my >= ry && my < ry + lines.get(i).h()) return i;
        }
        return -1;
    }

    /** Long press reached: selection mode, the sweep starts on this waypoint. */
    private void startSweep() {
        sweeping = true;
        drag = null;
        if (multi.isEmpty()) {
            creating = null;
            focus = null;
            sharing = false;
        }
        multi.add(pressWp);
        sweepBase = new java.util.HashSet<>(multi);
        List<Waypoint> ws = shownWaypoints();
        sweepAnchor = ws.indexOf(pressWp);
        lastClicked = pressWp;
        click(1.45f);
    }

    private void sweepTo(double my) {
        int li = lineAt(my);
        if (li < 0 || !(lines.get(li).item() instanceof Waypoint to)) return;
        List<Waypoint> ws = shownWaypoints();
        int j = ws.indexOf(to);
        if (sweepAnchor < 0 || j < 0) return;
        multi.clear();
        multi.addAll(sweepBase);
        for (int k = Math.min(sweepAnchor, j); k <= Math.max(sweepAnchor, j); k++) multi.add(ws.get(k));
    }

    private static int parseInt(String s, int def) {
        String t = s.trim();
        if (t.isEmpty() || t.equals("-")) return 0;
        try {
            return Integer.parseInt(t);
        } catch (Exception e) {
            return def;
        }
    }

    // ===================================================================== list

    private boolean matches(Waypoint w) {
        if (dimFilter > 0 && !w.dim.equals(DIM_IDS[dimFilter])) return false;
        return search.isEmpty() || w.name.toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT));
    }

    private int count(Waypoint.Folder f) {
        int n = 0;
        for (Waypoint w : Waypoints.LIST) if (w.folder.equals(f.id) && matches(w)) n++;
        return n;
    }

    private void rebuild(float top) {
        lines.clear();
        float y = top;
        for (Waypoint.Folder f : Waypoints.FOLDERS) {
            lines.add(new Line(f, 0, y, FOLDER_H));
            y += FOLDER_H;
            if (f.collapsed) continue;
            for (Waypoint w : Waypoints.LIST) {
                if (w.folder.equals(f.id) && matches(w)) {
                    lines.add(new Line(w, 1, y, ROW_H));
                    y += ROW_H;
                }
            }
        }
        boolean header = !Waypoints.FOLDERS.isEmpty();
        boolean any = false;
        for (Waypoint w : Waypoints.LIST) {
            if (Waypoints.folder(w.folder) != null || !matches(w)) continue;
            if (header && !any) {
                lines.add(new Line(NO_FOLDER, 0, y, FOLDER_H));
                y += FOLDER_H;
            }
            any = true;
            lines.add(new Line(w, header ? 1 : 0, y, ROW_H));
            y += ROW_H;
        }
        // while dragging: the "No folder" target must exist even if empty
        if (header && !any && dragging) lines.add(new Line(NO_FOLDER, 0, y, FOLDER_H));
    }

    private double distance(Waypoint w) {
        if (minecraft.player == null || minecraft.level == null) return -1;
        if (!w.dim.equals(minecraft.level.dimension().identifier().toString())) return -1;
        return Math.sqrt(minecraft.player.distanceToSqr((w.minX() + w.maxX() + 1) / 2.0, (w.minY() + w.maxY() + 1) / 2.0, (w.minZ() + w.maxZ() + 1) / 2.0));
    }

    // ===================================================================== rendering

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        long now = System.nanoTime();
        float raw = Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        dt = Settings.anim() ? raw * Settings.animFactor() : raw;
        open.update(dt, 1);
        float a = Draw.clamp01(open.value);
        pointer = false;
        actionRects.clear();
        actionRuns.clear();
        g.fill(0, 0, width, height, Draw.withAlpha(0x000000, 0.55f * a));

        ww = Math.min(width - 24, 580);
        wh = Math.min(height - 20, 340);
        wx = (width - ww) / 2;
        wy = (height - wh) / 2 + (1 - open.value) * 18;
        Draw.glow(g, wx, wy + 6, ww, wh, 20, Draw.withAlpha(0x000000, 0.6f * a));
        Draw.rrect(g, wx, wy, ww, wh, 10, Draw.withAlpha(Theme.PANEL, 0.98f * a));
        Draw.ring(g, wx, wy, ww, wh, 10, Draw.withAlpha(0xFFFFFF, 0.1f * a));

        // ---- header
        // titre en Space Grotesk, comme les autres pages du client
        Draw.text(g, Draw.title("Waypoints"), wx + 12, wy + 7 + 15.5f * 0.42f, 0.42f, Draw.withAlpha(Theme.TEXT, a));
        String sub = Waypoints.LIST.size() + " here  ·  " + key(Waypoints.openKey) + ": open  ·  " + key(Waypoints.addKey) + ": add at the aimed block";
        Draw.text(g, sub, wx + 20 + Draw.width(Draw.title("Waypoints"), 0.42f), wy + 11, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float cx = wx + ww - 22, cy = wy + 6;
        float iw = Draw.width("Import code", 0.65f);
        link(g, "Import code", cx - 12 - iw, cy + 5, mx, my, a, () -> WaypointShare.importClipboard(parent));
        boolean chv = inside(mx, my, cx, cy, 16, 16);
        pointer |= chv;
        Draw.rrect(g, cx, cy, 16, 16, 8, Draw.withAlpha(chv ? 0xFFFFFF : 0x272727, a));
        Draw.centered(g, "×", cx + 8, cy + 3.5f, 1f, Draw.withAlpha(chv ? 0x000000 : Theme.TEXT, a));

        renderList(g, mx, my, a, now);
        renderEditor(g, mx, my, a);
        stylePopover(g, mx, my, a);
        if (dragging && drag != null) {
            String n = drag.name;
            float tw = Draw.width(n, 0.85f) + 12;
            Draw.rrect(g, mx + 6, my + 2, tw, 14, 7, Draw.withAlpha(0xFFFFFF, 0.95f));
            Draw.text(g, n, mx + 12, my + 5.5f, 0.85f, 0xFF000000);
        }

        if (pointer) g.requestCursor(CursorTypes.POINTING_HAND);
    }

    private static String key(net.minecraft.client.KeyMapping k) {
        return k == null || k.isUnbound() ? "-" : k.getTranslatedKeyMessage().getString();
    }

    private void renderList(GuiGraphics g, int mx, int my, float a, long now) {
        if (pressWp != null && !dragging && !sweeping && System.currentTimeMillis() - pressAt >= HOLD_MS) startSweep();
        // sweeping near the edges of the list scrolls it
        if (sweeping) {
            float top = ly + 43, bottom = ly + lh - 26;
            if (my < top + 10) scrollTarget -= 4;
            else if (my > bottom - 10) scrollTarget += 4;
            sweepTo(Math.max(top + 1, Math.min(bottom - 1, my)));
        }
        lx = wx + 10;
        ly = wy + 30;
        lw = Math.max(165, ww * 0.38f);
        lh = wh - 40;
        Draw.rrect(g, lx, ly, lw, lh, 8, Draw.withAlpha(0x000000, 0.22f * a));
        // search field (sunken)
        float sw = lw - 10;
        Draw.rrect(g, lx + 5, ly + 5, sw, 16, 6, Draw.withAlpha(searchFocus ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
        if (searchFocus) Draw.ring(g, lx + 5, ly + 5, sw, 16, 6, Draw.withAlpha(0xFFFFFF, 0.6f * a));
        pointer |= inside(mx, my, lx + 5, ly + 5, sw, 16);
        Draw.icon(g, Icons.SEARCH, lx + 13, ly + 13, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
        boolean blink = searchFocus && (now / 500_000_000L) % 2 == 0;
        Draw.text(g, search.isEmpty() && !searchFocus ? "Search a waypoint…" : search + (blink ? "|" : ""), lx + 20, ly + 9.5f, 0.85f,
                Draw.withAlpha(search.isEmpty() && !searchFocus ? Theme.TEXT_MUTED : Theme.TEXT, a));
        // dimension filter: square toggle buttons
        float px = lx + 5, py = ly + 25, pw = (lw - 10 - 3 * 3) / 4;
        for (int i = 0; i < DIMS.length; i++) {
            float bx = px + i * (pw + 3);
            boolean sel = i == dimFilter, hv = inside(mx, my, bx, py, pw, 13);
            pointer |= hv && !sel;
            Draw.rrect(g, bx, py, pw, 13, 6.5f, Draw.withAlpha(sel ? 0xFFFFFF : hv ? Theme.ROW_HOVER : Theme.ROW, (sel ? 1f : 0.8f) * a));
            Draw.centered(g, DIMS[i], bx + pw / 2, py + 3, 0.75f, Draw.withAlpha(sel ? 0x000000 : Theme.TEXT_DIM, a));
        }

        float listY = ly + 43, listH = lh - 43 - 26;
        rebuild(0);
        float content = lines.isEmpty() ? 0 : lines.get(lines.size() - 1).y() + lines.get(lines.size() - 1).h();
        float maxScroll = Math.max(0, content - listH);
        scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
        scroll = Draw.smooth(scroll, scrollTarget, 16, Math.min(0.05f, dt));
        g.enableScissor((int) lx, (int) listY, (int) (lx + lw), (int) (listY + listH));
        boolean inList = my >= listY && my < listY + listH;
        for (Line l : lines) {
            float ry = listY + l.y() - scroll;
            if (ry + l.h() < listY || ry > listY + listH) continue;
            drawLine(g, l, lx + 4, ry, lw - 8, mx, my, a, inList);
        }
        g.disableScissor();
        if (maxScroll > 0) {
            float barH = Math.max(14, listH * listH / content);
            Draw.rrect(g, lx + lw - 3, listY + (listH - barH) * (scroll / maxScroll), 2, barH, 1, Draw.withAlpha(0xFFFFFF, 0.25f * a));
        }
        if (lines.isEmpty()) {
            float cy = listY + listH / 2 - 16;
            Draw.icon(g, Icons.PIN, lx + lw / 2, cy, 18, Draw.withAlpha(Theme.TEXT_MUTED, a));
            boolean filtered = !search.isEmpty() || dimFilter > 0;
            Draw.centered(g, filtered ? "No results" : "No waypoints", lx + lw / 2, cy + 14, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
            Draw.centered(g, filtered ? "Change the search or the filter" : "Click « + Waypoint » or press " + key(Waypoints.addKey),
                    lx + lw / 2, cy + 26, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        }
        // bottom buttons
        float by = ly + lh - 21, bw = (lw - 16) / 3;
        action(g, "+ Waypoint", lx + 5, by, bw, 16, true, false, mx, my, a, this::newWaypoint);
        action(g, "+ Zone", lx + 8 + bw, by, bw, 16, false, false, mx, my, a, () -> {
            Waypoints.save();
            minecraft.setScreen(null);
            Waypoints.startZone();
        });
        action(g, "+ Folder", lx + 11 + bw * 2, by, bw, 16, false, false, mx, my, a, () -> {
            Waypoint.Folder f = addFolder();
            select(f);
            focusName();
        });
    }

    /** Folder a drop at this line would move the dragged waypoint to ("" = no folder, null = none). */
    private String dropFolder(Line l) {
        if (l.item() instanceof Waypoint.Folder f) return f.id;
        if (l.item() == NO_FOLDER) return "";
        if (l.item() instanceof Waypoint w && w != drag) return Waypoints.folder(w.folder) != null ? w.folder : "";
        return null;
    }

    private void drawLine(GuiGraphics g, Line l, float x, float y, float w, int mx, int my, float a, boolean inList) {
        float h = l.h();
        boolean picked = l.item() instanceof Waypoint pw && multi.contains(pw);
        boolean sel = multi.isEmpty() ? l.item() == selected : picked;
        boolean hv = inList && inside(mx, my, x, y, w, h);
        pointer |= hv && !dragging;
        boolean drop = dragging && hv && dropFolder(l) != null;
        if (drop) {
            Draw.rrect(g, x, y + 1, w, h - 2, 5, Draw.withAlpha(0xFFFFFF, 0.12f * a));
            Draw.ring(g, x, y + 1, w, h - 2, 5, Draw.withAlpha(0xFFFFFF, 0.8f * a));
        } else if (sel || hv) {
            Draw.rrect(g, x, y + 1, w, h - 2, 5, Draw.withAlpha(sel ? Theme.tileHover() : Theme.ROW_HOVER, (sel ? 0.95f : 0.55f) * a));
        }
        float ix = x + 4 + l.depth() * 10;
        // long press in progress: a bar fills under the row
        if (l.item() == pressWp && !sweeping && !dragging) {
            float t = Draw.clamp01((System.currentTimeMillis() - pressAt - 80) / (float) (HOLD_MS - 80));
            if (t > 0) Draw.rrect(g, x + 2, y + h - 3, (w - 4) * t, 1.5f, 0.75f, Draw.withAlpha(0xFFFFFF, 0.8f * a));
        }
        float eyeX = x + w - 10;
        if (l.item() instanceof Waypoint.Folder f) {
            // tree guide for the open folder
            g.pose().pushMatrix();
            g.pose().translate(ix + 3, y + h / 2);
            if (f.collapsed) g.pose().rotate((float) Math.toRadians(-90));
            Draw.icon(g, Icons.CARET_DOWN, 0, 0, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
            g.pose().popMatrix();
            Draw.icon(g, Icons.FOLDER, ix + 14, y + h / 2, 9, Draw.withAlpha(f.color, a));
            Draw.text(g, f.name, ix + 22, y + 5, 0.88f, Draw.withAlpha(f.visible ? Theme.TEXT : Theme.TEXT_MUTED, a));
            String n = String.valueOf(count(f));
            float nx = ix + 24 + Draw.width(f.name, 0.88f);
            Draw.rrect(g, nx, y + 4, Draw.width(n, 0.7f) + 7, 10, 5, Draw.withAlpha(0x000000, 0.3f * a));
            Draw.text(g, n, nx + 3.5f, y + 6, 0.7f, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (f.locked) Draw.icon(g, Icons.LOCK, eyeX - 14, y + h / 2, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
            eye(g, eyeX, y + h / 2, f.visible, mx, my, a);
        } else if (l.item() == NO_FOLDER) {
            Draw.icon(g, Icons.LIST, ix + 3, y + h / 2, 7, Draw.withAlpha(Theme.TEXT_MUTED, a));
            Draw.text(g, "No folder", ix + 12, y + 5.5f, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
        } else if (l.item() instanceof Waypoint wp) {
            if (!multi.isEmpty()) { // selection mode: a checkbox on every row
                Draw.rrect(g, ix, y + h / 2 - 4.5f, 9, 9, 2.5f, Draw.withAlpha(picked ? 0xFFFFFF : Theme.ROW_HOVER, a));
                if (!picked) Draw.ring(g, ix, y + h / 2 - 4.5f, 9, 9, 2.5f, Draw.withAlpha(0xFFFFFF, 0.35f * a));
                else Draw.icon(g, Icons.CHECK, ix + 4.5f, y + h / 2, 7, Draw.withAlpha(0x000000, a));
                ix += 13;
            }
            Draw.rrect(g, ix, y + 4, 2, h - 8, 1, Draw.withAlpha(wp.color, a));
            ItemStack s = wp.iconType == 1 ? Waypoints.iconStack(wp) : ItemStack.EMPTY;
            float tx = ix + 6;
            if (!s.isEmpty()) {
                g.pose().pushMatrix();
                g.pose().translate(ix + 5, y + 4);
                g.pose().scale(0.875f, 0.875f);
                g.renderItem(s, 0, 0);
                g.pose().popMatrix();
                tx += 17;
            } else if (wp.iconType == 2) {
                Draw.rrect(g, ix + 5, y + 4, 14, 14, 3, Draw.withAlpha(wp.color, 0.85f * a));
                Draw.centered(g, wp.name.isEmpty() ? "?" : wp.name.substring(0, 1).toUpperCase(), ix + 12, y + 7.5f, 0.85f, Draw.withAlpha(0xFFFFFF, a));
                tx += 17;
            }
            double d = distance(wp);
            String dist = d < 0 ? "" : d < 1000 ? Math.round(d) + " m" : String.format(Locale.ROOT, "%.1f km", d / 1000);
            float distW = dist.isEmpty() ? 0 : Draw.width(dist, 0.75f) + 6;
            String name = wp.name;
            float maxW = eyeX - 10 - distW - tx;
            while (name.length() > 1 && Draw.width(name, 0.88f) > maxW) name = name.substring(0, name.length() - 2) + "…";
            Draw.text(g, name, tx, y + 3.5f, 0.88f, Draw.withAlpha(wp.visible ? Theme.TEXT : Theme.TEXT_MUTED, a));
            Draw.text(g, wp.area ? "Zone " + wp.sizeText() : wp.x + " " + wp.y + " " + wp.z, tx, y + 12.5f, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            if (!dist.isEmpty()) Draw.text(g, dist, eyeX - 9 - distW + 6, y + 8, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (wp.temp) Draw.icon(g, Icons.SKULL, eyeX - 12 - distW, y + h / 2, 7, Draw.withAlpha(0xE8473E, a));
            eye(g, eyeX, y + h / 2, wp.visible, mx, my, a);
        }
    }

    private void eye(GuiGraphics g, float cx, float cy, boolean on, int mx, int my, float a) {
        boolean hv = inside(mx, my, cx - 7, cy - 7, 14, 14);
        if (hv) Draw.rrect(g, cx - 7, cy - 7, 14, 14, 7, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        Draw.icon(g, Icons.EYE, cx, cy, 8, Draw.withAlpha(on ? (hv ? Theme.TEXT : Theme.TEXT_DIM) : 0x50545C, a));
        if (!on) Draw.rrect(g, cx - 5, cy - 0.5f, 10, 1, 0.5f, Draw.withAlpha(0x8A8E96, a));
    }

    // ===================================================================== editor card

    private void renderEditor(GuiGraphics g, int mx, int my, float a) {
        ex = lx + lw + 8;
        ey = ly;
        ew = wx + ww - 10 - ex;
        eh = lh;
        fieldOrder.clear();
        Draw.rrect(g, ex, ey, ew, eh, 8, Draw.withAlpha(0x000000, 0.22f * a));
        multi.removeIf(w -> !Waypoints.LIST.contains(w));
        if (!multi.isEmpty()) {
            g.enableScissor((int) ex, (int) ey, (int) (ex + ew), (int) (ey + eh));
            bulkCard(g, mx, my, a);
            g.disableScissor();
            return;
        }
        proxy = null;
        if (selected == null) {
            float cy = ey + eh / 2 - 30;
            Draw.icon(g, Icons.PIN, ex + ew / 2, cy, 22, Draw.withAlpha(Theme.TEXT_MUTED, a));
            Draw.centered(g, "Select a waypoint", ex + ew / 2, cy + 18, 1f, Draw.withAlpha(Theme.TEXT, a));
            Draw.centered(g, "or create a new one", ex + ew / 2, cy + 30, 0.8f, Draw.withAlpha(Theme.TEXT_DIM, a));
            float bw = 130;
            action(g, "+ New waypoint here", ex + ew / 2 - bw / 2, cy + 46, bw, 18, true, false, mx, my, a, this::newWaypoint);
            return;
        }
        g.enableScissor((int) ex, (int) ey, (int) (ex + ew), (int) (ey + eh));
        if (selected instanceof Waypoint w) waypointCard(g, w, mx, my, a);
        else if (selected instanceof Waypoint.Folder f) folderCard(g, f, mx, my, a);
        g.disableScissor();
    }

    private static final float PAD = 10;

    private void waypointCard(GuiGraphics g, Waypoint w, int mx, int my, float a) {
        boolean isNew = w == creating;
        float x0 = ex + PAD, top = ey + PAD - cardScroll, W = ew - 2 * PAD;
        float bh = L(17, 21), by = ey + eh - bh - L(7, 10), sg = L(6, 16);
        g.enableScissor((int) ex, (int) ey, (int) (ex + ew), (int) (by - 6));
        clipTop = ey;
        clipBottom = by - 6;

        // ---- top: name + meta, live preview on the right
        float pvw = Math.min(118, W * 0.38f), pvh = L(28, 38), pvx = ex + ew - PAD - pvw;
        Draw.rrect(g, pvx, top, pvw, pvh, 6, Draw.withAlpha(0x2A2F38, a));
        for (int i = 0; i * 8 < pvw - 6; i++) for (int j = 0; j * 8 < pvh - 6; j++) if ((i + j) % 2 == 0)
            g.fill((int) (pvx + 3 + i * 8), (int) (top + 3 + j * 8), (int) Math.min(pvx + pvw - 3, pvx + 3 + i * 8 + 8),
                    (int) Math.min(top + pvh - 3, top + 3 + j * 8 + 8), Draw.withAlpha(0x343A45, a));
        double d = distance(w);
        Waypoints.drawLabel(g, font, w, pvx + pvw / 2, top + pvh / 2 + 7, d < 0 ? 50 : d, 0.85f);
        float nameW = pvx - 8 - x0;
        bigField(g, new Field("name", () -> w.name, v -> w.name = v, 32, false), x0 - 3, top - 2, nameW + 3, isNew ? "Name your waypoint" : "Name", mx, my, a);
        Waypoint.Folder in = Waypoints.folder(w.folder);
        StringBuilder meta = new StringBuilder(dimName(w.dim));
        if (w.area) meta.append("  ·  ").append(w.sizeText());
        if (d >= 0) meta.append("  ·  ").append(Waypoints.distText(d));
        float mxo = x0;
        if (isNew) {
            String t = w.area ? "New zone" : "New";
            float tw = Draw.width(t, 0.66f) + 10;
            Draw.rrect(g, x0, top + 19 + L(0, 3), tw, 10, 5, Draw.withAlpha(0xFFFFFF, a));
            Draw.text(g, t, x0 + 5, top + 21.5f + L(0, 3), 0.66f, Draw.withAlpha(0x000000, a));
            mxo += tw + 5;
        }
        Draw.text(g, meta.toString(), mxo, top + 20.5f + L(0, 3), 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));

        // ---- position : libellé + liens sur une ligne, champs pleine largeur dessous
        float y = top + pvh + sg;
        hair(g, x0, y - sg / 2, W, a);
        boolean shaped = w.area && w.blocks != null;
        caption(g, shaped ? "Blocks" : w.area ? "Corners" : "Position", x0, y, a);
        float rx = x0 + W;
        if (WaypointShare.canTeleport()) {
            String tp = isNew ? "Teleport" : "Teleport (T)";
            rx -= Draw.width(tp, 0.65f);
            link(g, tp, rx, y + 0.5f, mx, my, a, () -> WaypointShare.teleport(w));
            rx -= 10;
        }
        if (w.area) {
            rx -= Draw.width("Reselect", 0.65f);
            link(g, "Reselect", rx, y + 0.5f, mx, my, a, () -> {
                // la zone reste en place : ses coins ne changent qu'une fois la nouvelle sélection confirmée
                Waypoints.save();
                minecraft.setScreen(null);
                if (shaped) Waypoints.startBlocks(w);
                else Waypoints.startZone(w);
            });
            rx -= 10;
        }
        rx -= Draw.width("Copy", 0.65f);
        link(g, "Copy", rx, y + 0.5f, mx, my, a, () -> {
            String c = w.area ? w.x + " " + w.y + " " + w.z + " " + w.x2 + " " + w.y2 + " " + w.z2 : w.x + " " + w.y + " " + w.z;
            minecraft.keyboardHandler.setClipboard(c);
            gg.aurora.ui.Toasts.push(Icons.COPY, "Coordinates copied", c, false);
        });
        y += L(10, 13);
        if (shaped) { // zone bloc par bloc : les coins ne se modifient pas à la main
            float fh = L(16, 20);
            Draw.rrect(g, x0, y, W, fh, 5, Draw.withAlpha(Theme.ROW, 0.6f * a));
            Draw.text(g, w.sizeText() + "  ·  " + w.minX() + " " + w.minY() + " " + w.minZ() + "  »  " + w.maxX() + " " + w.maxY() + " " + w.maxZ(),
                    x0 + 6, y + fh / 2 - 3, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
            y += fh;
        } else if (w.area) { // both corners on one line
            float half = (W - 12) / 2;
            xyz(g, w, false, x0, y, half, mx, my, a);
            Draw.icon(g, Icons.CHEVRONS, x0 + half + 6, y + L(16, 20) / 2, 6, Draw.withAlpha(Theme.TEXT_MUTED, a));
            y = xyz(g, w, true, x0 + half + 12, y, half, mx, my, a);
        } else {
            y = xyz(g, w, false, x0, y, W, mx, my, a);
        }

        // ---- dossier : libellé en ligne, puces à droite
        y += sg;
        float fl = Draw.width("Folder", 0.72f) + 10;
        caption(g, "Folder", x0, y + L(14, 17) / 2 - 3, a);
        y = folderChips(g, w, x0 + fl, y, W - fl, mx, my, a);

        // ---- deux cartes : étiquette | surbrillance du bloc
        y += sg + 2;
        float cgap = L(6, 8), lw0 = Math.round((W - cgap) * 0.56f), rw0 = W - cgap - lw0;
        float p = L(7, 9), rg = L(6, 9), hh = 11, ddH = L(16, 19), iconH = L(20, 24);
        float labelH = p + hh + rg + ddH + rg + L(10, 13) + rg + iconH + p;
        float hlH = p + hh + rg + 11 + rg + 17 + rg + 17 + p;
        float cardH = Math.max(labelH, hlH);
        float lx0 = x0, hx0 = x0 + lw0 + cgap;
        section(g, lx0, y, lw0, cardH, a);
        section(g, hx0, y, rw0, cardH, a);

        // Label
        float ix = lx0 + p, iw = lw0 - 2 * p, iy = y + p;
        sectionHead(g, "Label", false, ix, iy, iw, mx, my, a, null);
        iy += hh + rg;
        styleDropdown(g, w, ix, iy, iw, ddH, mx, my, a);
        iy += ddH + rg;
        colorRow(g, w, ix, iy, iw, mx, my, a);
        iy += L(10, 13) + rg;
        icon(g, w, ix, iy, iw, mx, my, a);

        // Highlight
        float hxi = hx0 + p, hw = rw0 - 2 * p, hy = y + p;
        sectionHead(g, w.area ? "Zone" : "Highlight", w.block, hxi, hy, hw, mx, my, a, () -> w.block = !w.block);
        boolean off = !w.block;
        float ha = off ? a * 0.45f : a;
        inert = off;
        hy += hh + rg;
        Draw.text(g, "Through walls", hxi, hy + 2, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, ha));
        switchAt(g, w.walls, hxi + hw - 20, hy, mx, my, ha, () -> w.walls = !w.walls);
        hy += 11 + rg;
        sliderStack(g, "Fill", w.fill, v -> w.fill = (float) v, hxi, hy, hw, mx, my, ha);
        hy += 17 + rg;
        sliderStack(g, "Outline", w.outline, v -> w.outline = (float) v, hxi, hy, hw, mx, my, ha);
        inert = false;
        float end = y + cardH;
        g.disableScissor();
        clipTop = -1e9f;
        clipBottom = 1e9f;
        // only scrolls when it really does not fit
        cardMax = end + cardScroll - (by - 8) > 2 ? end + cardScroll - (by - 8) : 0;
        // breathe into the free space (or tighten when it overflows); settles in a few frames
        float free = (by - 8) - (end + cardScroll);
        if (Math.abs(free) > 1.5f) breath = Draw.clamp01(breath + free / 240f);
        cardScroll = Math.max(0, Math.min(cardMax, cardScroll));
        if (cardMax > 2) {
            float vh = by - 6 - ey, barH = Math.max(12, vh * vh / (vh + cardMax));
            Draw.rrect(g, ex + ew - 4, ey + (vh - barH) * (cardScroll / cardMax), 2, barH, 1, Draw.withAlpha(0xFFFFFF, 0.25f * a));
        }

        // ---- actions
        Draw.rect(g, x0, by - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        if (sharing) {
            shareBar(g, w, x0, by, W, bh, mx, my, a);
        } else if (isNew) {
            float bg = L(4, 8), cw = Math.round(W * 0.28f);
            action(g, "Cancel", x0 + W - cw, by, cw, bh, false, false, mx, my, a, () -> {
                creating = null;
                select(null);
            });
            action(g, w.area ? "Create zone" : "Create waypoint", x0, by, W - cw - bg, bh, true, false, mx, my, a, () -> {
                if (w.name.isBlank()) w.name = w.area ? "Zone" : "Waypoint";
                Waypoints.LIST.add(w);
                creating = null;
                Waypoints.save();
                select(w);
            });
        } else {
            float bg = L(4, 8), third = (W - 2 * bg) / 3;
            boolean confirm = System.currentTimeMillis() < confirmDeleteUntil;
            boolean locked = in != null && in.locked;
            action(g, "Share", x0, by, third, bh, false, false, mx, my, a, () -> sharing = true);
            action(g, "Duplicate", x0 + third + bg, by, third, bh, false, false, mx, my, a, () -> {
                Waypoint c = w.copy();
                c.name = w.name + " (copy)";
                Waypoints.LIST.add(c);
                Waypoints.save();
                select(c);
            });
            action(g, locked ? "Locked" : confirm ? "Sure?" : "Delete", x0 + 2 * (third + bg), by, third, bh, false, !locked, mx, my, a, () -> {
                if (locked) return;
                if (!confirm) {
                    confirmDeleteUntil = System.currentTimeMillis() + 2500;
                    return;
                }
                Waypoints.LIST.remove(w);
                Waypoints.save();
                select(null);
            });
        }
    }

    private Field shareField() {
        return new Field("share", () -> shareTo, v -> shareTo = v, 16, false);
    }

    /** First online player that completes what is typed (Tab / Enter takes it), or null. */
    private String shareGuess() {
        if (shareTo.isEmpty()) return null;
        for (String n : WaypointShare.players(shareTo)) if (n.length() > shareTo.length()) return n;
        return null;
    }

    private void sendTo(Waypoint w) {
        String g = shareGuess();
        if (g != null && WaypointShare.players(shareTo).stream().noneMatch(n -> n.equalsIgnoreCase(shareTo))) shareTo = g;
        if (!shareTo.isBlank()) WaypointShare.confirm(this, w, shareTo.trim());
    }

    /** Share bar: player (with online suggestions) · Send · In chat · Copy code · close. */
    private void shareBar(GuiGraphics g, Waypoint w, float x0, float by, float W, float bh, int mx, int my, float a) {
        float bg = L(4, 8), bw = L(46, 56), fw = W - 3 * bw - bh - 4 * bg;
        Field f = shareField();
        smallField(g, f, x0, by, fw, bh, "Player name", null, mx, my, a);
        String guess = shareGuess();
        if (guess != null && focused(f)) { // complétion en gris après le texte tapé
            float tx = x0 + 5 + Draw.width(buf, 0.82f);
            if (tx + Draw.width(guess.substring(buf.length()), 0.82f) < x0 + fw - 4 && guess.toLowerCase(Locale.ROOT).startsWith(buf.toLowerCase(Locale.ROOT)))
                Draw.text(g, guess.substring(buf.length()), tx, by + bh / 2 - 3.2f, 0.82f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        }
        float bx = x0 + fw + bg;
        action(g, "Send", bx, by, bw, bh, true, false, mx, my, a, () -> sendTo(w));
        action(g, "In chat", bx + bw + bg, by, bw, bh, false, false, mx, my, a, () -> WaypointShare.confirm(this, w, null));
        action(g, "Copy code", bx + 2 * (bw + bg), by, bw, bh, false, false, mx, my, a, () -> WaypointShare.copy(w));
        float cx = x0 + W - bh;
        boolean hv = inside(mx, my, cx, by, bh, bh);
        pointer |= hv;
        Draw.rrect(g, cx, by, bh, bh, bh / 2, Draw.withAlpha(hv ? 0x333333 : 0x272727, a));
        Draw.centered(g, "×", cx + bh / 2, by + bh / 2 - 3.5f, 1f, Draw.withAlpha(Theme.TEXT, a));
        hit(cx, by, bh, bh, () -> sharing = false);
        // joueurs en ligne : petites puces au-dessus de la barre, un clic remplit le champ
        List<String> online = WaypointShare.players(shareTo);
        online.removeIf(n -> n.equalsIgnoreCase(shareTo));
        if (online.isEmpty()) return;
        float ch = 14, cy = by - ch - 6, px = x0;
        float stripW = 0;
        int shown = 0;
        for (String n : online) {
            float cw = Draw.width(n, 0.75f) + 12;
            if (stripW + cw > fw + 3 * bw) break;
            stripW += cw + 3;
            shown++;
        }
        if (shown == 0) return;
        Draw.rrect(g, px - 3, cy - 3, stripW + 3, ch + 6, 9, Draw.withAlpha(0x1A1A1A, 0.97f * a));
        Draw.ring(g, px - 3, cy - 3, stripW + 3, ch + 6, 9, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        for (int i = 0; i < shown; i++) {
            String n = online.get(i);
            float cw = Draw.width(n, 0.75f) + 12;
            boolean h2 = inside(mx, my, px, cy, cw, ch);
            pointer |= h2;
            Draw.rrect(g, px, cy, cw, ch, ch / 2, Draw.withAlpha(h2 ? Theme.ROW_HOVER : Theme.ROW, a));
            Draw.text(g, n, px + 6, cy + ch / 2 - 3.2f, 0.75f, Draw.withAlpha(Theme.TEXT, a));
            hit(px, cy, cw, ch, () -> {
                shareTo = n;
                focusField(shareField());
            });
            px += cw + 3;
        }
    }

    /** Group card: same places as the waypoint card, every change applies to the whole selection. */
    private void bulkCard(GuiGraphics g, int mx, int my, float a) {
        List<Waypoint> ws = new ArrayList<>(multi);
        Waypoint first = ws.get(0);
        // stand-in: common values, or "mixed" markers so that any pick applies to all
        proxy = first.copy();
        proxy.name = first.name;
        boolean allVisible = true, allBlock = true, allWalls = true;
        for (Waypoint w : ws) {
            if (!w.folder.equals(first.folder)) proxy.folder = "\u0000";
            if (w.preset != first.preset) proxy.preset = -1;
            if (w.color != first.color) proxy.color = -1;
            if (w.iconType != first.iconType) proxy.iconType = -1;
            allVisible &= w.visible;
            allBlock &= w.block;
            allWalls &= w.walls;
        }
        proxy.visible = allVisible;
        proxy.block = allBlock;
        proxy.walls = allWalls;
        snap = proxy.copy();
        Waypoint w = proxy;

        float x0 = ex + PAD, top = ey + PAD - cardScroll, W = ew - 2 * PAD;
        float bh = L(17, 21), by = ey + eh - bh - L(7, 10), sg = L(6, 16), cg = L(9, 12);
        g.enableScissor((int) ex, (int) ey, (int) (ex + ew), (int) (by - 6));
        clipTop = ey;
        clipBottom = by - 6;

        // ---- top: count + how to select, select all / clear on the right
        int n = ws.size();
        Draw.text(g, n + (n == 1 ? " waypoint selected" : " waypoints selected"), x0, top + 2.5f, 1.15f, Draw.withAlpha(Theme.TEXT, a));
        Draw.text(g, "Hold and drag in the list  ·  Ctrl / Shift + click  ·  Esc to finish", x0, top + 20.5f + L(0, 3), 0.68f,
                Draw.withAlpha(Theme.TEXT_MUTED, a));
        float lx2 = x0 + W - Draw.width("Clear", 0.65f);
        link(g, "Clear", lx2, top + 4, mx, my, a, () -> {
            multi.clear();
            selected = null;
        });
        float sw0 = Draw.width("Select all", 0.65f);
        link(g, "Select all", lx2 - 12 - sw0, top + 4, mx, my, a, () -> multi.addAll(shownWaypoints()));

        float y = top + L(28, 38) + sg;
        Draw.rect(g, x0, y - 4, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        caption(g, "MOVE TO FOLDER", x0, y, a);
        y = folderChips(g, w, x0, y + cg, W, mx, my, a);

        y += sg;
        caption(g, "STYLE" + (w.preset >= 0 ? "  ·  " + Waypoint.PRESETS[Math.min(Waypoint.PRESETS.length - 1, w.preset)].toUpperCase(Locale.ROOT) : "  ·  MIXED"), x0, y, a);
        int savedColor = w.color;
        if (w.color < 0) w.color = first.color; // thumbnails need a real color
        y = styles(g, w, x0, y + cg, W, mx, my, a);
        w.color = savedColor;
        snap.color = savedColor;

        y += sg;
        float iconW = L(124, 140);
        caption(g, "COLOR", x0, y, a);
        caption(g, "ICON", x0 + W - iconW, y, a);
        float cy = y + cg, iconH = L(20, 24);
        float dot = Math.min(L(12, 16), (W - iconW - 12 - 8 * L(3, 5)) / 9);
        colors(g, () -> w.color, v -> w.color = v, x0, cy + (iconH - dot) / 2, W - iconW - 12, false, mx, my, a);
        icon(g, w, x0 + W - iconW, cy, iconW, mx, my, a);
        y = cy + iconH;

        y += sg;
        Draw.rect(g, x0, y - 4, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        float chipH = L(15, 18), cx = x0;
        cx += chip(g, Icons.EYE, "Shown", w.visible, cx, y, mx, my, a, () -> w.visible = !w.visible) + L(4, 6);
        cx += chip(g, Icons.LAYERS, "Highlight", w.block, cx, y, mx, my, a, () -> w.block = !w.block) + L(4, 6);
        chip(g, Icons.GLOBE, "Through walls", w.walls, cx, y, mx, my, a, () -> w.walls = !w.walls);
        float ssw = (W - 14) / 2, sy = y + chipH + L(5, 10);
        slider(g, "Fill", w.fill, v -> w.fill = (float) v, x0, sy, ssw, mx, my, a);
        slider(g, "Outline", w.outline, v -> w.outline = (float) v, x0 + ssw + 14, sy, ssw, mx, my, a);
        float end = sy + 10;

        g.disableScissor();
        clipTop = -1e9f;
        clipBottom = 1e9f;
        cardMax = end + cardScroll - (by - 8) > 2 ? end + cardScroll - (by - 8) : 0;
        cardScroll = Math.max(0, Math.min(cardMax, cardScroll));
        float free = (by - 8) - (end + cardScroll);
        if (Math.abs(free) > 1.5f) breath = Draw.clamp01(breath + free / 240f);

        // ---- actions on the whole group
        Draw.rect(g, x0, by - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        boolean zones = ws.stream().allMatch(q -> q.area);
        float bg = L(4, 8), half = zones ? (W - 2 * bg) / 3 : (W - bg) / 2;
        boolean confirm = System.currentTimeMillis() < confirmDeleteUntil;
        int locked = 0;
        for (Waypoint q : ws) {
            Waypoint.Folder f = Waypoints.folder(q.folder);
            if (f != null && f.locked) locked++;
        }
        int deletable = n - locked;
        action(g, "Duplicate " + n, x0, by, half, bh, false, false, mx, my, a, () -> {
            List<Waypoint> copies = new ArrayList<>();
            for (Waypoint q : ws) {
                Waypoint c = q.copy();
                c.name = q.name + " (copy)";
                Waypoints.LIST.add(c);
                copies.add(c);
            }
            Waypoints.save();
            multi.clear();
            multi.addAll(copies);
        });
        if (zones) { // zones seulement : fusion dans la première sélectionnée, 2e clic pour confirmer
            boolean sure = System.currentTimeMillis() < confirmMergeUntil;
            action(g, sure ? "Sure? Merge " + n : "Merge " + n, x0 + half + bg, by, half, bh, false, false, mx, my, a, () -> {
                if (!sure) {
                    confirmMergeUntil = System.currentTimeMillis() + 2500;
                    return;
                }
                confirmMergeUntil = 0;
                String err = Waypoints.merge(ws);
                if (err != null) {
                    gg.aurora.ui.Toasts.push(Icons.INFO, "Merge", err, false);
                    return;
                }
                gg.aurora.ui.Toasts.push(Icons.LAYERS, "Zones merged", ws.get(0).name + " · " + ws.get(0).sizeText(), false);
                select(ws.get(0));
            });
        }
        String del = deletable == 0 ? "Locked" : confirm ? "Sure? Delete " + deletable : "Delete " + deletable + (locked > 0 ? " (" + locked + " locked)" : "");
        action(g, del, x0 + (zones ? 2 : 1) * (half + bg), by, half, bh, false, deletable > 0, mx, my, a, () -> {
            if (deletable == 0) return;
            if (!confirm) {
                confirmDeleteUntil = System.currentTimeMillis() + 2500;
                return;
            }
            for (Waypoint q : ws) {
                Waypoint.Folder f = Waypoints.folder(q.folder);
                if (f == null || !f.locked) Waypoints.LIST.remove(q);
            }
            Waypoints.save();
            confirmDeleteUntil = 0;
            multi.clear();
            selected = null;
        });
    }

    private void folderCard(GuiGraphics g, Waypoint.Folder f, int mx, int my, float a) {
        float x0 = ex + PAD, top = ey + PAD, W = ew - 2 * PAD;
        Draw.icon(g, Icons.FOLDER, x0 + 6, top + 9, 12, Draw.withAlpha(f.color, a));
        bigField(g, new Field("name", () -> f.name, v -> f.name = v, 32, false), x0 + 13, top, W - 13, "Folder name", mx, my, a);
        int n = 0;
        for (Waypoint w : Waypoints.LIST) if (w.folder.equals(f.id)) n++;
        Draw.text(g, n + (n == 1 ? " waypoint" : " waypoints"), x0 + 16, top + 23.5f, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float y = top + 46;
        Draw.rect(g, x0, y - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        caption(g, "COLOR", x0, y, a);
        y = colors(g, () -> f.color, v -> f.color = v, x0, y + 10, Math.min(W, 200), false, mx, my, a) + 9;
        caption(g, "DISPLAY", x0, y, a);
        y += 10;
        float cx = x0;
        cx += chip(g, Icons.EYE, "Shown", f.visible, cx, y, mx, my, a, () -> f.visible = !f.visible) + 4;
        chip(g, Icons.LOCK, "Locked", f.locked, cx, y, mx, my, a, () -> f.locked = !f.locked);
        y += 24;
        chip(g, Icons.PIN, "New waypoint in this folder", false, x0, y, mx, my, a, this::newWaypoint);
        Draw.text(g, "Tip: drag waypoints from the list onto a folder", x0, y + 22, 0.66f, Draw.withAlpha(Theme.TEXT_MUTED, a));

        float bh = L(17, 21), by = ey + eh - bh - L(7, 10);
        Draw.rect(g, x0, by - 5, W, 1, Draw.withAlpha(0xFFFFFF, 0.06f * a));
        boolean confirm = System.currentTimeMillis() < confirmDeleteUntil;
        action(g, f.locked ? "Locked" : confirm ? "Sure? Its waypoints stay, without folder" : "Delete folder", x0, by, W, bh, false, !f.locked,
                mx, my, a, () -> {
                    if (f.locked) return;
                    if (!confirm) {
                        confirmDeleteUntil = System.currentTimeMillis() + 2500;
                        return;
                    }
                    for (Waypoint w : Waypoints.LIST) if (w.folder.equals(f.id)) w.folder = "";
                    Waypoints.FOLDERS.remove(f);
                    Waypoints.save();
                    select(null);
                });
    }

    // ===================================================================== editor widgets

    /** Section désactivée (interrupteur coupé) : dessinée en retrait, rien n'y est cliquable. */
    private boolean inert;

    private void hit(float x, float y, float w, float h, Runnable run) {
        if (inert) return;
        // clipped by the card's scroll area: only the visible part is clickable
        float y0 = Math.max(y, clipTop), y1 = Math.min(y + h, clipBottom);
        if (y1 <= y0) return;
        y = y0;
        h = y1 - y0;
        actionRects.add(new float[]{x, y, w, h});
        actionRuns.add(run);
    }

    private static void hair(GuiGraphics g, float x, float y, float w, float a) {
        Draw.rect(g, x, y, w, 0.6f, Draw.withAlpha(0xFFFFFF, 0.07f * a));
    }

    private static void caption(GuiGraphics g, String s, float x, float y, float a) {
        // libellés en casse normale (pas de capitales espacées)
        String c = s.isEmpty() ? s : s.charAt(0) + s.substring(1).toLowerCase(Locale.ROOT);
        Draw.text(g, c, x, y, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    private void link(GuiGraphics g, String s, float x, float y, int mx, int my, float a, Runnable run) {
        float w = Draw.width(s, 0.65f);
        boolean hv = inside(mx, my, x - 2, y - 2, w + 4, 9);
        pointer |= hv;
        Draw.text(g, s, x, y, 0.65f, Draw.withAlpha(hv ? Theme.TEXT : Theme.TEXT_DIM, a));
        if (hv) Draw.rect(g, x, y + 6.5f, w, 0.6f, Draw.withAlpha(Theme.TEXT, a));
        hit(x - 2, y - 2, w + 4, 9, () -> {
            run.run();
            changed();
        });
    }

    private boolean focused(Field f) {
        return focus != null && focus.key().equals(f.key());
    }

    private void focusField(Field f) {
        focus = f;
        buf = f.get().get();
        fresh = false;
    }

    /** True right after « + Folder »: the first key typed replaces the default name. */
    private boolean fresh;

    private String shown(Field f, boolean on) {
        boolean blink = on && (System.nanoTime() / 500_000_000L) % 2 == 0;
        return (on ? buf : f.get().get()) + (blink ? "|" : "");
    }

    /** Title-size field without a box: a box only shows on hover / while typing. */
    private void bigField(GuiGraphics g, Field f, float x, float y, float w, String placeholder, int mx, int my, float a) {
        fieldOrder.add(f);
        boolean on = focused(f), hv = inside(mx, my, x, y, w, 19);
        pointer |= hv && !on;
        if (on || hv) Draw.rrect(g, x, y, w, 19, 5, Draw.withAlpha(on ? Theme.ROW_HOVER : Theme.ROW, (on ? 0.95f : 0.6f) * a));
        if (on) Draw.ring(g, x, y, w, 19, 5, Draw.withAlpha(0xFFFFFF, 0.6f * a));
        String t = shown(f, on);
        boolean empty = f.get().get().isEmpty() && !on;
        float sc = 1.15f;
        while (t.length() > 1 && Draw.width(t, sc) > w - 18) t = t.substring(1);
        Draw.text(g, empty ? placeholder : t, x + 4, y + 4.5f, sc, Draw.withAlpha(empty ? Theme.TEXT_MUTED : Theme.TEXT, a));
        if (hv && !on) Draw.icon(g, Icons.PENCIL, x + w - 8, y + 9.5f, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
        hit(x, y, w, 19, () -> focusField(f));
    }

    private void smallField(GuiGraphics g, Field f, float x, float y, float w, float h, String placeholder, String prefix, int mx, int my, float a) {
        fieldOrder.add(f);
        boolean on = focused(f), hv = inside(mx, my, x, y, w, h);
        pointer |= hv && !on;
        Draw.rrect(g, x, y, w, h, 5, Draw.withAlpha(on ? Theme.ROW_HOVER : hv ? Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, 0.5f) : Theme.ROW, 0.95f * a));
        if (on) Draw.ring(g, x, y, w, h, 5, Draw.withAlpha(0xFFFFFF, 0.6f * a));
        float tx = x + 5;
        if (prefix != null) {
            Draw.text(g, prefix, tx, y + h / 2 - 3, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            tx += Draw.width(prefix, 0.72f) + 4;
        }
        String t = shown(f, on);
        boolean empty = f.get().get().isEmpty() && !on;
        while (t.length() > 1 && Draw.width(t, 0.82f) > x + w - 4 - tx) t = t.substring(1);
        Draw.text(g, empty ? placeholder : t, tx, y + h / 2 - 3.2f, 0.82f, Draw.withAlpha(empty ? Theme.TEXT_MUTED : Theme.TEXT, a));
        hit(x, y, w, h, () -> focusField(f));
    }

    /** X / Y / Z on one line + a button that takes the current position. Returns the next y. */
    private float xyz(GuiGraphics g, Waypoint w, boolean second, float x, float y, float colW, int mx, int my, float a) {
        float h = L(16, 20), bw = h, gp = L(3, 5), fw = (colW - bw - 3 * gp) / 3;
        String sfx = second ? "2" : "";
        smallField(g, new Field("x" + sfx, () -> String.valueOf(second ? w.x2 : w.x), v -> {
            if (second) w.x2 = parseInt(v, w.x2);
            else w.x = parseInt(v, w.x);
        }, 9, true), x, y, fw, h, null, "X", mx, my, a);
        smallField(g, new Field("y" + sfx, () -> String.valueOf(second ? w.y2 : w.y), v -> {
            if (second) w.y2 = parseInt(v, w.y2);
            else w.y = parseInt(v, w.y);
        }, 9, true), x + fw + gp, y, fw, h, null, "Y", mx, my, a);
        smallField(g, new Field("z" + sfx, () -> String.valueOf(second ? w.z2 : w.z), v -> {
            if (second) w.z2 = parseInt(v, w.z2);
            else w.z = parseInt(v, w.z);
        }, 9, true), x + 2 * (fw + gp), y, fw, h, null, "Z", mx, my, a);
        float bx = x + colW - bw;
        boolean hv = inside(mx, my, bx, y, bw, h);
        pointer |= hv;
        Draw.rrect(g, bx, y, bw, h, 5, Draw.withAlpha(hv ? 0xFFFFFF : Theme.ROW, 0.95f * a));
        Draw.icon(g, Icons.PIN, bx + bw / 2, y + h / 2, 8, Draw.withAlpha(hv ? 0x000000 : Theme.TEXT, a));
        if (hv) tooltip(g, "Use my position", bx + bw / 2, y - 11, a);
        hit(bx, y, bw, h, () -> {
            if (minecraft.player == null) return;
            BlockPos p = second ? minecraft.player.blockPosition() : minecraft.player.blockPosition().below();
            if (second) {
                w.x2 = p.getX();
                w.y2 = p.getY();
                w.z2 = p.getZ();
            } else {
                w.x = p.getX();
                w.y = p.getY();
                w.z = p.getZ();
                w.dim = minecraft.level.dimension().identifier().toString();
            }
            focus = null;
            changed();
        });
        return y + h;
    }

    private void tooltip(GuiGraphics g, String s, float cx, float y, float a) {
        float tw = Draw.width(s, 0.7f) + 8;
        Draw.rrect(g, cx - tw / 2, y, tw, 10, 4, Draw.withAlpha(0x000000, 0.85f * a));
        Draw.text(g, s, cx - tw / 2 + 4, y + 2.2f, 0.7f, Draw.withAlpha(0xFFFFFF, a));
    }

    /** Folder chips that wrap: No folder, each folder, + New. Returns the next y. */
    private float folderChips(GuiGraphics g, Waypoint w, float x, float y, float colW, int mx, int my, float a) {
        float cx = x, cy = y, h = L(14, 17), gp = L(3, 5);
        List<Waypoint.Folder> fs = Waypoints.FOLDERS;
        for (int i = -1; i <= fs.size(); i++) {
            Waypoint.Folder f = i >= 0 && i < fs.size() ? fs.get(i) : null;
            boolean add = i == fs.size();
            String label = add ? "+ New" : f == null ? "None" : f.name;
            float cw = Draw.width(label, 0.75f) + (f != null ? 17 : 10) + L(0, 6);
            if (cx + cw > x + colW && cx > x) {
                cx = x;
                cy += h + gp;
            }
            String id = f == null ? "" : f.id;
            boolean sel = !add && id.equals(w.folder);
            boolean hv = inside(mx, my, cx, cy, cw, h);
            pointer |= hv && !sel;
            if (sel) Draw.rrect(g, cx, cy, cw, h, h / 2, Draw.withAlpha(0xFFFFFF, a));
            else {
                Draw.rrect(g, cx, cy, cw, h, h / 2, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
                if (add) Draw.ring(g, cx, cy, cw, h, h / 2, Draw.withAlpha(0xFFFFFF, 0.2f * a));
            }
            float tx = cx + 5 + L(0, 3);
            if (f != null) {
                Draw.rrect(g, tx, cy + h / 2 - 2.5f, 5, 5, 2.5f, Draw.withAlpha(f.color, a));
                tx += 7;
            }
            Draw.text(g, label, tx, cy + h / 2 - 3.2f, 0.75f, Draw.withAlpha(sel ? 0x000000 : add ? Theme.TEXT_DIM : Theme.TEXT, a));
            final Waypoint.Folder ff = f;
            hit(cx, cy, cw, h, () -> {
                if (add) {
                    Waypoint.Folder nf = addFolder();
                    w.folder = nf.id;
                } else {
                    w.folder = ff == null ? "" : ff.id;
                    if (ff != null) ff.collapsed = false;
                }
                changed();
            });
            cx += cw + gp;
        }
        return cy + h;
    }

    /** The 5 label styles as small live thumbnails. Returns the next y. */
    private float styles(GuiGraphics g, Waypoint w, float x, float y, float colW, int mx, int my, float a) {
        int n = Waypoint.PRESETS.length;
        float gp = L(3, 6), tw = (colW - (n - 1) * gp) / n, th = L(24, 36);
        int saved = w.preset;
        for (int i = 0; i < n; i++) {
            float tx = x + i * (tw + gp);
            boolean sel = i == saved, hv = inside(mx, my, tx, y, tw, th);
            pointer |= hv && !sel;
            Draw.rrect(g, tx, y, tw, th, 5, Draw.withAlpha(sel ? Theme.ROW_HOVER : hv ? Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, 0.5f) : Theme.ROW, 0.95f * a));
            if (sel) Draw.ring(g, tx, y, tw, th, 5, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            g.enableScissor((int) tx + 1, (int) y + 1, (int) (tx + tw - 1), (int) (y + th - 1));
            w.preset = i;
            Waypoints.drawLabel(g, font, w, tx + tw / 2, y + th / 2 + 7, 24, L(0.5f, 0.6f));
            if (i == Waypoint.NONE) Draw.centered(g, "None", tx + tw / 2, y + th / 2 - 3, 0.6f, Draw.withAlpha(Theme.TEXT_DIM, a));
            g.disableScissor();
            if (hv) tooltip(g, Waypoint.PRESETS[i], tx + tw / 2, y - 11, a);
            final int k = i;
            hit(tx, y, tw, th, () -> {
                w.preset = k;
                changed();
            });
        }
        w.preset = saved;
        return y + th;
    }

    /** Color dots + hex field. Returns the next y. */
    private float colors(GuiGraphics g, Supplier<Integer> get, Consumer<Integer> set, float x, float y, float colW, boolean hex, int mx, int my, float a) {
        int[] cols = WaypointRows.Palette.COLORS;
        // the hex field only shows when there is room for it next to full-size dots
        if (hex && colW < cols.length * 15 + 56) hex = false;
        float hexW = hex ? 50 : 0;
        float gp = L(3, 5), s = Math.min(L(12, 16), (colW - hexW - (hex ? 6 : 0) - (cols.length - 1) * gp) / cols.length);
        int cur = get.get() < 0 ? -1 : get.get() & 0xFFFFFF;
        for (int i = 0; i < cols.length; i++) {
            float sx = x + i * (s + gp);
            boolean hv = inside(mx, my, sx, y, s, s);
            pointer |= hv;
            if (cols[i] == cur) Draw.ring(g, sx - 2, y - 2, s + 4, s + 4, (s + 4) / 2, Draw.withAlpha(0xFFFFFF, 0.9f * a));
            Draw.rrect(g, sx, y, s, s, s / 2, Draw.withAlpha(cols[i], a));
            if (hv && cols[i] != cur) Draw.ring(g, sx, y, s, s, s / 2, Draw.withAlpha(0xFFFFFF, 0.5f * a));
            final int c = cols[i];
            hit(sx, y, s, s, () -> {
                set.accept(c);
                changed();
            });
        }
        if (hex) {
            float hx = x + colW - hexW;
            smallField(g, new Field("hex", () -> get.get() < 0 ? "" : String.format(Locale.ROOT, "%06X", get.get() & 0xFFFFFF), v -> {
                String t = v.replace("#", "").trim();
                if (t.length() == 6) {
                    try {
                        set.accept(Integer.parseInt(t, 16));
                    } catch (NumberFormatException ignored) {
                        // keep the old color until the code is valid
                    }
                }
            }, 7, false), hx, y - 1.5f, hexW, s + 3, null, "#", mx, my, a);
        }
        return y + s;
    }

    /** Icon slot (click: pick an item) + kind switch + "held item". Returns the next y. */
    private float icon(GuiGraphics g, Waypoint w, float x, float y, float colW, int mx, int my, float a) {
        float s = L(20, 24);
        boolean hv = inside(mx, my, x, y, s, s);
        pointer |= hv;
        Draw.rrect(g, x, y, s, s, 5, Draw.withAlpha(hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
        Draw.ring(g, x, y, s, s, 5, Draw.withAlpha(0xFFFFFF, (hv ? 0.3f : 0.14f) * a));
        ItemStack st = Waypoints.iconStack(w);
        if (w.iconType == 1 && !st.isEmpty()) g.renderItem(st, Math.round(x + s / 2 - 8), Math.round(y + s / 2 - 8));
        else if (w.iconType == 2) Draw.centered(g, w.name.isEmpty() ? "?" : w.name.substring(0, 1).toUpperCase(), x + s / 2, y + 6.5f, 0.9f, Draw.withAlpha(Theme.TEXT, a));
        else Draw.rrect(g, x + s / 2 - 1.5f, y + s / 2 - 1.5f, 3, 3, 1.5f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        if (hv) tooltip(g, st.isEmpty() ? "Pick an item" : st.getHoverName().getString(), x + s / 2, y - 11, a);
        hit(x, y, s, s, () -> minecraft.setScreen(new ItemPickerScreen(this, w.icon, v -> {
            w.icon = v;
            w.iconType = 1;
            changed();
        })));
        // kind: none / item / initial, as a small segmented switch
        String[] kinds = {"None", "Item", "Aa"};
        float kx = x + s + L(6, 8), kh = L(14, 17), ky = y + (s - kh) / 2;
        float kw = 0;
        for (String k : kinds) kw += Draw.width(k, 0.72f) + 10;
        Draw.rrect(g, kx, ky, kw + 2, kh, kh / 2, Draw.withAlpha(Theme.ROW, 0.9f * a));
        float cx = kx + 1;
        for (int i = 0; i < kinds.length; i++) {
            float cw = Draw.width(kinds[i], 0.72f) + 10;
            boolean sel = w.iconType == i, h2 = inside(mx, my, cx, ky, cw, kh);
            pointer |= h2 && !sel;
            if (sel) Draw.rrect(g, cx, ky + 1, cw, kh - 2, (kh - 2) / 2, Draw.withAlpha(0xFFFFFF, a));
            Draw.text(g, kinds[i], cx + 5, ky + kh / 2 - 3.1f, 0.72f, Draw.withAlpha(sel ? 0x000000 : Theme.TEXT_DIM, a));
            final int k = i;
            hit(cx, ky, cw, kh, () -> {
                w.iconType = k;
                changed();
            });
            cx += cw;
        }
        // take the item in hand
        float hx = kx + kw + L(8, 10), hw = kh + 2;
        if (hx + hw <= x + colW) {
            boolean h3 = inside(mx, my, hx, ky - 1, hw, kh + 2);
            pointer |= h3;
            Draw.rrect(g, hx, ky - 1, hw, kh + 2, 5, Draw.withAlpha(h3 ? Theme.ROW_HOVER : Theme.ROW, 0.9f * a));
            Draw.icon(g, Icons.BAG, hx + hw / 2, ky + kh / 2, 8, Draw.withAlpha(Theme.TEXT_DIM, a));
            if (h3) tooltip(g, "Use the item in my hand", hx + hw / 2, ky - 12, a);
            hit(hx, ky - 1, hw, kh + 2, () -> {
                if (minecraft.player == null) return;
                ItemStack h = minecraft.player.getMainHandItem();
                if (h.isEmpty()) return;
                w.icon = BuiltInRegistries.ITEM.getKey(h.getItem()).toString();
                w.iconType = 1;
                changed();
            });
        }
        return y + s;
    }

    /** Toggle chip: icon + label, filled when on. Returns its width. */
    private float chip(GuiGraphics g, String icon, String label, boolean on, float x, float y, int mx, int my, float a, Runnable toggle) {
        float h = L(15, 18), w = Draw.width(label, 0.75f) + L(22, 28);
        boolean hv = inside(mx, my, x, y, w, h);
        pointer |= hv;
        Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(on ? 0xFFFFFF : hv ? Theme.ROW_HOVER : Theme.ROW, (on ? 1f : 0.9f) * a));
        if (!on) Draw.ring(g, x, y, w, h, h / 2, Draw.withAlpha(0xFFFFFF, 0.1f * a));
        float ix = x + L(9, 11);
        Draw.icon(g, icon, ix, y + h / 2, 7, Draw.withAlpha(on ? 0x000000 : Theme.TEXT_DIM, a));
        Draw.text(g, label, ix + 7, y + h / 2 - 3.2f, 0.75f, Draw.withAlpha(on ? 0x000000 : Theme.TEXT_DIM, a));
        hit(x, y, w, h, () -> {
            toggle.run();
            changed();
        });
        return w;
    }

    /** Carte de section (Label, Highlight) : fond légèrement relevé, fin contour. */
    private static void section(GuiGraphics g, float x, float y, float w, float h, float a) {
        Draw.rrect(g, x, y, w, h, 7, Draw.withAlpha(0xFFFFFF, 0.035f * a));
        Draw.ring(g, x, y, w, h, 7, Draw.withAlpha(0xFFFFFF, 0.07f * a));
    }

    /** En-tête de section : titre à gauche, interrupteur à droite. */
    private void sectionHead(GuiGraphics g, String title, boolean on, float x, float y, float w, int mx, int my, float a, Runnable toggle) {
        Draw.text(g, title, x, y + 1.5f, 0.85f, Draw.withAlpha(Theme.TEXT, a));
        if (toggle != null) switchAt(g, on, x + w - 20, y, mx, my, a, toggle);
    }

    private void switchAt(GuiGraphics g, boolean on, float x, float y, int mx, int my, float a, Runnable toggle) {
        boolean hv = !inert && inside(mx, my, x - 2, y - 2, 24, 14.5f);
        pointer |= hv;
        Draw.toggle(g, x, y, on ? 1 : 0, 0, a);
        hit(x - 2, y - 2, 24, 14.5f, () -> {
            toggle.run();
            changed();
        });
    }

    /** Couleurs : pastilles + puce « # » qui bascule la ligne en champ hexadécimal. */
    private boolean hexEdit;

    private void colorRow(GuiGraphics g, Waypoint w, float x, float y, float colW, int mx, int my, float a) {
        float s = L(10, 13), chipW = 18;
        if (hexEdit && (focus == null || !focus.key().equals("hex"))) hexEdit = false;
        if (hexEdit) {
            // pastille de la couleur en cours + champ sur le reste de la ligne (Entrée ou clic ailleurs : retour aux pastilles)
            Draw.rrect(g, x, y - 1.5f, s + 3, s + 3, (s + 3) / 2, Draw.withAlpha(w.color, a));
            smallField(g, focus, x + s + 8, y - 1.5f, colW - s - 8, s + 3, null, "#", mx, my, a);
            return;
        }
        int[] cols = WaypointRows.Palette.COLORS;
        float gp = Math.min(L(3, 5), (colW - chipW - 4 - cols.length * 8) / (cols.length - 1));
        float d = Math.min(s, (colW - chipW - 4 - (cols.length - 1) * gp) / cols.length);
        colors(g, () -> w.color, v -> w.color = v, x, y + (s - d) / 2, colW - chipW - 4, false, mx, my, a);
        float cx = x + colW - chipW;
        boolean known = false;
        for (int c : cols) known |= c == (w.color & 0xFFFFFF);
        boolean hv = !inert && inside(mx, my, cx, y - 1.5f, chipW, s + 3);
        pointer |= hv;
        Draw.rrect(g, cx, y - 1.5f, chipW, s + 3, (s + 3) / 2, Draw.withAlpha(known ? (hv ? Theme.ROW_HOVER : Theme.ROW) : w.color, a));
        if (!known) Draw.ring(g, cx - 2, y - 3.5f, chipW + 4, s + 7, (s + 7) / 2, Draw.withAlpha(0xFFFFFF, 0.9f * a));
        Draw.centered(g, "#", cx + chipW / 2, y + s / 2 - 3, 0.75f, Draw.withAlpha(known ? Theme.TEXT_DIM : Waypoints.contrast(w.color), a));
        if (hv) tooltip(g, "Custom color", cx + chipW / 2, y - 13, a);
        hit(cx, y - 1.5f, chipW, s + 3, () -> {
            hexEdit = true;
            focusField(new Field("hex", () -> String.format(Locale.ROOT, "%06X", w.color & 0xFFFFFF), v -> {
                String t = v.replace("#", "").trim();
                if (t.length() == 6) {
                    try {
                        w.color = Integer.parseInt(t, 16);
                    } catch (NumberFormatException ignored) {
                        // garde l'ancienne couleur tant que le code n'est pas valide
                    }
                }
            }, 7, false));
        });
    }

    // ---- liste déroulante des styles : bouton dans la carte, menu dessiné par-dessus tout en fin de frame
    private boolean styleOpen, styleWasOpen;
    private Waypoint styleFor;
    private float styleX, styleY, styleW, styleH;

    private void styleDropdown(GuiGraphics g, Waypoint w, float x, float y, float wd, float h, int mx, int my, float a) {
        boolean hv = !inert && inside(mx, my, x, y, wd, h);
        pointer |= hv;
        boolean open = styleOpen && styleFor == w;
        Draw.rrect(g, x, y, wd, h, 5, Draw.withAlpha(open || hv ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
        if (open) Draw.ring(g, x, y, wd, h, 5, Draw.withAlpha(0xFFFFFF, 0.5f * a));
        Draw.text(g, "Style", x + 6, y + h / 2 - 3, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        String name = Waypoint.PRESETS[Math.max(0, Math.min(Waypoint.PRESETS.length - 1, w.preset))];
        Draw.text(g, name, x + 10 + Draw.width("Style", 0.72f), y + h / 2 - 3.2f, 0.8f, Draw.withAlpha(Theme.TEXT, a));
        g.pose().pushMatrix();
        g.pose().translate(x + wd - 8, y + h / 2);
        if (open) g.pose().rotate((float) Math.PI);
        Draw.icon(g, Icons.CARET_DOWN, 0, 0, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
        g.pose().popMatrix();
        styleX = x;
        styleY = y;
        styleW = wd;
        styleH = h;
        hit(x, y, wd, h, () -> {
            styleOpen = !styleWasOpen;
            styleFor = w;
        });
    }

    /** Menu des styles : une ligne par style avec son aperçu réel. */
    private void stylePopover(GuiGraphics g, int mx, int my, float a) {
        if (!styleOpen || !(selected instanceof Waypoint w) || styleFor != w || !multi.isEmpty()) {
            styleOpen = false;
            return;
        }
        int n = Waypoint.PRESETS.length;
        float rh = 22, pw = Math.max(styleW, 150), ph = n * rh + 6;
        float px = Math.min(styleX, wx + ww - 8 - pw), py = styleY + styleH + 3;
        if (py + ph > wy + wh - 6) py = styleY - 3 - ph;
        Draw.glow(g, px, py + 3, pw, ph, 10, Draw.withAlpha(0x000000, 0.5f * a));
        Draw.rrect(g, px, py, pw, ph, 7, Draw.withAlpha(0x1A1A1A, 0.99f * a));
        Draw.ring(g, px, py, pw, ph, 7, Draw.withAlpha(0xFFFFFF, 0.12f * a));
        int saved = w.preset;
        for (int i = 0; i < n; i++) {
            float ry = py + 3 + i * rh;
            boolean sel = i == saved, hv = inside(mx, my, px + 3, ry, pw - 6, rh);
            pointer |= hv;
            if (sel || hv) Draw.rrect(g, px + 3, ry, pw - 6, rh, 5, Draw.withAlpha(sel ? Theme.ROW_HOVER : Theme.ROW, a));
            float tx = px + 7, tw = 62, th = rh - 4;
            Draw.rrect(g, tx, ry + 2, tw, th, 4, Draw.withAlpha(0x2A2F38, a));
            g.enableScissor((int) tx + 1, (int) ry + 3, (int) (tx + tw - 1), (int) (ry + 2 + th - 1));
            w.preset = i;
            Waypoints.drawLabel(g, font, w, tx + tw / 2, ry + 2 + th / 2 + 6, 24, 0.55f);
            g.disableScissor();
            Draw.text(g, Waypoint.PRESETS[i], tx + tw + 8, ry + rh / 2 - 3.2f, 0.8f, Draw.withAlpha(sel ? Theme.TEXT : Theme.TEXT_DIM, a));
            if (sel) Draw.icon(g, Icons.CHECK, px + pw - 12, ry + rh / 2, 7, Draw.withAlpha(Theme.TEXT, a));
            final int k = i;
            hit(px + 3, ry, pw - 6, rh, () -> {
                w.preset = k;
                styleOpen = false;
                changed();
            });
        }
        w.preset = saved;
        // un clic à côté ferme le menu sans rien déclencher dessous
        hit(px, py, pw, ph, () -> {});
    }

    /** Slider en deux lignes (libellé + valeur, puis piste pleine largeur) pour les colonnes étroites. */
    private void sliderStack(GuiGraphics g, String label, float v, DoubleConsumer set, float x, float y, float w, int mx, int my, float a) {
        Draw.text(g, label, x, y, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        String t = v < 0.01f ? "None" : Math.round(v * 100) + "%";
        Draw.text(g, t, x + w - Draw.width(t, 0.7f), y, 0.7f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float ty = y + 10;
        boolean hv = !inert && inside(mx, my, x - 3, ty - 4, w + 6, 11);
        pointer |= hv;
        Draw.rrect(g, x, ty + 1.5f, w, 2, 1, Draw.withAlpha(Theme.ROW_HOVER, a));
        Draw.rrect(g, x, ty + 1.5f, Math.max(0, (w - 8) * v + 4), 2, 1, Draw.withAlpha(Theme.accent(), a));
        float k = x + (w - 8) * v;
        Draw.rrect(g, k, ty - 1.5f, 8, 8, 4, Draw.withAlpha(hv ? 0xFFFFFF : 0xE6E4F0, a));
        hit(x - 3, ty - 4, w + 6, 11, () -> {
            slide = set;
            slideX = x + 4;
            slideW = w - 8;
        });
    }

    /** Compact slider: label, thin track, value. Drag anywhere on it. */
    private void slider(GuiGraphics g, String label, float v, DoubleConsumer set, float x, float y, float w, int mx, int my, float a) {
        float lw0 = 38, vw = 26, tx = x + lw0, tw = w - lw0 - vw;
        Draw.text(g, label, x, y + 2, 0.72f, Draw.withAlpha(Theme.TEXT_DIM, a));
        boolean hv = inside(mx, my, tx - 3, y - 2, tw + 6, 12);
        pointer |= hv;
        Draw.rrect(g, tx, y + 4, tw, 2, 1, Draw.withAlpha(Theme.ROW_HOVER, a));
        Draw.rrect(g, tx, y + 4, tw * v, 2, 1, Draw.withAlpha(Theme.accent(), a));
        float k = tx + tw * v;
        Draw.rrect(g, k - 4, y + 1, 8, 8, 4, Draw.withAlpha(hv ? 0xFFFFFF : 0xE6E4F0, a));
        String t = v < 0.01f ? "None" : Math.round(v * 100) + "%";
        Draw.text(g, t, x + w - Draw.width(t, 0.7f), y + 2, 0.7f, Draw.withAlpha(Theme.TEXT_DIM, a));
        hit(tx - 3, y - 2, tw + 6, 12, () -> {
            slide = set;
            slideX = tx;
            slideW = tw;
        });
    }

    private static String dimName(String dim) {
        return switch (dim) {
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "End";
            default -> dim;
        };
    }

    /** Action button (primary = accent, danger = red). Remembered for the click. */
    private void action(GuiGraphics g, String label, float x, float y, float w, float h, boolean primary, boolean danger,
                        int mx, int my, float a, Runnable run) {
        boolean hv = inside(mx, my, x, y, w, h);
        pointer |= hv;
        // DA : principal = pilule blanche, texte noir ; secondaire = pilule grise au fin contour ; danger = rouge sombre
        int fill = primary ? (hv ? 0xDADADA : 0xFFFFFF) : danger ? (hv ? 0x8A2A2A : 0x4A2226) : hv ? 0x333333 : 0x272727;
        Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(fill, a));
        if (!primary) Draw.ring(g, x, y, w, h, h / 2, Draw.withAlpha(danger ? 0xE8473E : 0xFFFFFF, (danger ? 0.4f : 0.14f + 0.16f * (hv ? 1 : 0)) * a));
        float sc = Math.min(0.85f, (w - 8) / Math.max(1, Draw.width(label, 1f)));
        Draw.centered(g, label, x + w / 2, y + h / 2 - 3.3f, sc, Draw.withAlpha(primary ? 0x000000 : danger ? 0xFFC9C9 : Theme.TEXT, a));
        hit(x, y, w, h, run);
    }

    /** Dev: selects several waypoints at once. */
    public void debugMulti(java.util.Collection<Waypoint> ws) {
        select(null);
        multi.addAll(ws);
    }

    /** Dev: opens the share bar of the selected waypoint. */
    public void debugShare() {
        sharing = true;
    }

    /** Dev: opens the style menu of the selected waypoint. */
    public void debugStyleMenu() {
        styleOpen = true;
        styleFor = selected instanceof Waypoint w ? w : null;
    }

    /** Dev: selects an item. */
    public void debugSelect(Object o) {
        creating = null;
        select(o);
    }

    /** New waypoint, in the folder you are working in (selected folder, or the selected waypoint's). */
    private void newWaypoint() {
        if (minecraft.player == null) return;
        String folder = selected instanceof Waypoint.Folder f ? f.id : selected instanceof Waypoint w ? w.folder : "";
        creating = Waypoints.create(minecraft);
        creating.folder = folder == null ? "" : folder;
        select(creating);
    }

    private Waypoint.Folder addFolder() {
        Waypoint.Folder f = new Waypoint.Folder();
        f.name = "Folder " + (Waypoints.FOLDERS.size() + 1);
        f.color = WaypointRows.Palette.COLORS[(Waypoints.FOLDERS.size() + 4) % WaypointRows.Palette.COLORS.length];
        Waypoints.FOLDERS.add(f);
        Waypoints.save();
        return f;
    }

    /** New folder: the name field is focused and the first key typed replaces the default name. */
    private void focusName() {
        if (selected instanceof Waypoint.Folder f) {
            focus = new Field("name", () -> f.name, v -> f.name = v, 32, false);
            buf = f.name;
            fresh = true;
        }
    }

    // ===================================================================== input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean dbl) {
        double mx = event.x(), my = event.y();
        if (event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseClicked(event, dbl);
        if (inside(mx, my, wx + ww - 22, wy + 6, 16, 16)) {
            onClose();
            return true;
        }
        Field before = focus;
        focus = null;
        styleWasOpen = styleOpen;
        styleOpen = false;
        // last drawn first: tooltips and overlapping chips on top win
        for (int i = actionRects.size() - 1; i >= 0; i--) {
            float[] r = actionRects.get(i);
            if (inside(mx, my, r[0], r[1], r[2], r[3])) {
                actionRuns.get(i).run();
                if (!multi.isEmpty()) syncBulk();
                if (focus == null || before == null || !focus.key().equals(before.key())) click(1f);
                if (slide != null) slideTo(mx);
                return true;
            }
        }
        searchFocus = inside(mx, my, lx + 5, ly + 5, lw - 10, 16);
        if (searchFocus) return true;
        float pw = (lw - 10 - 3 * 3) / 4;
        for (int i = 0; i < DIMS.length; i++) {
            if (inside(mx, my, lx + 5 + i * (pw + 3), ly + 25, pw, 13)) {
                dimFilter = i;
                click(1.1f);
                return true;
            }
        }
        float listY = ly + 43, listH = lh - 43 - 26;
        if (inside(mx, my, lx, listY, lw, listH)) {
            for (Line l : lines) {
                float ry = listY + l.y() - scroll;
                if (my < ry || my >= ry + l.h()) continue;
                float eyeX = lx + 4 + lw - 8 - 10;
                boolean eye = mx >= eyeX - 8;
                if (l.item() instanceof Waypoint.Folder f) {
                    if (eye) f.visible = !f.visible;
                    else if (mx < lx + 4 + 10 || selected == f || dbl) f.collapsed = !f.collapsed;
                    else select(f);
                } else if (l.item() instanceof Waypoint w) {
                    if (eye) w.visible = !w.visible;
                    else if (shift() && (lastClicked != null || selected instanceof Waypoint)) {
                        // range from the last clicked waypoint
                        Waypoint from = lastClicked != null ? lastClicked : (Waypoint) selected;
                        if (multi.isEmpty() && selected instanceof Waypoint sw) multi.add(sw);
                        creating = null;
                        addRange(from, w);
                        lastClicked = w;
                    } else if (ctrl() || !multi.isEmpty()) {
                        // selection mode: a click checks / unchecks
                        if (multi.isEmpty() && selected instanceof Waypoint sw && sw != w) multi.add(sw);
                        creating = null;
                        if (multi.contains(w)) pendingToggle = w;
                        else multi.add(w);
                        press(w, mx, my);
                    } else {
                        if (w != selected) creating = null;
                        select(w);
                        press(w, mx, my);
                    }
                }
                if (eye || l.item() instanceof Waypoint.Folder) Waypoints.save(); // visibility / folding: selecting writes nothing
                click(1.05f);
                return true;
            }
            return true;
        }
        return super.mouseClicked(event, dbl);
    }

    /** Press on a waypoint row: may become a drag (moves) or a long press (selection sweep). */
    private void press(Waypoint w, double mx, double my) {
        lastClicked = w;
        drag = w;
        pressWp = w;
        pressAt = System.currentTimeMillis();
        dragX = mx;
        dragY = my;
        dragging = false;
    }

    private void slideTo(double mx) {
        slide.accept(Math.max(0, Math.min(1, Math.round((mx - slideX) / slideW * 20) / 20.0)));
        if (!multi.isEmpty()) syncBulk();
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (slide != null) {
            slideTo(event.x());
            return true;
        }
        if (sweeping) return true;
        if (drag != null) {
            if (!dragging && Math.hypot(event.x() - dragX, event.y() - dragY) > 4) {
                pressWp = null; // moved: it is a drag, not a long press
                if (!Waypoints.FOLDERS.isEmpty()) dragging = true;
            }
            if (dragging) return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        pressWp = null;
        if (pendingToggle != null) {
            Waypoint t = pendingToggle;
            pendingToggle = null;
            if (!dragging && !sweeping) {
                multi.remove(t);
                if (multi.isEmpty()) select(t);
                drag = null;
                return true;
            }
        }
        if (sweeping) {
            sweeping = false;
            drag = null;
            return true;
        }
        if (slide != null) {
            slide = null;
            changed();
            return true;
        }
        if (dragging && drag != null) {
            float listY = ly + 43;
            for (Line l : lines) {
                float ry = listY + l.y() - scroll;
                if (event.y() < ry || event.y() >= ry + l.h() || !inside(event.x(), event.y(), lx, ry, lw, l.h())) continue;
                String to = dropFolder(l);
                // dragging one of the selected waypoints moves the whole selection
                List<Waypoint> moving = multi.contains(drag) ? new ArrayList<>(multi) : List.of(drag);
                if (to != null && moving.stream().anyMatch(q -> !q.folder.equals(to))) {
                    for (Waypoint q : moving) q.folder = to;
                    Waypoint.Folder f = Waypoints.folder(to);
                    if (f != null) f.collapsed = false;
                    Waypoints.save();
                    click(1.3f);
                }
                break;
            }
            drag = null;
            dragging = false;
            return true;
        }
        drag = null;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (inside(mx, my, lx, ly, lw, lh)) scrollTarget -= (float) sy * 30;
        else if (inside(mx, my, ex, ey, ew, eh) && cardMax > 0) cardScroll = Math.max(0, Math.min(cardMax, cardScroll - (float) sy * 20));
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (!event.isAllowedChatCharacter()) return super.charTyped(event);
        String c = event.codepointAsString();
        if (searchFocus) {
            if (search.length() < 32) search += c;
            return true;
        }
        if (focus != null) {
            if (focus.numeric() && !c.matches("[0-9-]")) return true;
            if (fresh) {
                buf = "";
                fresh = false;
            }
            if (buf.length() < focus.max()) {
                buf += c;
                focus.set().accept(buf);
                changed();
            }
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int k = event.key();
        if (searchFocus) {
            if (k == GLFW.GLFW_KEY_BACKSPACE && !search.isEmpty()) search = search.substring(0, search.length() - 1);
            else if (k == GLFW.GLFW_KEY_ESCAPE || k == GLFW.GLFW_KEY_ENTER) searchFocus = false;
            return true;
        }
        if (focus != null) {
            if (k == GLFW.GLFW_KEY_BACKSPACE) {
                if (fresh) {
                    buf = "";
                    fresh = false;
                } else if (!buf.isEmpty()) buf = buf.substring(0, buf.length() - 1);
                focus.set().accept(buf);
                changed();
            } else if (focus.key().equals("share") && (k == GLFW.GLFW_KEY_TAB || k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER)
                    && (k == GLFW.GLFW_KEY_TAB ? shareGuess() != null : !buf.isBlank()) && selected instanceof Waypoint sw) {
                String guess = shareGuess();
                if (k == GLFW.GLFW_KEY_TAB) {
                    buf = guess;
                    shareTo = guess;
                } else {
                    focus = null;
                    sendTo(sw);
                }
            } else if (k == GLFW.GLFW_KEY_TAB) {
                // next field (Shift: previous), as in a form
                int i = 0;
                for (int j = 0; j < fieldOrder.size(); j++) if (fieldOrder.get(j).key().equals(focus.key())) i = j;
                int n = fieldOrder.size();
                if (n > 0) focusField(fieldOrder.get(((i + ((event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 ? -1 : 1)) % n + n) % n));
            } else if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER || k == GLFW.GLFW_KEY_ESCAPE) {
                focus = null;
                changed();
            }
            return true;
        }
        if (k == GLFW.GLFW_KEY_ESCAPE && styleOpen) {
            styleOpen = false;
            return true;
        }
        if (k == GLFW.GLFW_KEY_ESCAPE) {
            if (!multi.isEmpty()) { // first Esc leaves the selection
                multi.clear();
                selected = null;
                return true;
            }
            onClose();
            return true;
        }
        // Ctrl+A: select every waypoint shown in the list
        if (k == GLFW.GLFW_KEY_A && (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0 && !lines.isEmpty()) {
            creating = null;
            multi.addAll(shownWaypoints());
            return true;
        }
        // T: téléporte pile au-dessus du waypoint sélectionné (opérateurs seulement)
        if (k == GLFW.GLFW_KEY_T && event.modifiers() == 0 && multi.isEmpty() && selected instanceof Waypoint w && w != creating) {
            if (!WaypointShare.canTeleport()) {
                gg.aurora.ui.Toasts.push(Icons.INFO, "Teleport", "You need to be an operator", false);
                return true;
            }
            Waypoints.save();
            WaypointShare.teleport(w);
            minecraft.setScreen(null);
            return true;
        }
        // Ctrl+V: import a waypoint code from the clipboard
        if (k == GLFW.GLFW_KEY_V && (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0) {
            WaypointShare.importClipboard(parent);
            return true;
        }
        // Ctrl+F: search
        if (k == GLFW.GLFW_KEY_F && (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0) {
            searchFocus = true;
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        Waypoints.save();
        Waypoints.flush();
        minecraft.setScreen(parent);
    }
}
