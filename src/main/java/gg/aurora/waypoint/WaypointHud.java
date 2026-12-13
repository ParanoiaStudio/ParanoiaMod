package gg.aurora.waypoint;

import gg.aurora.Settings;
import gg.aurora.ui.Draw;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** On-screen labels: projected at constant size, merged when they overlap, arrows on the edge when off screen. */
public final class WaypointHud {
    private WaypointHud() {}

    // ===================================================================== étiquettes (HUD)

    private record Label(Waypoint w, float sx, float sy, double dist, boolean edge, float angle) {}

    private static final List<Label> LABELS = new ArrayList<>();
    /** Drawn label → number of labels hidden under it (identity keys: records with equal fields stay distinct). */
    private static final Map<Label, Integer> MERGED = new java.util.IdentityHashMap<>();
    private static final Map<String, ItemStack> ICONS = new HashMap<>();
    private static final java.util.Set<String> AIMED = new java.util.HashSet<>();

    public static void renderHud(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (!Settings.wpEnabled || Waypoints.hidden && Settings.wpHideRange <= 0 || mc.level == null || mc.player == null || (WaypointStore.LIST.isEmpty() && !ZoneEditor.zonePicking && !ZoneEditor.blockPicking) || mc.options.hideGui) return;
        int gw = g.guiWidth(), gh = g.guiHeight();
        if (!Projector.begin(delta, gw, gh)) return;
        String dim = mc.level.dimension().identifier().toString();
        double max = Waypoints.hideLimit(Settings.wpMaxDistance > 0 ? Settings.wpMaxDistance : Double.MAX_VALUE);
        LABELS.clear();
        float[] s = new float[3];
        java.util.Set<String> folded = foldGroups(dim);
        for (Waypoint w : folded.isEmpty() ? WaypointStore.LIST : withFolded(folded)) {
            if (!WaypointStore.shown(w) || !w.dim.equals(dim) || w.preset == Waypoint.NONE && LabelStyles.get(w.style) == null) continue;
            if (folded.contains(w.group) && !w.id.startsWith("g:")) continue;
            double x = (w.minX() + w.maxX() + 1) / 2.0, y = w.maxY() + 1.15, z = (w.minZ() + w.maxZ() + 1) / 2.0;
            double dx = x - Projector.camX(), dy = y - Projector.camY(), dz = z - Projector.camZ();
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > max) continue;
            if (Settings.wpHideNear && dist < 3) continue;
            boolean front = Projector.project(x, y, z, s);
            if (front && Projector.onScreen(s, 40)) {
                LABELS.add(new Label(w, s[0], s[1], dist, false, 0));
            } else if (Settings.wpEdge) {
                float ang = Projector.clampToEdge(s, front, 18);
                LABELS.add(new Label(w, s[0], s[1], dist, true, ang));
            }
        }
        // far first, the nearest on top; stable order for equal distances (no flicker)
        LABELS.sort((a, b) -> {
            int c = Double.compare(b.dist(), a.dist());
            return c != 0 ? c : a.w().id.compareTo(b.w().id);
        });
        // labels stacked on screen: only the nearest is drawn, with the count of the hidden ones
        MERGED.clear();
        for (int i = LABELS.size() - 1; i >= 0; i--) {
            Label l = LABELS.get(i);
            Label into = null;
            for (Label k : MERGED.keySet()) {
                if (k.edge() == l.edge() && Math.abs(k.sx() - l.sx()) < 36 && Math.abs(k.sy() - l.sy()) < 16) {
                    into = k;
                    break;
                }
            }
            if (into != null) MERGED.merge(into, 1, Integer::sum);
            else MERGED.put(l, 0);
        }
        LABELS.removeIf(l -> !MERGED.containsKey(l));
        float cxs = gw / 2f, cys = gh / 2f;
        for (Label l : LABELS) {
            int more = MERGED.get(l);
            if (more > 0) shadowText(g, "+" + more, l.sx() + 7, l.sy() - 3, 0.7f, 0xF0FFFFFF);
            if (l.edge()) {
                drawEdge(g, l.w(), l.sx(), l.sy(), l.angle(), l.dist());
                continue;
            }
            // aim with hysteresis: in under 14 px, out past 26 px
            double off = Math.hypot(l.sx() - cxs, l.sy() - cys);
            boolean was = AIMED.contains(l.w().id);
            boolean aimed = off < 14 || was && off < 26;
            if (aimed) AIMED.add(l.w().id);
            else AIMED.remove(l.w().id);
            // fades in when walking away from it instead of popping
            float alpha = Settings.wpHideNear ? Draw.clamp01((float) (l.dist() - 3) / 3f) : 1;
            drawAt(g, mc.font, l.w(), l.sx(), l.sy(), l.dist(), aimed, alpha);
        }
        if (ZoneEditor.zonePicking) {
            BlockPos aim = Waypoints.target(mc);
            boolean confirming = ZoneEditor.zoneEnd != null;
            BlockPos a = ZoneEditor.zoneStart != null ? ZoneEditor.zoneStart : aim, b = confirming ? ZoneEditor.zoneEnd : aim;
            String size = (Math.abs(a.getX() - b.getX()) + 1) + " × " + (Math.abs(a.getY() - b.getY()) + 1) + " × " + (Math.abs(a.getZ() - b.getZ()) + 1);
            String key = ZoneEditor.zoneKeyName();
            String msg;
            String hint;
            if (confirming) {
                msg = "Create zone " + size + "?";
                hint = key + " / Enter: confirm · Backspace: redo 2nd corner · Esc: cancel";
            } else {
                msg = (ZoneEditor.zoneStart == null ? "Zone: aim at the 1st corner · " : "Zone " + size + " · aim at the 2nd corner · ") + key;
                hint = (ZoneEditor.zoneStart == null ? "" : "Backspace: redo 1st corner · ") + "Esc or sneak + left click: cancel";
            }
            float tw = Draw.width(msg, 1f);
            float x = gw / 2f - tw / 2, y = gh / 2f + 16;
            Draw.rrect(g, x - 7, y - 4, tw + 14, 16, 8, confirming ? 0xE0123A1E : 0xD0101014);
            Draw.text(g, msg, x, y, 1f, 0xFFFFFFFF);
            if (!confirming) {
                // bloc visé : nom + coordonnées, pour savoir exactement quel bloc sera le coin
                String blk = mc.level.getBlockState(aim).getBlock().getName().getString()
                        + "  " + aim.getX() + " " + aim.getY() + " " + aim.getZ();
                Draw.centered(g, blk, gw / 2f, y + 17, 0.8f, 0xFFFFFFFF);
                y += 11;
            }
            Draw.centered(g, hint, gw / 2f, y + 17, 0.8f, 0xFFA0A4AC);
        }
        if (ZoneEditor.blockPicking && Waypoints.quickPainting) {
            int n = ZoneEditor.PICKED.size();
            String msg = "Clump · " + n + (n == 1 ? " block" : " blocks") + " · release " + Waypoints.quickKey.getTranslatedKeyMessage().getString() + " to create it";
            float tw = Draw.width(msg, 1f);
            float x = gw / 2f - tw / 2, y = gh / 2f + 16;
            Draw.rrect(g, x - 7, y - 4, tw + 14, 16, 8, 0xD0101014);
            Draw.text(g, msg, x, y, 1f, 0xFFFFFFFF);
            Draw.centered(g, "Esc: cancel", gw / 2f, y + 17, 0.8f, 0xFFA0A4AC);
            long ap = Waypoints.quickTarget(mc).asLong();
            if (Settings.wpBlocksLinked && !ZoneEditor.PICKED.contains(ap) && !ZoneEditor.touches(ZoneEditor.PICKED, ap))
                Draw.centered(g, "Must touch the clump (« Blocks must touch » in settings)", gw / 2f, y + 28, 0.8f, 0xFFE8473E);
        } else if (ZoneEditor.blockPicking) {
            BlockPos aim = Waypoints.target(mc);
            long ap = aim.asLong();
            String key = ZoneEditor.blockKeyName();
            int n = ZoneEditor.PICKED.size();
            String msg = n == 0 ? "Zone: aim at a block · " + key + " to add it"
                    : "Zone · " + n + (n == 1 ? " block" : " blocks") + " · " + key + (ZoneEditor.PICKED.contains(ap) ? " to remove" : " to add") + " (hold to paint)";
            String warn = Settings.wpBlocksLinked && !ZoneEditor.PICKED.isEmpty() && !ZoneEditor.PICKED.contains(ap) && !ZoneEditor.touches(ZoneEditor.PICKED, ap) ? "Must touch the selection" : null;
            String hint = (n > 0 ? "Enter: confirm · Backspace: undo · " : "") + "Esc or sneak + left click: cancel";
            float tw = Draw.width(msg, 1f);
            float x = gw / 2f - tw / 2, y = gh / 2f + 16;
            Draw.rrect(g, x - 7, y - 4, tw + 14, 16, 8, 0xD0101014);
            Draw.text(g, msg, x, y, 1f, 0xFFFFFFFF);
            String blk = mc.level.getBlockState(aim).getBlock().getName().getString() + "  " + aim.getX() + " " + aim.getY() + " " + aim.getZ();
            Draw.centered(g, blk, gw / 2f, y + 17, 0.8f, 0xFFFFFFFF);
            y += 11;
            if (warn != null) {
                Draw.centered(g, warn, gw / 2f, y + 17, 0.8f, 0xFFE8473E);
                y += 11;
            }
            Draw.centered(g, hint, gw / 2f, y + 17, 0.8f, 0xFFA0A4AC);
        }
    }

    // ---- groups: beyond their collapse distance, one label at their center stands for all of them

    private static final Map<String, Waypoint> GROUP_LABELS = new HashMap<>();

    /** Ids of the groups far enough to fold, in this dimension. */
    private static java.util.Set<String> foldGroups(String dim) {
        java.util.Set<String> r = new java.util.HashSet<>();
        if (WaypointStore.GROUPS.isEmpty()) return r;
        for (Waypoint.Group gr : WaypointStore.GROUPS) {
            double x = 0, y = 0, z = 0;
            int n = 0;
            Waypoint first = null;
            for (Waypoint w : WaypointStore.LIST) {
                if (!w.group.equals(gr.id) || !WaypointStore.shown(w) || !w.dim.equals(dim)) continue;
                x += (w.minX() + w.maxX() + 1) / 2.0;
                y = Math.max(y, w.maxY());
                z += (w.minZ() + w.maxZ() + 1) / 2.0;
                if (first == null) {
                    first = w;
                    y = w.maxY();
                }
                n++;
            }
            if (n < 2) continue;
            x /= n;
            z /= n;
            double dx = x - Projector.camX(), dz = z - Projector.camZ(), dy = y - Projector.camY();
            if (dx * dx + dy * dy + dz * dz <= (double) gr.collapse * gr.collapse) continue;
            Waypoint l = GROUP_LABELS.computeIfAbsent(gr.id, k -> new Waypoint());
            l.id = "g:" + gr.id;
            l.group = gr.id;
            l.name = gr.name;
            l.color = gr.color;
            l.dim = dim;
            l.preset = first.preset == Waypoint.NONE ? 0 : first.preset;
            l.style = first.style;
            l.iconType = first.iconType;
            l.icon = first.icon;
            l.x = (int) Math.floor(x);
            l.y = (int) y;
            l.z = (int) Math.floor(z);
            r.add(gr.id);
        }
        return r;
    }

    private static List<Waypoint> withFolded(java.util.Set<String> folded) {
        List<Waypoint> r = new ArrayList<>(WaypointStore.LIST);
        for (String id : folded) r.add(GROUP_LABELS.get(id));
        return r;
    }

    /** Aimed state of the label being drawn, for the « when aimed at » parts of custom styles (previews: true). */
    private static boolean aimedNow = true;

    /** A label with the in-world rules (size by distance, dot when far, names). Also drives the settings preview. */
    public static void drawAt(GuiGraphics g, Font font, Waypoint w, float x, float y, double dist, boolean aimed, float alpha) {
        // smaller with distance (full size up to 16 blocks, down to 50 %), in steps so text never shimmers
        float k = 1;
        if (Settings.wpDistScale) {
            k = (float) (0.5 + 0.5 * Math.min(1, 16 / Math.max(16, dist)));
            k = Math.round(k * 20) / 20f;
        }
        boolean far = Settings.wpDotDistance > 0 && dist > Settings.wpDotDistance;
        boolean name = Settings.wpNames == 0 || Settings.wpNames == 1 && aimed;
        if (w.preset == Waypoint.NONE && LabelStyles.get(w.style) == null) return;
        if (far && !aimed) drawDot(g, w, x, y, alpha);
        else {
            aimedNow = aimed;
            drawLabel(g, font, w, x, y, dist, Settings.wpLabelScale * (aimed ? Math.max(k, 0.9f) : k), name, alpha);
            aimedNow = true;
        }
    }

    /** Distant waypoint: a colored dot with a dark rim. */
    private static void drawDot(GuiGraphics g, Waypoint w, float cx, float cy, float a) {
        Draw.rect(g, cx - 3.5f, cy - 3.5f, 7, 7, Draw.withAlpha(0x000000, 0.7f * a));
        Draw.rect(g, cx - 2.5f, cy - 2.5f, 5, 5, Draw.withAlpha(w.color, a));
    }

    /** Off-screen waypoint: dot pinned to the screen edge with an arrow toward it. */
    private static void drawEdge(GuiGraphics g, Waypoint w, float cx, float cy, float angle, double dist) {
        edgeArrow(g, cx, cy, angle, w.color, 0.9f);
        if (Settings.wpShowDistance) {
            String d = distText(dist);
            float tw = Draw.width(d, 0.7f);
            float tx = Math.max(4, Math.min(cx - tw / 2, Minecraft.getInstance().getWindow().getGuiScaledWidth() - tw - 4));
            float ty = cy + (Math.sin(angle) > 0.5 ? -17 : 10);
            shadowText(g, d, tx, ty, 0.7f, 0xE0FFFFFF);
        }
    }

    /** Small round marker with a chevron pointing at angle (radians, 0 = right). Shared with pings. */
    public static void edgeArrow(GuiGraphics g, float cx, float cy, float angle, int rgb, float a) {
        Draw.squareOn();
        try {
            edgeArrow0(g, cx, cy, angle, rgb, a);
        } finally {
            Draw.squareOff();
        }
    }

    private static void edgeArrow0(GuiGraphics g, float cx, float cy, float angle, int rgb, float a) {
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().rotate(angle - (float) (Math.PI / 2));
        Draw.icon(g, gg.aurora.ui.Icons.CARET_DOWN, 0.5f, 10.5f, 13, Draw.withAlpha(0x000000, 0.5f * a));
        Draw.icon(g, gg.aurora.ui.Icons.CARET_DOWN, 0, 10, 13, Draw.withAlpha(rgb, a));
        g.pose().popMatrix();
        Draw.rrect(g, cx - 6, cy - 6, 12, 12, 6, Draw.withAlpha(0x000000, 0.65f * a));
        Draw.rrect(g, cx - 4, cy - 4, 8, 8, 4, Draw.withAlpha(rgb, a));
    }

    public static String distText(double dist) {
        return dist < 1000 ? Math.round(dist) + "m" : String.format(java.util.Locale.ROOT, "%.1fkm", dist / 1000);
    }

    /** Waypoint label anchored at (cx, cy), content above the anchor. Also used by the previews in the menus. */
    public static void drawLabel(GuiGraphics g, Font font, Waypoint w, float cx, float cy, double dist, float scale) {
        drawLabel(g, font, w, cx, cy, dist, scale, true, 1);
    }

    public static void drawLabel(GuiGraphics g, Font font, Waypoint w, float cx, float cy, double dist, float scale, boolean name) {
        drawLabel(g, font, w, cx, cy, dist, scale, name, 1);
    }

    private static final int GLASS = 0x121419;

    /** name = false: no name (dot + distance), whatever the style. */
    public static void drawLabel(GuiGraphics g, Font font, Waypoint w, float cx, float cy, double dist, float scale, boolean name, float a) {
        if (a < 0.02f) return;
        // square, Minecraft-like boxes (like name tags)
        Draw.squareOn();
        try {
            drawLabel0(g, font, w, cx, cy, dist, scale, name, a);
        } finally {
            Draw.squareOff();
        }
    }

    private static void drawLabel0(GuiGraphics g, Font font, Waypoint w, float cx, float cy, double dist, float scale, boolean name, float a) {
        g.pose().pushMatrix();
        g.pose().translate(cx, cy);
        g.pose().scale(scale, scale);
        LabelStyles.Style custom = LabelStyles.get(w.style);
        if (custom != null) {
            LabelStyles.draw(g, font, w, custom, dist, name, aimedNow, a);
            g.pose().popMatrix();
            return;
        }
        String d = distText(dist);
        boolean showD = Settings.wpShowDistance;
        int preset = !name && (w.preset == 0 || w.preset == 3) ? 4 : w.preset;
        float ts = 0.9f, ds = 0.75f;
        switch (preset) {
            case 1, 2 -> { // icon in a rounded square, distance under it
                boolean filled = preset == 2;
                float s = 20, y0 = showD ? -31 : -22;
                Draw.rrect(g, -s / 2, y0, s, s, 5, Draw.withAlpha(filled ? w.color : GLASS, (filled ? 0.95f : 0.85f) * a));
                Draw.ring(g, -s / 2, y0, s, s, 5, Draw.withAlpha(filled ? 0xFFFFFF : w.color, (filled ? 0.25f : 0.9f) * a));
                drawIcon(g, font, w, 0, y0 + s / 2, filled ? contrast(w.color) : 0xFFFFFF, a);
                if (showD) shadowText(g, d, -Draw.width(d, ds) / 2, y0 + s + 3, ds, Draw.withAlpha(0xFFFFFF, a));
                anchor(g, w.color, a * 0.9f);
            }
            case 3 -> { // colored pill
                float tw = Draw.width(w.name, ts), dw = showD ? Draw.width(d, ds) + 6 : 0;
                float pw = tw + dw + 12, h = 13, y0 = -h - 5;
                int fg = contrast(w.color);
                Draw.rrect(g, -pw / 2, y0, pw, h, h / 2, Draw.withAlpha(w.color, 0.95f * a));
                Draw.text(g, w.name, -pw / 2 + 6, y0 + 3, ts, Draw.withAlpha(fg, a));
                if (showD) Draw.text(g, d, -pw / 2 + 6 + tw + 6, y0 + 3.8f, ds, Draw.withAlpha(fg, 0.7f * a));
                anchor(g, w.color, a);
            }
            case Waypoint.NONE -> { // nothing on screen
            }
            case 4 -> { // simple: dot + distance
                Draw.rrect(g, -4, -8, 8, 8, 4, Draw.withAlpha(0x000000, 0.7f * a));
                Draw.rrect(g, -2.75f, -6.75f, 5.5f, 5.5f, 2.75f, Draw.withAlpha(w.color, a));
                if (showD) shadowText(g, d, -Draw.width(d, ds) / 2, 2, ds, Draw.withAlpha(0xFFFFFF, a));
            }
            default -> { // glass pill: [icon or dot] name · distance
                ItemStack icon = w.iconType == 1 && a > 0.6f ? icon(w) : ItemStack.EMPTY;
                boolean img = w.iconType == 3 && !w.icon.isEmpty();
                float tw = Draw.width(w.name, ts), dw = showD ? Draw.width(d, ds) + 6 : 0;
                float lead = icon.isEmpty() && !img ? 9 : 13;
                float pw = 6 + lead + tw + dw + 6, h = 14, y0 = -h - 5;
                float x0 = -pw / 2;
                Draw.rrect(g, x0, y0, pw, h, h / 2, Draw.withAlpha(GLASS, 0.82f * a));
                Draw.ring(g, x0, y0, pw, h, h / 2, Draw.withAlpha(0xFFFFFF, 0.08f * a));
                if (img && LabelStyles.drawImage(g, w.icon, x0 + 10, y0 + h / 2, 10, a)) {
                    // image icon drawn
                } else if (icon.isEmpty()) {
                    Draw.rrect(g, x0 + 6, y0 + h / 2 - 2.5f, 5, 5, 2.5f, Draw.withAlpha(w.color, a));
                } else {
                    g.pose().pushMatrix();
                    g.pose().translate(x0 + 5, y0 + 2);
                    g.pose().scale(0.625f, 0.625f);
                    g.renderItem(icon, 0, 0);
                    g.pose().popMatrix();
                }
                float tx = x0 + 6 + lead;
                Draw.text(g, w.name, tx, y0 + 3.5f, ts, Draw.withAlpha(0xFFFFFF, a));
                if (showD) Draw.text(g, d, tx + tw + 6, y0 + 4.3f, ds, Draw.withAlpha(0xFFFFFF, 0.6f * a));
                anchor(g, w.color, a);
            }
        }
        g.pose().popMatrix();
    }

    /** Little dot that marks the exact spot under a label. */
    static void anchor(GuiGraphics g, int rgb, float a) {
        Draw.rrect(g, -2.5f, -2.5f, 5, 5, 2.5f, Draw.withAlpha(0x000000, 0.6f * a));
        Draw.rrect(g, -1.5f, -1.5f, 3, 3, 1.5f, Draw.withAlpha(rgb, a));
    }

    /** Black or white, whichever reads best on rgb. */
    public static int contrast(int rgb) {
        int r = rgb >> 16 & 255, gr = rgb >> 8 & 255, b = rgb & 255;
        return 0.299 * r + 0.587 * gr + 0.114 * b > 170 ? 0x15161A : 0xFFFFFF;
    }

    /** Text without background: soft shadow for legibility over the world. */
    public static void shadowText(GuiGraphics g, String s, float x, float y, float scale, int argb) {
        Draw.text(g, s, x + 0.6f, y + 0.6f, scale, Draw.withAlpha(0x000000, (argb >>> 24) / 255f * 0.75f));
        Draw.text(g, s, x, y, scale, argb);
    }

    private static void drawIcon(GuiGraphics g, Font font, Waypoint w, float cx, float cy, int fg, float a) {
        if (w.iconType == 3 && LabelStyles.drawImage(g, w.icon, cx, cy, 14, a)) return;
        if (w.iconType == 1 && a > 0.6f) {
            ItemStack s = icon(w);
            if (!s.isEmpty()) {
                g.renderItem(s, Math.round(cx - 8), Math.round(cy - 8));
                return;
            }
        }
        if (w.iconType == 0) {
            Draw.rrect(g, cx - 3, cy - 3, 6, 6, 3, Draw.withAlpha(fg, a));
            return;
        }
        String letter = w.name.isEmpty() ? "?" : w.name.substring(0, 1).toUpperCase();
        Draw.centered(g, letter, cx, cy - 4, 1.05f, Draw.withAlpha(fg, a));
    }

    private static ItemStack icon(Waypoint w) {
        return ICONS.computeIfAbsent(w.icon, k -> Waypoints.iconStack(w));
    }
}
