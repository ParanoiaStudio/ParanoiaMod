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
 * name and preview on top, position and folder on the left, style, color and editor.icon on the right,
 * display toggles below, actions at the bottom.
 */
public class WaypointsScreen extends Screen {
    private static final String[] DIMS = {"All", "World", "Nether", "End"};
    private static final String[] DIM_IDS = {"", "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"};
    private static final float ROW_H = 22, FOLDER_H = 18;
    /** List line for the waypoints outside any folder (also a drop target). */
    private static final Object NO_FOLDER = new Object();
    /** Editor page: templates, Xaero import, clear. */
    static final Object TOOLS = new Object();
    List<java.nio.file.Path> xaeroWorlds = List.of();
    long confirmClearUntil, confirmUngroupUntil;
    int confirmTemplate = -1;
    long confirmTemplateUntil;

    private final Screen parent;
    /** Waypoint being created (not in the list yet), or null. */
    Waypoint creating;
    Object selected;
    private final Spring open = new Spring(0, 160, 0.85f);
    private long last = System.nanoTime();
    private float dt;
    boolean pointer;
    private String search = "";
    private boolean searchFocus;
    private int dimFilter;
    float scroll, scrollTarget;
    // drag & drop of a waypoint onto a folder
    private Waypoint drag;
    private double dragX, dragY;
    private boolean dragging;

    // ---- editor: inline text fields
    record Field(String key, Supplier<String> get, Consumer<String> set, int max, boolean numeric) {}

    Field focus;
    String buf = "";
    /** Fields drawn this frame, in Tab order. */
    final List<Field> fieldOrder = new ArrayList<>();
    // ---- editor: slider being dragged
    DoubleConsumer slide;
    float slideX, slideW;

    // ---- multi-selection: long press + sweep, Ctrl / Shift + click
    final java.util.LinkedHashSet<Waypoint> multi = new java.util.LinkedHashSet<>();
    java.util.Set<Waypoint> sweepBase = new java.util.HashSet<>();
    private Waypoint pressWp, lastClicked;
    /** Checked row pressed in selection mode: unchecked on release, unless it was dragged or swept. */
    private Waypoint pendingToggle;
    private long pressAt;
    private boolean sweeping;
    private int sweepAnchor = -1;
    private static final long HOLD_MS = 350;
    /** Group editing: the card edits this stand-in, changes are copied to every selected waypoint. */
    Waypoint proxy, snap;

    record Line(Object item, int depth, float y, float h) {}

    final List<Line> lines = new ArrayList<>();
    float wx, wy, ww, wh, lx, ly, lw, lh, ex, ey, ew, eh;
    /** Clickable areas of this frame (buttons, chips, swatches, fields). */
    final List<float[]> actionRects = new ArrayList<>();
    final List<Runnable> actionRuns = new ArrayList<>();
    /** Right panel: the card that edits the selection (one waypoint, a group, or a folder). */
    final WaypointEditor editor = new WaypointEditor(this);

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

    // ---- menu size (Settings.wpMenuScale): laid out in a zoomed space, mouse brought back into it (as SubScreen)
    private float zoom = 1;
    private int realW = -1, realH = -1, zoomedW = -1, zoomedH = -1;

    @Override
    protected void init() {
        if (width != zoomedW || height != zoomedH) {
            realW = width;
            realH = height;
        }
        zoom = Math.max(0.5f, Math.min(2f, Settings.wpMenuScale));
        width = zoomedW = Math.round(realW / zoom);
        height = zoomedH = Math.round(realH / zoom);
    }

    private MouseButtonEvent unzoom(MouseButtonEvent e) {
        return zoom == 1 ? e : new MouseButtonEvent(e.x() / zoom, e.y() / zoom, e.buttonInfo());
    }

    void click(float pitch) {
        if (Settings.sounds) minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.3f));
    }

    static boolean inside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    void select(Object o) {
        selected = o;
        if (o == TOOLS) xaeroWorlds = XaeroImport.worlds();
        confirmClearUntil = 0;
        confirmUngroupUntil = 0;
        confirmTemplate = -1;
        editor.confirmDeleteUntil = 0;
        focus = null;
        editor.sharing = false;
        editor.cardScroll = 0;
        editor.styleOpen = false;
        editor.hexEdit = false;
        multi.clear();
    }

    void changed() {
        if (!multi.isEmpty()) {
            syncBulk();
            return;
        }
        if (creating == null || selected != creating) WaypointStore.save();
    }

    /** Copies what was changed on the group card to every selected waypoint. */
    private void syncBulk() {
        if (proxy == null || snap == null || multi.isEmpty()) return;
        boolean any = false;
        for (Waypoint w : multi) {
            if (!proxy.folder.equals(snap.folder)) w.folder = proxy.folder;
            if (proxy.preset != snap.preset && proxy.preset >= 0) w.preset = proxy.preset;
            if (!proxy.style.equals(snap.style) && !proxy.style.equals("\u0000")) w.style = proxy.style;
            if (proxy.locked != snap.locked) w.locked = proxy.locked;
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
        if (any) WaypointStore.save();
    }

    /** Waypoints of the list in display order (only what the search / filter shows). */
    List<Waypoint> shownWaypoints() {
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
            editor.sharing = false;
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

    static int parseInt(String s, int def) {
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
        for (Waypoint w : WaypointStore.LIST) if (w.folder.equals(f.id) && matches(w)) n++;
        return n;
    }

    /** List order from Settings.wpSort: manual, name, distance (other dimensions last), newest first. */
    private List<Waypoint> sorted() {
        List<Waypoint> r = new ArrayList<>(WaypointStore.LIST);
        switch (Settings.wpSort) {
            case 1 -> r.sort(java.util.Comparator.comparing(w -> w.name.toLowerCase(Locale.ROOT)));
            case 2 -> r.sort(java.util.Comparator.comparingDouble(w -> {
                double d = distance(w);
                return d < 0 ? Double.MAX_VALUE : d;
            }));
            case 3 -> java.util.Collections.reverse(r);
            default -> {
            }
        }
        return r;
    }

    private void rebuild(float top) {
        lines.clear();
        float y = top;
        List<Waypoint> order = sorted();
        for (Waypoint.Folder f : WaypointStore.FOLDERS) {
            lines.add(new Line(f, 0, y, FOLDER_H));
            y += FOLDER_H;
            if (f.collapsed) continue;
            for (Waypoint w : order) {
                if (w.folder.equals(f.id) && matches(w)) {
                    lines.add(new Line(w, 1, y, ROW_H));
                    y += ROW_H;
                }
            }
        }
        boolean header = !WaypointStore.FOLDERS.isEmpty();
        boolean any = false;
        for (Waypoint w : order) {
            if (WaypointStore.folder(w.folder) != null || !matches(w)) continue;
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

    double distance(Waypoint w) {
        if (minecraft.player == null || minecraft.level == null) return -1;
        if (!w.dim.equals(minecraft.level.dimension().identifier().toString())) return -1;
        return Math.sqrt(minecraft.player.distanceToSqr((w.minX() + w.maxX() + 1) / 2.0, (w.minY() + w.maxY() + 1) / 2.0, (w.minZ() + w.maxZ() + 1) / 2.0));
    }

    // ===================================================================== rendering

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        g.pose().pushMatrix();
        g.pose().scale(zoom, zoom);
        renderZoomed(g, Math.round(mx / zoom), Math.round(my / zoom));
        g.pose().popMatrix();
    }

    private void renderZoomed(GuiGraphics g, int mx, int my) {
        long now = System.nanoTime();
        float raw = Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        dt = Settings.anim() ? raw * Settings.animFactor() : raw;
        if (Settings.wpMenuAnim) open.update(dt, 1);
        else open.set(1);
        float a = Draw.clamp01(open.value);
        pointer = false;
        actionRects.clear();
        actionRuns.clear();
        g.fill(0, 0, width, height, Draw.withAlpha(0x000000, Settings.wpMenuDim * a));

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
        String sub = WaypointStore.LIST.size() + " here  ·  " + key(Waypoints.openKey) + ": open  ·  " + key(Waypoints.addKey) + ": add at the aimed block";
        Draw.text(g, sub, wx + 20 + Draw.width(Draw.title("Waypoints"), 0.42f), wy + 11, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float cx = wx + ww - 22, cy = wy + 6;
        float iw = Draw.width("Import code", 0.65f);
        editor.link(g, "Import code", cx - 12 - iw, cy + 5, mx, my, a, () -> WaypointShare.importClipboard(parent));
        int tn = Templates.all().size();
        String tl = tn > 0 ? "Templates · " + tn : "Templates";
        float tw0 = Draw.width(tl, 0.75f) + editor.L(22, 28);
        editor.chip(g, Icons.LAYERS, tl, selected == TOOLS, cx - 24 - iw - tw0, cy, mx, my, a, () -> {
            creating = null;
            select(TOOLS);
        });
        boolean chv = inside(mx, my, cx, cy, 16, 16);
        pointer |= chv;
        Draw.rrect(g, cx, cy, 16, 16, 8, Draw.withAlpha(chv ? 0xFFFFFF : 0x272727, a));
        Draw.centered(g, "×", cx + 8, cy + 3.5f, 1f, Draw.withAlpha(chv ? 0x000000 : Theme.TEXT, a));

        renderList(g, mx, my, a, now);
        editor.renderEditor(g, mx, my, a);
        editor.stylePopover(g, mx, my, a);
        editor.selectionBar(g, mx, my, a);
        if (dragging && drag != null) {
            String n = drag.name;
            float tw = Draw.width(n, 0.85f) + 12;
            Draw.rrect(g, mx + 6, my + 2, tw, 14, 7, Draw.withAlpha(0xFFFFFF, 0.95f));
            Draw.text(g, n, mx + 12, my + 5.5f, 0.85f, 0xFF000000);
        }

        if (pointer) g.requestCursor(CursorTypes.POINTING_HAND);
    }

    static String key(net.minecraft.client.KeyMapping k) {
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
        if (editor.boxing) {
            float bx = (float) Math.min(editor.boxX0, editor.boxX1), by = (float) Math.min(editor.boxY0, editor.boxY1);
            float bw = (float) Math.abs(editor.boxX1 - editor.boxX0), bh = (float) Math.abs(editor.boxY1 - editor.boxY0);
            Draw.rrect(g, bx, by, bw, bh, 2, Draw.withAlpha(0x4DA3FF, 0.16f * a));
            Draw.ring(g, bx, by, bw, bh, 2, Draw.withAlpha(0x4DA3FF, 0.85f * a));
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
        editor.action(g, "+ Waypoint", lx + 5, by, bw, 16, true, false, mx, my, a, this::newWaypoint);
        editor.action(g, "+ Zone", lx + 8 + bw, by, bw, 16, false, false, mx, my, a, () -> {
            WaypointStore.save();
            minecraft.setScreen(null);
            ZoneEditor.startZone();
        });
        editor.action(g, "+ Folder", lx + 11 + bw * 2, by, bw, 16, false, false, mx, my, a, () -> {
            Waypoint.Folder f = addFolder();
            select(f);
            focusName();
        });
    }

    /** Folder a drop at this line would move the dragged waypoint to ("" = no folder, null = none). */
    private String dropFolder(Line l) {
        if (l.item() instanceof Waypoint.Folder f) return f.id;
        if (l.item() == NO_FOLDER) return "";
        if (l.item() instanceof Waypoint w && w != drag) return WaypointStore.folder(w.folder) != null ? w.folder : "";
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
        if (picked) Draw.ring(g, x, y + 1, w, h - 2, 5, Draw.withAlpha(0x4DA3FF, 0.9f * a));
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
            } else if (wp.iconType == 3 && LabelStyles.drawImage(g, wp.icon, ix + 12, y + 11, 14, a)) {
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
            Waypoint.Group gr = WaypointStore.group(wp.group);
            String sub = (wp.area ? "Zone " + wp.sizeText() : wp.x + " " + wp.y + " " + wp.z) + (gr != null ? "  ·  " + gr.name : "");
            Draw.text(g, sub, tx, y + 12.5f, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            if (wp.locked) Draw.icon(g, Icons.LOCK, eyeX - 12 - distW - (wp.temp ? 10 : 0), y + h / 2, 7, Draw.withAlpha(Theme.TEXT_DIM, a));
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

    /** Dev: selects several waypoints at once. */
    public void debugMulti(java.util.Collection<Waypoint> ws) {
        select(null);
        multi.addAll(ws);
    }

    /** Dev: opens the share editor.bar of the selected waypoint. */
    public void debugShare() {
        editor.sharing = true;
    }

    /** Dev: opens the style menu of the selected waypoint. */
    public void debugStyleMenu() {
        editor.styleOpen = true;
        editor.styleFor = selected instanceof Waypoint w ? w : null;
    }

    /** Dev: right-click box from row `from` to row `to`; release opens the editor.bar. */
    public void debugBox(int from, int to, boolean release) {
        float listY = ly + 43;
        Line f = lines.get(from), t = lines.get(to);
        editor.boxing = true;
        multi.clear();
        sweepBase = new java.util.HashSet<>();
        editor.boxX0 = lx + 40;
        editor.boxY0 = listY + f.y() - scroll + 4;
        editor.boxX1 = lx + lw - 70;
        editor.boxY1 = listY + t.y() - scroll + t.h() - 4;
        editor.boxSelect();
        if (release) {
            editor.boxing = false;
            editor.bar = true;
            editor.barX = (float) editor.boxX1;
            editor.barY = (float) editor.boxY1;
        }
    }

    /** Dev: opens the templates & import page. */
    public void debugTools() {
        creating = null;
        select(TOOLS);
    }

    /** Dev: selects an item. */
    public void debugSelect(Object o) {
        creating = null;
        select(o);
    }

    /** New waypoint, in the folder you are working in (selected folder, or the selected waypoint's). */
    void newWaypoint() {
        if (minecraft.player == null) return;
        String folder = selected instanceof Waypoint.Folder f ? f.id : selected instanceof Waypoint w ? w.folder : "";
        creating = Waypoints.create(minecraft);
        creating.folder = folder == null ? "" : folder;
        select(creating);
    }

    Waypoint.Folder addFolder() {
        Waypoint.Folder f = new Waypoint.Folder();
        f.name = "Folder " + (WaypointStore.FOLDERS.size() + 1);
        f.color = WaypointRows.Palette.COLORS[(WaypointStore.FOLDERS.size() + 4) % WaypointRows.Palette.COLORS.length];
        WaypointStore.FOLDERS.add(f);
        WaypointStore.save();
        return f;
    }

    /** New folder: the name field is editor.focused and the first key typed replaces the default name. */
    private void focusName() {
        if (selected instanceof Waypoint.Folder f) {
            focus = new Field("name", () -> f.name, v -> f.name = v, 32, false);
            buf = f.name;
            editor.fresh = true;
        }
    }

    // ===================================================================== input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean dbl) {
        event = unzoom(event);
        double mx = event.x(), my = event.y();
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && inside(mx, my, lx, ly + 43, lw, lh - 43 - 26)) {
            // right-click drag over the list: blue box selection (Ctrl / Shift: adds to the selection)
            editor.boxing = true;
            editor.bar = false;
            editor.boxX0 = editor.boxX1 = mx;
            editor.boxY0 = editor.boxY1 = my;
            if (!ctrl() && !shift()) multi.clear();
            sweepBase = new java.util.HashSet<>(multi);
            creating = null;
            focus = null;
            editor.sharing = false;
            editor.styleOpen = false;
            editor.boxSelect();
            return true;
        }
        if (event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseClicked(event, dbl);
        boolean onBar = editor.bar && inside(mx, my, editor.barRect[0], editor.barRect[1], editor.barRect[2], editor.barRect[3]);
        editor.bar = false; // any left click closes the bar, except on its own buttons (run just below)
        if (inside(mx, my, wx + ww - 22, wy + 6, 16, 16)) {
            onClose();
            return true;
        }
        Field before = focus;
        focus = null;
        editor.styleWasOpen = editor.styleOpen;
        editor.styleOpen = false;
        // last drawn first: tooltips and overlapping chips on top win
        for (int i = actionRects.size() - 1; i >= 0; i--) {
            float[] r = actionRects.get(i);
            if (inside(mx, my, r[0], r[1], r[2], r[3])) {
                editor.bar = onBar;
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
                if (eye || l.item() instanceof Waypoint.Folder) WaypointStore.save(); // visibility / folding: selecting writes nothing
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
        event = unzoom(event);
        dx /= zoom;
        dy /= zoom;
        if (editor.boxing) {
            editor.boxX1 = event.x();
            editor.boxY1 = event.y();
            editor.boxSelect();
            return true;
        }
        if (slide != null) {
            slideTo(event.x());
            return true;
        }
        if (sweeping) return true;
        if (drag != null) {
            if (!dragging && Math.hypot(event.x() - dragX, event.y() - dragY) > 4) {
                pressWp = null; // moved: it is a drag, not a long press
                if (!WaypointStore.FOLDERS.isEmpty()) dragging = true;
            }
            if (dragging) return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        event = unzoom(event);
        if (editor.boxing && event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            editor.boxing = false;
            editor.bar = !multi.isEmpty();
            editor.barX = (float) event.x();
            editor.barY = (float) event.y();
            if (editor.bar) click(1.2f);
            return true;
        }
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
                    Waypoint.Folder f = WaypointStore.folder(to);
                    if (f != null) f.collapsed = false;
                    WaypointStore.save();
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
        mx /= zoom;
        my /= zoom;
        if (inside(mx, my, lx, ly, lw, lh)) scrollTarget -= (float) sy * 30;
        else if (inside(mx, my, ex, ey, ew, eh) && editor.cardMax > 0) editor.cardScroll = Math.max(0, Math.min(editor.cardMax, editor.cardScroll - (float) sy * 20));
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
            if (editor.fresh) {
                buf = "";
                editor.fresh = false;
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
                if (editor.fresh) {
                    buf = "";
                    editor.fresh = false;
                } else if (!buf.isEmpty()) buf = buf.substring(0, buf.length() - 1);
                focus.set().accept(buf);
                changed();
            } else if (focus.key().equals("share") && (k == GLFW.GLFW_KEY_TAB || k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER)
                    && (k == GLFW.GLFW_KEY_TAB ? editor.shareGuess() != null : !buf.isBlank()) && selected instanceof Waypoint sw) {
                String guess = editor.shareGuess();
                if (k == GLFW.GLFW_KEY_TAB) {
                    buf = guess;
                    editor.shareTo = guess;
                } else {
                    focus = null;
                    editor.sendTo(sw);
                }
            } else if (k == GLFW.GLFW_KEY_TAB) {
                // next field (Shift: previous), as in a form
                int i = 0;
                for (int j = 0; j < fieldOrder.size(); j++) if (fieldOrder.get(j).key().equals(focus.key())) i = j;
                int n = fieldOrder.size();
                if (n > 0) editor.focusField(fieldOrder.get(((i + ((event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 ? -1 : 1)) % n + n) % n));
            } else if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER || k == GLFW.GLFW_KEY_ESCAPE) {
                focus = null;
                changed();
            }
            return true;
        }
        if (k == GLFW.GLFW_KEY_ESCAPE && editor.styleOpen) {
            editor.styleOpen = false;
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
            WaypointStore.save();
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
        WaypointStore.save();
        WaypointStore.flush();
        minecraft.setScreen(parent);
    }
}
