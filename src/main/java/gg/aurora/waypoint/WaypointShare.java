package gg.aurora.waypoint;

import gg.aurora.Settings;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Toasts;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.permissions.Permissions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Sharing waypoints: a readable line (name + coordinates) followed by a short code. Players with the mod get a
 * card with a Save button that opens the waypoint in the editor first (folder, name), everyone else only reads
 * the line. The same code can be copied to the clipboard and imported from the waypoints menu.
 *
 * <p>Code v2 ({@code pwp2:}) carries the style, the icon and the blocks of a block-by-block zone, compressed.
 * Code v1 ({@code pwp1:}, position, color and box corners only) is still read.
 */
public final class WaypointShare {
    private WaypointShare() {}

    private static final Pattern CODE = Pattern.compile("pwp([12]):([A-Za-z0-9_-]+)");
    /** Longest chat message or command a server accepts. */
    private static final int CHAT_MAX = 256;
    private static final int MAX_BLOCKS = 4096, MAX_SIDE = 1024;
    /** A dimension id goes into a command (teleport): nothing but a plain namespaced id. */
    private static final Pattern DIM = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");

    public static boolean validDim(String dim) {
        return dim != null && DIM.matcher(dim).matches();
    }

    // ===================================================================== code

    /** Full code (blocks included). blocks = false: a block-by-block zone is sent as its bounding box. */
    public static String encode(Waypoint w, boolean blocks) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream o = new DataOutputStream(bytes);
            o.writeByte(2);
            o.writeUTF(w.name);
            o.writeUTF(shortDim(w.dim));
            o.writeByte(w.color >> 16 & 255);
            o.writeByte(w.color >> 8 & 255);
            o.writeByte(w.color & 255);
            o.writeByte(w.preset);
            o.writeByte(w.iconType);
            o.writeUTF(w.icon.startsWith("minecraft:") ? w.icon.substring(10) : w.icon);
            boolean shaped = blocks && w.area && w.blocks != null && !w.blocks.isEmpty();
            o.writeByte(shaped ? 2 : w.area ? 1 : 0);
            if (!w.area) {
                o.writeInt(w.x);
                o.writeInt(w.y);
                o.writeInt(w.z);
            } else {
                o.writeInt(w.minX());
                o.writeInt(w.minY());
                o.writeInt(w.minZ());
                o.writeShort(w.maxX() - w.minX());
                o.writeShort(w.maxY() - w.minY());
                o.writeShort(w.maxZ() - w.minZ());
            }
            if (shaped) {
                // one bit per block of the bounding box (x, then z, then y): compresses well
                int sx = w.maxX() - w.minX() + 1, sy = w.maxY() - w.minY() + 1, sz = w.maxZ() - w.minZ() + 1;
                byte[] bits = new byte[(int) ((long) sx * sy * sz + 7) / 8];
                for (int[] b : w.blocks) {
                    long i = (long) (b[1] - w.minY()) * sx * sz + (long) (b[2] - w.minZ()) * sx + (b[0] - w.minX());
                    bits[(int) (i >> 3)] |= (byte) (1 << (i & 7));
                }
                o.write(bits);
            }
            o.flush();
            Deflater d = new Deflater(Deflater.BEST_COMPRESSION, true);
            d.setInput(bytes.toByteArray());
            d.finish();
            ByteArrayOutputStream z = new ByteArrayOutputStream();
            byte[] buf = new byte[512];
            while (!d.finished()) z.write(buf, 0, d.deflate(buf));
            d.end();
            return "pwp2:" + Base64.getUrlEncoder().withoutPadding().encodeToString(z.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads « pwp2:… », « pwp1:… », a command argument (« 2.… » or a v1 body) or any text that contains a code. */
    public static Waypoint decode(String token) {
        if (token == null) return null;
        Matcher m = CODE.matcher(token);
        if (m.find()) return m.group(1).equals("2") ? decodeV2(m.group(2)) : decodeV1(m.group(2));
        String t = token.trim();
        if (t.startsWith("2.")) return decodeV2(t.substring(2));
        return decodeV1(t);
    }

    private static Waypoint decodeV2(String body) {
        try {
            Inflater inf = new Inflater(true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                inf.setInput(Base64.getUrlDecoder().decode(body));
                byte[] buf = new byte[1024];
                while (!inf.finished()) {
                    int n = inf.inflate(buf);
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                    out.write(buf, 0, n);
                    if (out.size() > (1 << 20)) return null; // never a real waypoint
                }
            } finally {
                inf.end();
            }
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(out.toByteArray()));
            if (in.readByte() != 2) return null;
            Waypoint w = blank();
            String name = in.readUTF();
            w.name = name.length() > 32 ? name.substring(0, 32) : name;
            w.dim = longDim(in.readUTF());
            if (!validDim(w.dim)) return null;
            w.color = (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
            w.preset = Math.max(0, Math.min(Waypoint.PRESETS.length - 1, in.readByte()));
            w.iconType = Math.max(0, Math.min(2, in.readByte()));
            String icon = in.readUTF();
            w.icon = icon.contains(":") ? icon : "minecraft:" + icon;
            int kind = in.readByte();
            w.x = in.readInt();
            w.y = in.readInt();
            w.z = in.readInt();
            if (kind == 0) return w;
            int dx = in.readUnsignedShort(), dy = in.readUnsignedShort(), dz = in.readUnsignedShort();
            if (dx >= MAX_SIDE || dy >= MAX_SIDE || dz >= MAX_SIDE) return null;
            w.area = true;
            w.x2 = w.x + dx;
            w.y2 = w.y + dy;
            w.z2 = w.z + dz;
            w.fill = Math.min(w.fill, 0.12f);
            if (kind != 2) return w;
            int sx = dx + 1, sy = dy + 1, sz = dz + 1;
            long volume = (long) sx * sy * sz;
            // decoded for every chat message: the size comes from the code, so check it against the bytes really there
            if ((volume + 7) / 8 > in.available()) return null;
            byte[] bits = new byte[(int) ((volume + 7) / 8)];
            in.readFully(bits);
            List<Long> cells = new ArrayList<>();
            for (long i = 0; i < volume; i++) {
                if ((bits[(int) (i >> 3)] >> (i & 7) & 1) == 0) continue;
                if (cells.size() >= MAX_BLOCKS) return null;
                int x = (int) (i % sx), z = (int) (i / sx % sz), y = (int) (i / ((long) sx * sz));
                cells.add(net.minecraft.core.BlockPos.asLong(w.x + x, w.y + y, w.z + z));
            }
            if (cells.isEmpty()) return null;
            ZoneEditor.setBlocks(w, cells);
            return w;
        } catch (IOException | IllegalArgumentException | DataFormatException e) {
            return null;
        }
    }

    private static Waypoint decodeV1(String body) {
        try {
            String[] p = new String(Base64.getUrlDecoder().decode(body), StandardCharsets.UTF_8).split("\\|");
            if (p.length < 6) return null;
            Waypoint w = blank();
            w.name = p[0].length() > 32 ? p[0].substring(0, 32) : p[0];
            w.x = Integer.parseInt(p[1]);
            w.y = Integer.parseInt(p[2]);
            w.z = Integer.parseInt(p[3]);
            w.dim = p[4];
            if (!validDim(w.dim)) return null;
            w.color = Integer.parseInt(p[5], 16) & 0xFFFFFF;
            if (p.length >= 9) {
                w.area = true;
                w.x2 = Integer.parseInt(p[6]);
                w.y2 = Integer.parseInt(p[7]);
                w.z2 = Integer.parseInt(p[8]);
                w.fill = Math.min(w.fill, 0.12f);
            }
            return w;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A received waypoint starts with the player's own display settings, not the sender's. */
    private static Waypoint blank() {
        Waypoint w = new Waypoint();
        w.preset = Settings.wpDefaultPreset;
        w.fill = Settings.wpFill;
        w.outline = Settings.wpOutline;
        w.walls = Settings.wpThroughWalls;
        return w;
    }

    private static String shortDim(String dim) {
        return switch (dim) {
            case "minecraft:overworld" -> "o";
            case "minecraft:the_nether" -> "n";
            case "minecraft:the_end" -> "e";
            default -> dim;
        };
    }

    private static String longDim(String s) {
        return switch (s) {
            case "o" -> "minecraft:overworld";
            case "n" -> "minecraft:the_nether";
            case "e" -> "minecraft:the_end";
            default -> s;
        };
    }

    /** « Home 120 64 -30 » or « Base 0 60 0 to 12 70 9 »: what players without the mod read. */
    private static String readable(Waypoint w) {
        String n = w.name.replace("pwp", "p wp");
        if (!w.area) return n + " " + w.x + " " + w.y + " " + w.z;
        return n + " " + w.minX() + " " + w.minY() + " " + w.minZ() + " to " + w.maxX() + " " + w.maxY() + " " + w.maxZ();
    }

    /** Message for the chat: blocks dropped (sent as a box) if the full code is too long for a chat line. */
    private record Line(String text, boolean boxed) {}

    private static Line chatLine(Waypoint w, int room) {
        String code = encode(w, true);
        boolean boxed = false;
        if (code.length() + 1 > room && w.blocks != null) {
            code = encode(w, false);
            boxed = true;
        }
        String text = readable(w) + " " + code;
        if (text.length() > room) text = code; // the card still shows everything for players with the mod
        return new Line(text, boxed);
    }

    private static int room(String to) {
        return to == null ? CHAT_MAX : CHAT_MAX - ("msg " + to + " ").length();
    }

    // ===================================================================== sending

    /** to = null: public chat, otherwise a private message to that player. Asks first in both cases. */
    public static void confirm(Screen back, Waypoint w, String to) {
        Minecraft mc = Minecraft.getInstance();
        boolean pub = to == null || to.isBlank();
        String target = pub ? null : to.trim();
        Line line = chatLine(w, room(target));
        Component title = Component.literal(pub ? "Share « " + w.name + " » in public chat?" : "Send « " + w.name + " » to " + target + "?");
        String body = (pub ? "Everyone on this server can read these coordinates: " : "This player can read these coordinates: ")
                + coords(w) + ". Players with Paranoia can save it in one click.";
        if (line.boxed()) body += " This zone is too big for a chat line: it is sent as a box. Use « Copy code » to keep its exact shape.";
        mc.setScreen(new ConfirmScreen(ok -> {
            mc.setScreen(back);
            if (ok) send(w, target, line);
        }, title, Component.literal(body)));
    }

    private static void send(Waypoint w, String to, Line line) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return;
        if (to == null) mc.getConnection().sendChat(line.text());
        else mc.getConnection().sendCommand("msg " + to + " " + line.text());
        Toasts.push(Icons.PIN, to == null ? "Shared in chat" : "Sent to " + to, w.name, false);
    }

    /** Code with the exact shape, for Discord or anywhere else: no length limit outside the chat. */
    public static void copy(Waypoint w) {
        Minecraft.getInstance().keyboardHandler.setClipboard(readable(w) + " " + encode(w, true));
        Toasts.push(Icons.COPY, "Waypoint code copied", "In the waypoints menu: « Import code » or Ctrl+V", false);
    }

    /** Players online on this server whose name starts with prefix (yourself excluded), sorted. */
    public static List<String> players(String prefix) {
        Minecraft mc = Minecraft.getInstance();
        List<String> r = new ArrayList<>();
        if (mc.getConnection() == null) return r;
        String self = mc.player == null ? "" : mc.player.getGameProfile().name();
        String p = prefix.toLowerCase(Locale.ROOT);
        for (var info : mc.getConnection().getOnlinePlayers()) {
            String n = info.getProfile().name();
            if (!n.equalsIgnoreCase(self) && n.toLowerCase(Locale.ROOT).startsWith(p)) r.add(n);
        }
        r.sort(String.CASE_INSENSITIVE_ORDER);
        return r;
    }

    // ===================================================================== receiving

    /** /paranoia wp <code> (the Save button): opens the waypoint in the editor once the chat is closed. */
    public static void save(String arg) {
        Waypoint w = decode(arg);
        Minecraft mc = Minecraft.getInstance();
        if (w == null) {
            Toasts.push(Icons.INFO, "Waypoint", "This code is not valid", false);
            return;
        }
        mc.execute(() -> mc.execute(() -> open(w, null)));
    }

    /** Import from the clipboard (menu button or Ctrl+V). Returns false when the clipboard holds no code. */
    public static boolean importClipboard(Screen parent) {
        Minecraft mc = Minecraft.getInstance();
        Waypoint w = decode(mc.keyboardHandler.getClipboard());
        if (w == null) {
            Toasts.push(Icons.INFO, "Import", "No waypoint code in the clipboard", false);
            return false;
        }
        open(w, parent);
        return true;
    }

    /** Already saved: shows it. Otherwise: opens it as a new waypoint to review (name, folder) before creating it. */
    private static void open(Waypoint w, Screen parent) {
        Minecraft mc = Minecraft.getInstance();
        Waypoint same = WaypointStore.duplicateOf(w);
        if (same != null) {
            Toasts.push(Icons.PIN, "Already saved", same.name, false);
            mc.setScreen(WaypointsScreen.editing(same));
            return;
        }
        mc.setScreen(new WaypointsScreen(parent, w));
    }

    /** Incoming message: shows the save card. Returns false to keep the message as it is. */
    public static boolean onMessage(Component message) {
        String text = message.getString();
        Matcher m = CODE.matcher(text);
        if (!m.find()) return false;
        Waypoint w = m.group(1).equals("2") ? decodeV2(m.group(2)) : decodeV1(m.group(2));
        if (w == null) return false;
        Minecraft mc = Minecraft.getInstance();
        String arg = (m.group(1).equals("2") ? "2." : "") + m.group(2);
        // who sent it: what is left before the code once the readable part is removed
        String who = text.substring(0, m.start()).trim();
        String plain = readable(w);
        if (who.endsWith(plain)) who = who.substring(0, who.length() - plain.length()).trim();
        boolean saved = WaypointStore.duplicateOf(w) != null;
        MutableComponent card = Component.literal("[Waypoint] ").withStyle(ChatFormatting.AQUA);
        if (!who.isEmpty()) card.append(Component.literal(who + " ").withStyle(ChatFormatting.GRAY));
        card.append(Component.literal(w.name).withStyle(Style.EMPTY.withColor(w.color)));
        String info = "  " + coords(w) + (w.area ? "  ·  " + w.sizeText() : "") + distance(mc, w);
        card.append(Component.literal(info + "  ").withStyle(ChatFormatting.GRAY));
        Component hover = Component.literal(saved ? "Already in your waypoints: click to show it" : "Review it, pick a folder, then create it");
        card.append(Component.literal(saved ? "[Show]" : "[Save]").withStyle(Style.EMPTY.withColor(saved ? ChatFormatting.GRAY : ChatFormatting.GREEN)
                .withClickEvent(new ClickEvent.RunCommand("/paranoia wp " + arg))
                .withHoverEvent(new HoverEvent.ShowText(hover))));
        mc.gui.getChat().addMessage(card);
        return true;
    }

    private static String coords(Waypoint w) {
        return w.area ? w.minX() + " " + w.minY() + " " + w.minZ() + " → " + w.maxX() + " " + w.maxY() + " " + w.maxZ()
                : w.x + " " + w.y + " " + w.z;
    }

    private static String distance(Minecraft mc, Waypoint w) {
        if (mc.player == null || mc.level == null) return "";
        String here = mc.level.dimension().identifier().toString();
        if (!here.equals(w.dim)) return "  ·  " + switch (w.dim) {
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "End";
            case "minecraft:overworld" -> "Overworld";
            default -> w.dim;
        };
        double d = Math.sqrt(mc.player.distanceToSqr((w.minX() + w.maxX() + 1) / 2.0, (w.minY() + w.maxY() + 1) / 2.0, (w.minZ() + w.maxZ() + 1) / 2.0));
        return "  ·  " + WaypointHud.distText(d);
    }

    // ===================================================================== teleport (operators)

    public static boolean canTeleport() {
        var p = Minecraft.getInstance().player;
        return p != null && p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static void teleport(Waypoint w) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return;
        String here = mc.level == null ? "" : mc.level.dimension().identifier().toString();
        // pile au-dessus : centre du bloc, ou du haut de la zone
        double[] t = ZoneEditor.topOf(w);
        String pos = fmt(t[0]) + " " + fmt(t[1]) + " " + fmt(t[2]);
        if (here.equals(w.dim)) mc.getConnection().sendCommand("tp @s " + pos);
        else if (!validDim(w.dim)) Toasts.push(Icons.INFO, "Teleport", "Unknown dimension: " + w.dim, false);
        else mc.getConnection().sendCommand("execute in " + w.dim + " run tp @s " + pos);
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
