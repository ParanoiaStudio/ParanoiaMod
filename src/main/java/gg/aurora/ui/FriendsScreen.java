package gg.aurora.ui;

import gg.aurora.Config;
import gg.aurora.Friends;
import gg.aurora.Settings;
import gg.aurora.nametag.NameStyler;
import gg.aurora.nametag.NametagStyle;
import gg.aurora.nametag.NametagSync;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Page Amis connectée au serveur : demandes (accepter / ignorer), amis avec présence en ligne,
 * conversation privée, bouton Rejoindre quand l'ami partage son serveur.
 */
public class FriendsScreen extends SubScreen {
    private enum Field { NONE, ADD, CHAT }

    private Field focus = Field.NONE;
    private String addInput = "", chatInput = "";
    private boolean sending;
    private String message;
    private boolean messageError;
    private float messageAt = -10;

    private int tab;
    private final Spring tabSlide = Motion.slide(0);
    private UUID selected;
    private long confirmRemoveUntil;

    private final Spring scroll = new Spring(0, 260, 1f), chatScroll = new Spring(0, 260, 1f);
    private float scrollTarget, chatScrollTarget;
    private final Map<UUID, Spring> rowHover = new HashMap<>();
    private record Hit(float x, float y, float w, float h, Runnable run) {}

    private final List<Hit> hits = new ArrayList<>();
    private final RowPanel options;
    private long shownAt = System.nanoTime();

    private float fx, fy, fw, lx, ly, lw, lh, rx, ry, rw, rh;

    /** Ouvre directement la conversation avec cet ami. */
    public FriendsScreen(net.minecraft.client.gui.screens.Screen parent, UUID chatWith) {
        this(parent);
        selected = chatWith;
        if (chatWith != null) focus = Field.CHAT;
    }

    public FriendsScreen(net.minecraft.client.gui.screens.Screen parent) {
        super(parent, "Friends");
        options = new RowPanel(() -> dt, new RowPanel.Callbacks() {
            public void pointer() {
                pointer = true;
            }

            public void sound(float pitch) {
                click(pitch);
            }

            public void changed() {
                Config.save();
            }
        });
        options.setRows(List.of(
                new Rows.Toggle("Share my server", "Your friends see where you play", () -> Settings.shareServer, v -> Settings.shareServer = v),
                new Rows.Toggle("Friend requests", "Notification for each request", () -> Settings.notifyRequests, v -> Settings.notifyRequests = v),
                new Rows.Toggle("Messages", "Private message notification", () -> Settings.notifyMessages, v -> Settings.notifyMessages = v),
                new Rows.Toggle("Friend online", "Notification when they connect", () -> Settings.friendNotify, v -> Settings.friendNotify = v),
                new Rows.Toggle("Star in front of friends", "Tab and nametags", () -> Settings.friendStar, v -> Settings.friendStar = v)));
        Friends.sync(false);
    }

    public void debugSelect(UUID id) {
        select(id);
    }

    @Override
    public boolean consumesEscape() {
        return selected != null || gifOpen || menuOpen;
    }

    @Override
    public boolean typing() {
        return focus != Field.NONE || gifOpen && gifFocus;
    }

    public void debugTab(int t) {
        tab = t;
        selected = null;
    }

    private void hit(float x, float y, float w, float h, Runnable r) {
        hits.add(new Hit(x, y, w, h, r));
    }

    private void flash(String text, boolean error) {
        message = text;
        messageError = error;
        messageAt = time();
    }

    @Override
    protected boolean ownChrome() {
        return true;
    }

    @Override
    protected float maxW() {
        return 520;
    }

    @Override
    protected float maxH() {
        return 290;
    }

    /** Hauteur des en-têtes des deux panneaux (titre « Friends » à gauche, ami choisi à droite). */
    private static final float HEAD = 22, PAD = 6;
    private boolean addOpen, menuOpen, menuWasOpen;

    @Override
    protected void renderPage(GuiGraphics g, int mx, int my, float a) {
        hits.clear();
        List<Friends.Friend> friends = Friends.all();
        List<Friends.Request> in = Friends.incoming(), out = Friends.outgoing();
        long online = friends.stream().filter(Friends.Friend::online).count();
        if (friends.isEmpty() && in.isEmpty() && Friends.connected) addOpen = true;

        float top = wy + PAD, bottom = wy + wh - PAD;
        lx = wx + PAD;
        lw = Math.max(130, Math.min(175, ww * 0.28f));
        rx = lx + lw + 4;
        rw = wx + ww - PAD - rx;
        ry = top;
        rh = bottom - top;
        Draw.rrect(g, lx, top, lw, bottom - top, 8, Draw.withAlpha(0x000000, 0.18f * a));
        Draw.rrect(g, rx, ry, rw, rh, 8, Draw.withAlpha(0x000000, 0.18f * a));

        float hx = lx + 8;
        if (!embedded) {
            float bs = 16, bbx = lx + 4, bby = top + 3;
            boolean bh = inside(mx, my, bbx, bby, bs, bs);
            pointer |= bh;
            Draw.rrect(g, bbx, bby, bs, bs, 5, Draw.withAlpha(bh ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
            Draw.icon(g, Icons.ARROW_LEFT, bbx + bs / 2, bby + bs / 2, 8, Draw.withAlpha(Theme.TEXT, a));
            hit(bbx, bby, bs, bs, this::leave);
            hx = bbx + bs + 5;
        }
        Draw.text(g, "Friends", hx, top + 4, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        boolean flashing = message != null && time() - messageAt < 4f;
        if (flashing) {
            float e = Draw.clamp01(Math.min((time() - messageAt) * 6, (4f - (time() - messageAt)) * 3));
            Draw.text(g, Draw.fit(message, 0.68f, lx + lw - 26 - hx), hx, top + 13.5f, 0.68f, Draw.withAlpha(messageError ? 0xF2545B : 0x5EE6A8, e * a));
        } else {
            String st = Friends.connected ? online + " online" : Friends.status;
            int stc = Friends.connected ? 0x5EE6A8 : 0xF5B54A;
            Draw.rrect(g, hx, top + 15, 3.5f, 3.5f, 1.75f, Draw.withAlpha(stc, a));
            Draw.text(g, Draw.fit(st, 0.68f, lx + lw - 32 - hx), hx + 6, top + 13.5f, 0.68f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
        float ab = 16, abx = lx + lw - 6 - ab, aby = top + 3;
        boolean ah = inside(mx, my, abx, aby, ab, ab);
        pointer |= ah;
        Draw.rrect(g, abx, aby, ab, ab, 5, Draw.withAlpha(addOpen ? Theme.accent() : ah ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
        Draw.icon(g, Icons.PERSON, abx + ab / 2 - 1.5f, aby + ab / 2, 8, Draw.withAlpha(addOpen ? Theme.on(Theme.accent()) : Theme.TEXT, a));
        Draw.text(g, "+", abx + 10, aby + 2.5f, 0.75f, Draw.withAlpha(addOpen ? Theme.on(Theme.accent()) : Theme.TEXT, a));
        hit(abx, aby, ab, ab, () -> {
            addOpen = !addOpen;
            focus = addOpen ? Field.ADD : selected != null ? Field.CHAT : Field.NONE;
            click(addOpen ? 1.1f : 0.9f);
        });
        Draw.rect(g, lx, top + HEAD, lw, 0.7f, Draw.withAlpha(0xFFFFFF, 0.08f * a));

        float ty = top + HEAD + 4, th = 14, tx = lx + 5;
        String[] labels = {"Friends " + friends.size(), "Requests"};
        float[] tws = new float[2];
        for (int i = 0; i < 2; i++) tws[i] = Draw.width(labels[i], 0.82f) + 12 + (i == 1 && !in.isEmpty() ? 11 : 0);
        tabSlide.update(dt, tab);
        float slx = Draw.lerp(tx, tx + tws[0] + 2, Draw.clamp01(tabSlide.value)), slw = Draw.lerp(tws[0], tws[1], Draw.clamp01(tabSlide.value));
        Draw.rrect(g, slx, ty, slw, th, th / 2, Draw.withAlpha(Theme.ROW_HOVER, 0.95f * a));
        float cx = tx;
        for (int i = 0; i < 2; i++) {
            boolean hv = inside(mx, my, cx, ty, tws[i], th);
            pointer |= hv && i != tab;
            Draw.text(g, labels[i], cx + 6, ty + 3.6f, 0.82f, Draw.withAlpha(i == tab ? Theme.TEXT : hv ? Theme.TEXT : Theme.TEXT_DIM, a));
            if (i == 1 && !in.isEmpty()) {
                float bxx = cx + tws[i] - 15;
                Draw.rrect(g, bxx, ty + 2.5f, 9, 9, 4.5f, Draw.withAlpha(0xF2545B, a));
                Draw.centered(g, String.valueOf(in.size()), bxx + 4.5f, ty + 4.2f, 0.6f, Draw.withAlpha(0xFFFFFF, a));
            }
            int ii = i;
            hit(cx, ty, tws[i], th, () -> {
                if (tab != ii) {
                    click(1.05f);
                    tab = ii;
                    scrollTarget = 0;
                    shownAt = System.nanoTime();
                }
            });
            cx += tws[i] + 2;
        }
        float below = ty + th + 4;

        if (addOpen) {
            fx = lx + 5;
            fy = below;
            float addW = 34;
            fw = lw - 10 - addW - 3;
            boolean ff = focus == Field.ADD;
            Draw.rrect(g, fx, fy, fw, 16, 6, Draw.withAlpha(Theme.ROW, 0.95f * a));
            Draw.ring(g, fx, fy, fw, 16, 6, Draw.withAlpha(ff ? Theme.accent() : 0xFFFFFF, (ff ? 0.7f : 0.12f) * a));
            String shownAdd = addInput.isEmpty() ? "Username…" : addInput;
            Draw.text(g, shownAdd, fx + 6, fy + 4.5f, 0.82f, Draw.withAlpha(addInput.isEmpty() ? Theme.TEXT_MUTED : Theme.TEXT, a));
            if (ff && caret()) Draw.rrect(g, fx + 6.5f + Draw.width(addInput, 0.82f), fy + 4, 0.8f, 8, 0.4f, Draw.withAlpha(0xFFFFFF, a));
            pointer |= inside(mx, my, fx, fy, fw, 16);
            hit(fx, fy, fw, 16, () -> focus = Field.ADD);
            float bx = fx + fw + 3;
            boolean bh = inside(mx, my, bx, fy, addW, 16);
            pointer |= bh;
            Draw.rrect(g, bx, fy, addW, 16, 6, Draw.withAlpha(Draw.lerpColor(Theme.accent(), 0xFFFFFF, bh ? 0.15f : 0), 0.95f * a));
            Draw.centered(g, sending ? "…" : "Add", bx + addW / 2, fy + 4.5f, 0.82f, Draw.withAlpha(Theme.on(Theme.accent()), a));
            hit(bx, fy, addW, 16, this::sendRequest);
            below = fy + 20;
        }
        Draw.rect(g, lx, below, lw, 0.7f, Draw.withAlpha(0xFFFFFF, 0.08f * a));

        ly = below + 2;
        lh = bottom - 3 - ly;
        g.enableScissor((int) lx, (int) ly, (int) Math.ceil(lx + lw), (int) Math.ceil(ly + lh));
        float content = tab == 0 ? friendList(g, friends, mx, my, a) : requestList(g, in, out, mx, my, a);
        g.disableScissor();
        float maxScroll = Math.max(0, content - lh + 6);
        scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
        scroll.update(dt, scrollTarget);

        Friends.Friend sel = selected == null ? null : Friends.get(selected);
        if (sel != null) conversation(g, sel, mx, my, a);
        else {
            Draw.text(g, "Settings", rx + 9, ry + 7, 0.95f, Draw.withAlpha(Theme.TEXT, a));
            Draw.rect(g, rx, ry + HEAD, rw, 0.7f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
            options.render(g, rx, ry + HEAD + 2, rw, rh - HEAD - 6, mx, my, a);
        }
    }

    private boolean caret() {
        return (System.currentTimeMillis() / 530) % 2 == 0;
    }

    private float rowAnim(int i) {
        float t = (System.nanoTime() - shownAt) / 1e9f;
        return animated() ? Draw.easeOutCubic((t - Math.min(i, 10) * 0.04f) / 0.35f) : 1;
    }

    private void avatar(GuiGraphics g, UUID id, String name, float x, float y, float a) {
        avatar(g, id, name, x, y, 16, a);
    }

    private void avatar(GuiGraphics g, UUID id, String name, float x, float y, int s, float a) {
        face(g, id, name, x, y, s, a);
    }

    /** Tête du joueur (skin de la partie, sinon celui du service), ou son initiale sur l'accent tant qu'on ne l'a pas. */
    static void face(GuiGraphics g, UUID id, String name, float x, float y, int s, float a) {
        Minecraft mc = Minecraft.getInstance();
        PlayerInfo info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(id);
        if (info != null) {
            PlayerFaceRenderer.draw(g, info.getSkin(), (int) x, (int) y, s);
        } else {
            Draw.rrect(g, x, y, s, s, s * 0.3f, Draw.withAlpha(Draw.lerpColor(Theme.accent(), Theme.TILE, 0.45f), a));
            var skin = Friends.skin(id, name);
            if (skin != null) PlayerFaceRenderer.draw(g, skin, (int) x, (int) y, s);
            else Draw.centered(g, name.substring(0, 1).toUpperCase(Locale.ROOT), x + s / 2f, y + s / 2f - 3.5f, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        }
    }

    static Component styledName(UUID id, String name) {
        NametagStyle st = NametagSync.get(id);
        return st != null ? NameStyler.gradient(name, st, Style.EMPTY.withFont(Draw.UI_FONT), NameStyler.time()) : Draw.ui(name);
    }

    private static java.time.LocalDate day(long ms) {
        return java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate();
    }

    /** « Today », « Yesterday », « Jul 19 » (avec l'année si ce n'est pas celle-ci). */
    private static String dayLabel(long ms) {
        var d = day(ms);
        var today = java.time.LocalDate.now();
        if (d.equals(today)) return "Today";
        if (d.equals(today.minusDays(1))) return "Yesterday";
        return d.format(java.time.format.DateTimeFormatter.ofPattern(d.getYear() == today.getYear() ? "MMM d" : "MMM d, yyyy", Locale.ENGLISH));
    }

    /** Heure du jour, sinon le jour : colonne de droite de la liste. */
    private static String when(long ms) {
        return day(ms).equals(java.time.LocalDate.now()) ? Friends.time(ms) : dayLabel(ms);
    }

    private float friendList(GuiGraphics g, List<Friends.Friend> list, int mx, int my, float a) {
        if (list.isEmpty()) {
            Draw.icon(g, Icons.FRIENDS, lx + lw / 2, ly + lh / 2 - 16, 20, Draw.withAlpha(Theme.TEXT_MUTED, a));
            Draw.centered(g, "No friends yet", lx + lw / 2, ly + lh / 2 + 2, 0.85f, Draw.withAlpha(Theme.TEXT_DIM, a));
            Draw.centered(g, "Add a player who has the mod", lx + lw / 2, ly + lh / 2 + 13, 0.72f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            return 0;
        }
        List<Friends.Friend> sorted = new ArrayList<>(list);
        Map<UUID, Friends.Message> last = new HashMap<>();
        for (Friends.Friend f : sorted) {
            List<Friends.Message> c = Friends.chat(f.id());
            if (!c.isEmpty()) last.put(f.id(), c.get(c.size() - 1));
        }
        sorted.sort((p, q) -> {
            long tp = last.containsKey(p.id()) ? last.get(p.id()).created() : 0, tq = last.containsKey(q.id()) ? last.get(q.id()).created() : 0;
            if (tp != tq) return Long.compare(tq, tp);
            return p.online() != q.online() ? (p.online() ? -1 : 1) : p.name().compareToIgnoreCase(q.name());
        });
        float rowH = 30, gap = 3;
        for (int i = 0; i < sorted.size(); i++) {
            Friends.Friend f = sorted.get(i);
            float y = ly + 3 + i * (rowH + gap) - scroll.value;
            if (y + rowH < ly || y > ly + lh) continue;
            float e = rowAnim(i), ra = a * e, x = lx + 3 + (1 - e) * 12, w = lw - 6;
            boolean hv = inside(mx, my, x, y, w, rowH) && my >= ly && my < ly + lh;
            pointer |= hv;
            boolean isSel = f.id().equals(selected);
            Spring hs = rowHover.computeIfAbsent(f.id(), k -> Motion.hover(0));
            hs.update(dt, isSel ? 1 : hv ? 0.6f : 0);
            int fill = Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, hs.value);
            Draw.rrect(g, x, y, w, rowH, 7, Draw.withAlpha(fill, 0.95f * ra));
            if (hs.value > 0.01f) Draw.ring(g, x, y, w, rowH, 7, Draw.withAlpha(0xFFFFFF, (isSel ? 0.4f : 0.25f) * hs.value * ra));
            avatar(g, f.id(), f.name(), x + 5, y + 5, 20, ra);
            Draw.rrect(g, x + 18.5f, y + 18.5f, 8, 8, 4f, Draw.withAlpha(fill, ra));
            Draw.rrect(g, x + 19.5f, y + 19.5f, 6, 6, 3f, Draw.withAlpha(f.online() ? 0x5EE6A8 : 0x5E5978, ra));

            Friends.Message m = last.get(f.id());
            String right = m != null ? when(m.created()) : "";
            float rwid = right.isEmpty() ? 0 : Draw.width(right, 0.68f) + 4;
            float nmax = w - 36 - rwid;
            if (Draw.width(f.name(), 0.95f) <= nmax) Draw.text(g, styledName(f.id(), f.name()), x + 31, y + 5.5f, 0.95f, Draw.withAlpha(Theme.TEXT, ra));
            else Draw.text(g, Draw.fit(f.name(), 0.95f, nmax), x + 31, y + 5.5f, 0.95f, Draw.withAlpha(Theme.TEXT, ra));
            if (!right.isEmpty()) Draw.text(g, right, x + w - 5 - Draw.width(right, 0.68f), y + 6.5f, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, ra));

            int unread = Friends.unread(f.id());
            String preview;
            int pc;
            if (unread > 0 && m != null) {
                preview = (m.mine() ? "You: " : "") + (gg.aurora.Media.imageId(m.text()) != null ? "Picture" : m.text());
                pc = Theme.TEXT;
            } else if (f.online() && f.server() != null && !f.server().isEmpty()) {
                preview = f.server();
                pc = Theme.TEXT_DIM;
            } else if (m != null) {
                preview = (m.mine() ? "You: " : "") + (gg.aurora.Media.imageId(m.text()) != null ? "Picture" : m.text());
                pc = Theme.TEXT_DIM;
            } else {
                preview = Friends.lastSeen(f);
                pc = f.online() ? 0x5EE6A8 : Theme.TEXT_MUTED;
            }
            float badge = unread > 0 ? 14 : 0;
            Draw.text(g, Draw.fit(preview, 0.8f, w - 36 - badge), x + 31, y + 17, 0.8f, Draw.withAlpha(pc, ra));
            if (unread > 0) {
                String n = unread > 9 ? "9+" : String.valueOf(unread);
                float bw = Math.max(10, Draw.width(n, 0.62f) + 5);
                Draw.rrect(g, x + w - 5 - bw, y + 16.5f, bw, 9, 4.5f, Draw.withAlpha(Theme.accent(), ra));
                Draw.centered(g, n, x + w - 5 - bw / 2, y + 18, 0.62f, Draw.withAlpha(Theme.on(Theme.accent()), ra));
            }
            UUID id = f.id();
            hit(x, y, w, rowH, () -> {
                if (my >= ly && my < ly + lh) select(id);
            });
        }
        return sorted.size() * (rowH + gap) + 3;
    }

    private float requestList(GuiGraphics g, List<Friends.Request> in, List<Friends.Request> out, int mx, int my, float a) {
        float y = ly + 4 - scroll.value, rowH = 24;
        int i = 0;
        Draw.text(g, "Received", lx + 8, y + 2, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
        y += 12;
        if (in.isEmpty()) {
            Draw.text(g, "No requests received", lx + 8, y + 2, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            y += 14;
        }
        for (Friends.Request r : in) {
            float e = rowAnim(i++), ra = a * e, x = lx + 4 + (1 - e) * 12, w = lw - 8;
            Draw.glass(g, x, y, w, rowH, 6, Draw.withAlpha(Theme.ROW, 0.95f * ra), Draw.withAlpha(Theme.accent(), 0.35f * ra));
            avatar(g, r.id(), r.name(), x + 4, y + 4, ra);
            Draw.text(g, styledName(r.id(), r.name()), x + 25, y + 4, 0.9f, Draw.withAlpha(Theme.TEXT, ra));
            Draw.text(g, "wants to be your friend", x + 25, y + 14, 0.68f, Draw.withAlpha(Theme.TEXT_MUTED, ra));
            float b1 = x + w - 40, b2 = x + w - 20;
            boolean h1 = inside(mx, my, b1, y + 5, 16, 14), h2 = inside(mx, my, b2, y + 5, 16, 14);
            pointer |= h1 || h2;
            Draw.rrect(g, b1, y + 5, 16, 14, 7, Draw.withAlpha(h1 ? 0x5EE6A8 : Draw.lerpColor(Theme.ROW_HOVER, 0x5EE6A8, 0.35f), ra));
            Draw.icon(g, Icons.CHECK, b1 + 8, y + 12, 8, Draw.withAlpha(h1 ? 0x10301F : 0xFFFFFF, ra));
            Draw.rrect(g, b2, y + 5, 16, 14, 7, Draw.withAlpha(h2 ? 0xF2545B : Draw.lerpColor(Theme.ROW_HOVER, 0xF2545B, 0.3f), ra));
            Draw.centered(g, "×", b2 + 8, y + 7.5f, 1f, Draw.withAlpha(0xFFFFFF, ra));
            hit(b1, y + 5, 16, 14, () -> Friends.respond(r.id(), true, err -> {
                flash(err == null ? r.name() + " is now your friend" : err, err != null);
                click(err == null ? 1.3f : 0.7f);
            }));
            hit(b2, y + 5, 16, 14, () -> Friends.respond(r.id(), false, err -> {
                flash(err == null ? "Request from " + r.name() + " ignored" : err, err != null);
                click(0.85f);
            }));
            y += rowH + 3;
        }
        y += 6;
        Draw.text(g, "Sent", lx + 8, y + 2, 0.75f, Draw.withAlpha(Theme.TEXT_DIM, a));
        y += 12;
        if (out.isEmpty()) {
            Draw.text(g, "No pending requests", lx + 8, y + 2, 0.75f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            y += 14;
        }
        for (Friends.Request r : out) {
            float e = rowAnim(i++), ra = a * e, x = lx + 4 + (1 - e) * 12, w = lw - 8;
            Draw.rrect(g, x, y, w, rowH, 6, Draw.withAlpha(Theme.ROW, 0.8f * ra));
            avatar(g, r.id(), r.name(), x + 4, y + 4, ra);
            Draw.text(g, r.name(), x + 25, y + 4, 0.9f, Draw.withAlpha(Theme.TEXT, ra));
            Draw.text(g, "Pending…", x + 25, y + 14, 0.68f, Draw.withAlpha(0xF5B54A, ra));
            float b2 = x + w - 20;
            boolean h2 = inside(mx, my, b2, y + 5, 16, 14);
            pointer |= h2;
            Draw.rrect(g, b2, y + 5, 16, 14, 7, Draw.withAlpha(h2 ? 0xF2545B : Theme.ROW_HOVER, ra));
            Draw.centered(g, "×", b2 + 8, y + 7.5f, 1f, Draw.withAlpha(0xFFFFFF, ra));
            hit(b2, y + 5, 16, 14, () -> {
                Friends.remove(r.id());
                flash("Request to " + r.name() + " cancelled", false);
                click(0.85f);
            });
            y += rowH + 3;
        }
        return y + scroll.value - ly;
    }

    private void conversation(GuiGraphics g, Friends.Friend f, int mx, int my, float a) {
        Friends.viewing = f.id();
        Friends.viewingAt = System.currentTimeMillis();
        Friends.markRead(f.id());
        Friends.loadHistory(f.id());

        avatar(g, f.id(), f.name(), rx + 7, ry + 3, 16, a);
        if (f.online()) {
            Draw.rrect(g, rx + 18, ry + 14, 7, 7, 3.5f, Draw.withAlpha(Theme.PANEL, a));
            Draw.rrect(g, rx + 19, ry + 15, 5, 5, 2.5f, Draw.withAlpha(0x5EE6A8, a));
        }
        Draw.text(g, styledName(f.id(), f.name()), rx + 29, ry + 3, 0.95f, Draw.withAlpha(Theme.TEXT, a));
        boolean onServer = f.online() && f.server() != null && !f.server().isEmpty();
        String seen = (onServer ? f.server() : Friends.lastSeen(f)) + (f.discord() == null || f.discord().isEmpty() ? "" : "  ·  Discord : " + f.discord());
        Draw.text(g, Draw.fit(seen, 0.72f, rw * 0.5f), rx + 29, ry + 13, 0.72f, Draw.withAlpha(onServer ? Theme.TEXT_DIM : f.online() ? 0x5EE6A8 : Theme.TEXT_MUTED, a));

        float bs = 16, by = ry + 3, mbx = rx + rw - 6 - bs;
        boolean mh = inside(mx, my, mbx, by, bs, bs);
        pointer |= mh;
        Draw.rrect(g, mbx, by, bs, bs, 5, Draw.withAlpha(menuOpen || mh ? Theme.ROW_HOVER : Theme.ROW, 0.95f * a));
        for (int i = 0; i < 3; i++) Draw.rect(g, mbx + 4.5f, by + 5 + i * 2.7f, 7, 1, Draw.withAlpha(Theme.TEXT, a));
        hit(mbx, by, bs, bs, () -> {
            menuOpen = !menuWasOpen;
            confirmRemoveUntil = 0;
            click(menuOpen ? 1.05f : 0.9f);
        });

        String act = null;
        Runnable run = null;
        boolean done = false;
        if (gg.aurora.Host.invitedBy(f.id())) {
            act = "Join world";
            run = () -> gg.aurora.Host.join(f.id());
        } else if (f.server() != null) {
            act = "Join game";
            run = () -> Friends.join(f);
        } else if (gg.aurora.Host.canHost() && f.online()) {
            done = gg.aurora.Host.invited(f.id());
            act = done ? "Invited" : "Invite";
            run = done ? null : () -> gg.aurora.Host.invite(f, err -> flash(err == null ? f.name() + " invited to your world" : err, err != null));
        }
        if (act != null) {
            float aw = Draw.width(act, 0.8f) + (done ? 22 : 16), ax = mbx - 4 - aw;
            boolean ahv = run != null && inside(mx, my, ax, by, aw, bs);
            pointer |= ahv;
            int col = done ? Theme.ROW : Theme.accent();
            Draw.rrect(g, ax, by, aw, bs, 5, Draw.withAlpha(Draw.lerpColor(col, 0xFFFFFF, ahv ? 0.12f : 0), 0.95f * a));
            int fg = done ? Theme.TEXT_MUTED : Theme.on(col);
            if (done) Draw.icon(g, Icons.CHECK, ax + 8, by + bs / 2, 7, Draw.withAlpha(fg, a));
            Draw.text(g, act, ax + (done ? 15 : 11), by + 4.6f, 0.8f, Draw.withAlpha(fg, a));
            if (run != null) hit(ax, by, aw, bs, run);
        }
        Draw.rect(g, rx, ry + HEAD, rw, 0.7f, Draw.withAlpha(0xFFFFFF, 0.08f * a));

        float iy = ry + rh - 6 - 20;
        float cy = ry + HEAD + 1, ch = iy - 4 - cy;
        List<Friends.Message> msgs = Friends.chat(f.id());
        float maxW = rw * 0.62f;
        List<Laid> laid = new ArrayList<>();
        float total = 0;
        Friends.Message prev = null;
        for (Friends.Message m : msgs) {
            boolean newDay = prev == null || !day(prev.created()).equals(day(m.created()));
            boolean head = newDay || prev.mine() != m.mine() || m.created() - prev.created() > 5 * 60_000;
            float above = (newDay ? 16 : 0) + (head ? (prev == null || newDay ? 9 : 13) : 3);
            String img = gg.aurora.Media.imageId(m.text());
            if (img != null) {
                float[] sz = imageSize(gg.aurora.Media.image(img), maxW - 6);
                laid.add(new Laid(m, null, img, sz, newDay, head));
                total += above + sz[1] + 6;
            } else {
                List<String> lines = wrap(m.text(), maxW - 14, 0.88f);
                laid.add(new Laid(m, lines, null, null, newDay, head));
                total += above + lines.size() * 9.5f + 9;
            }
            prev = m;
        }
        total += 4;
        float maxScroll = Math.max(0, total - ch);
        chatScrollTarget = Math.max(0, Math.min(maxScroll, chatScrollTarget));
        chatScroll.update(dt, chatScrollTarget);
        g.enableScissor((int) rx, (int) cy, (int) Math.ceil(rx + rw), (int) Math.ceil(cy + ch));
        if (msgs.isEmpty()) {
            avatar(g, f.id(), f.name(), rx + rw / 2 - 12, cy + ch / 2 - 22, 24, a);
            Draw.centered(g, "Say hi to " + f.name() + " !", rx + rw / 2, cy + ch / 2 + 8, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        }
        float y = cy + Math.max(0, ch - total) - (maxScroll - chatScroll.value);
        float side = 10;
        for (Laid o : laid) {
            Friends.Message m = o.m();
            if (o.newDay()) {
                String dl = dayLabel(m.created());
                float dw = Draw.width(dl, 0.62f), mid = rx + rw / 2;
                Draw.rect(g, rx + side, y + 8, rw / 2 - side - dw / 2 - 8, 0.7f, Draw.withAlpha(0xFFFFFF, 0.12f * a));
                Draw.rect(g, mid + dw / 2 + 8, y + 8, rw / 2 - side - dw / 2 - 8, 0.7f, Draw.withAlpha(0xFFFFFF, 0.12f * a));
                Draw.centered(g, dl, mid, y + 5.5f, 0.62f, Draw.withAlpha(Theme.TEXT_MUTED, a));
                y += 16;
            }
            boolean first = o.head() && (o.newDay() || o == laid.get(0));
            y += o.head() ? (first ? 9 : 13) : 3;
            float bw, bh;
            if (o.lines() == null) {
                bw = o.size()[0] + 6;
                bh = o.size()[1] + 6;
            } else {
                float w = 0;
                for (String l : o.lines()) w = Math.max(w, Draw.width(l, 0.88f));
                bw = w + 14;
                bh = o.lines().size() * 9.5f + 9;
            }
            float bx = m.mine() ? rx + rw - side - bw : rx + side;
            if (o.head()) {
                String tm = Friends.time(m.created());
                float tx = m.mine() ? bx + bw - Draw.width(tm, 0.58f) : bx;
                Draw.text(g, tm, tx, y - 7.5f, 0.58f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            }
            int bg = m.mine() ? Draw.lerpColor(Theme.accent(), Theme.PANEL, 0.3f) : Theme.ROW_HOVER;
            Draw.rrect(g, bx, y, bw, bh, 6, Draw.withAlpha(bg, a));
            Draw.rect(g, m.mine() ? bx + bw - 6 : bx, y + bh - 6, 6, 6, Draw.withAlpha(bg, a));
            if (o.lines() == null) {
                gg.aurora.Media.Image im = gg.aurora.Media.image(o.img());
                float[] sz = o.size();
                if (im.texture() != null) {
                    Draw.image(g, im.at(System.currentTimeMillis()), bx + 3, y + 3, sz[0], sz[1], im.w(), im.h(), 0, 0, im.w(), im.h(), Draw.withAlpha(0xFFFFFF, a));
                } else {
                    Draw.centered(g, im.failed() ? "Picture expired" : "Loading…", bx + bw / 2, y + bh / 2 - 3, 0.75f, Draw.withAlpha(0xFFFFFF, 0.7f * a));
                }
            } else {
                float ty = y + 4.6f;
                for (String l : o.lines()) {
                    Draw.text(g, l, bx + 7, ty, 0.88f, Draw.withAlpha(m.mine() ? Theme.on(bg) : Theme.TEXT, a));
                    ty += 9.5f;
                }
            }
            y += bh;
        }
        g.disableScissor();

        float ix = rx + 6, iw = rw - 12, ih = 20;
        boolean fc = focus == Field.CHAT;
        Draw.rrect(g, ix, iy, iw, ih, 7, Draw.withAlpha(Theme.ROW, 0.95f * a));
        Draw.ring(g, ix, iy, iw, ih, 7, Draw.withAlpha(fc ? Theme.accent() : 0xFFFFFF, (fc ? 0.6f : 0.08f) * a));
        float pbx = ix + 3, pby = iy + 3, pbs = 14;
        boolean ph = inside(mx, my, pbx, pby, pbs, pbs);
        pointer |= ph;
        Draw.rrect(g, pbx, pby, pbs, pbs, 4, Draw.withAlpha(ph ? Theme.ROW_HOVER : 0x2A2A2A, 0.95f * a));
        if (sendingImage) Draw.centered(g, "…", pbx + pbs / 2, pby + 3, 0.9f, Draw.withAlpha(Theme.TEXT, a));
        else Draw.icon(g, Icons.IMAGE, pbx + pbs / 2, pby + pbs / 2, 8, Draw.withAlpha(Theme.TEXT, a));
        hit(pbx, pby, pbs, pbs, this::pickImage);

        float sbx = ix + iw - 3 - pbs, gbw = 22, gbx = sbx - 3 - gbw;
        float tx0 = pbx + pbs + 6, tmax = gbx - 6 - tx0;
        String shown = chatInput;
        while (!shown.isEmpty() && Draw.width(shown, 0.85f) > tmax) shown = shown.substring(1);
        if (chatInput.isEmpty()) Draw.text(g, Draw.fit("Message " + f.name(), 0.85f, tmax), tx0, iy + 6.2f, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        else Draw.text(g, shown, tx0, iy + 6.2f, 0.85f, Draw.withAlpha(Theme.TEXT, a));
        if (fc && caret()) Draw.rrect(g, tx0 + 0.5f + Draw.width(shown, 0.85f), iy + 5.5f, 0.8f, 9, 0.4f, Draw.withAlpha(0xFFFFFF, a));
        pointer |= inside(mx, my, tx0, iy, tmax, ih);
        hit(tx0 - 3, iy, tmax + 6, ih, () -> focus = Field.CHAT);

        boolean gh = inside(mx, my, gbx, pby, gbw, pbs);
        pointer |= gh;
        Draw.rrect(g, gbx, pby, gbw, pbs, 4, Draw.withAlpha(gifOpen ? Theme.accent() : gh ? Theme.ROW_HOVER : 0x2A2A2A, 0.95f * a));
        Draw.centered(g, "GIF", gbx + gbw / 2, pby + 3.8f, 0.7f, Draw.withAlpha(gifOpen ? Theme.on(Theme.accent()) : Theme.TEXT, a));
        hit(gbx, pby, gbw, pbs, this::toggleGifs);

        boolean ready = !chatInput.isBlank();
        boolean sh = inside(mx, my, sbx, pby, pbs, pbs);
        pointer |= sh && ready;
        Draw.rrect(g, sbx, pby, pbs, pbs, 4, Draw.withAlpha(ready ? Draw.lerpColor(Theme.accent(), 0xFFFFFF, sh ? 0.15f : 0) : 0x2A2A2A, 0.95f * a));
        Draw.icon(g, Icons.CHEVRONS, sbx + pbs / 2, pby + pbs / 2, 7, Draw.withAlpha(ready ? Theme.on(Theme.accent()) : Theme.TEXT_MUTED, a));
        hit(sbx, pby, pbs, pbs, this::sendChat);

        if (ph) {
            String tip = "Send a picture  ·  Ctrl+V pastes a copied picture or link";
            float tw = Draw.width(tip, 0.72f) + 10;
            Draw.rrect(g, pbx, iy - 15, tw, 12, 3, Draw.withAlpha(0x0A0A0A, 0.96f * a));
            Draw.text(g, tip, pbx + 5, iy - 12, 0.72f, Draw.withAlpha(Theme.TEXT, a));
        }
        if (gifOpen) gifPanel(g, mx, my, a, iy);

        if (menuOpen) {
            boolean confirm = System.currentTimeMillis() < confirmRemoveUntil;
            String[] items = {"Profile", confirm ? "Confirm remove?" : "Remove friend"};
            float mw = 0;
            for (String s : items) mw = Math.max(mw, Draw.width(s, 0.82f));
            mw += 16;
            float mxp = mbx + bs - mw, myp = by + bs + 3, ihh = 16;
            hit(mxp, myp, mw, items.length * ihh + 4, () -> menuOpen = true);
            Draw.glow(g, mxp, myp + 3, mw, items.length * ihh + 4, 8, Draw.withAlpha(0x000000, 0.45f * a));
            Draw.rrect(g, mxp, myp, mw, items.length * ihh + 4, 6, Draw.withAlpha(Theme.PANEL, 0.98f * a));
            Draw.ring(g, mxp, myp, mw, items.length * ihh + 4, 6, Draw.withAlpha(0xFFFFFF, 0.1f * a));
            for (int i = 0; i < items.length; i++) {
                float iyy = myp + 2 + i * ihh;
                boolean hv = inside(mx, my, mxp + 2, iyy, mw - 4, ihh);
                pointer |= hv;
                boolean danger = i == 1;
                if (hv || danger && confirm) Draw.rrect(g, mxp + 2, iyy, mw - 4, ihh, 4, Draw.withAlpha(danger ? 0xF2545B : Theme.ROW_HOVER, (danger ? 0.85f : 0.95f) * a));
                Draw.text(g, items[i], mxp + 8, iyy + 4.5f, 0.82f, Draw.withAlpha(danger && !(hv || confirm) ? 0xF2545B : Theme.TEXT, a));
                if (i == 0) hit(mxp + 2, iyy, mw - 4, ihh, () -> minecraft.setScreen(ProfileScreen.open(host(), f.id())));
                else hit(mxp + 2, iyy, mw - 4, ihh, () -> {
                    if (System.currentTimeMillis() < confirmRemoveUntil) {
                        Friends.remove(f.id());
                        flash(f.name() + " removed from your friends", false);
                        selected = null;
                        click(0.7f);
                    } else {
                        confirmRemoveUntil = System.currentTimeMillis() + 3000;
                        menuOpen = true;
                        click(0.9f);
                    }
                });
            }
        }
    }

    /** A chat message laid out for this frame: wrapped text lines, or an image id with its display size. */
    private record Laid(Friends.Message m, List<String> lines, String img, float[] size, boolean newDay, boolean head) {}

    private boolean sendingImage;

    private boolean gifOpen, gifLoading, gifFocus;
    private String gifQuery = "", gifShownQuery = null, gifError;
    private List<gg.aurora.Media.Gif> gifs = List.of();
    private float gifScroll;
    private long gifTypedAt;

    private void toggleGifs() {
        gifOpen = !gifOpen;
        gifFocus = gifOpen;
        if (gifOpen && gifShownQuery == null) runGifSearch();
        click(gifOpen ? 1.1f : 0.9f);
    }

    private void runGifSearch() {
        String q = gifQuery;
        gifShownQuery = q;
        gifLoading = true;
        gifError = null;
        gg.aurora.Media.searchGifs(q, (list, err) -> {
            if (!q.equals(gifQuery)) return;
            gifLoading = false;
            gifs = list;
            gifError = err;
            gifScroll = 0;
        });
    }

    private void gifPanel(GuiGraphics g, int mx, int my, float a, float iy) {
        if (!gifQuery.equals(gifShownQuery) && System.currentTimeMillis() - gifTypedAt > 400) runGifSearch();
        float pw = rw - 12, ph = Math.min(150, rh - 60), px = rx + 6, py = iy - 4 - ph;
        hit(px, py, pw, ph, () -> {});
        Draw.glow(g, px, py + 3, pw, ph, 10, Draw.withAlpha(0x000000, 0.45f * a));
        Draw.rrect(g, px, py, pw, ph, 8, Draw.withAlpha(Theme.PANEL, 0.98f * a));
        Draw.ring(g, px, py, pw, ph, 8, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        float sx = px + 6, sy = py + 6, sw = pw - 12;
        Draw.rrect(g, sx, sy, sw, 14, 5, Draw.withAlpha(0x000000, 0.3f * a));
        Draw.ring(g, sx, sy, sw, 14, 5, Draw.withAlpha(gifFocus ? Theme.accent() : 0xFFFFFF, (gifFocus ? 0.7f : 0.12f) * a));
        Draw.icon(g, Icons.SEARCH, sx + 9, sy + 7, 7, Draw.withAlpha(Theme.TEXT_MUTED, a));
        if (gifQuery.isEmpty()) Draw.text(g, "Search GIFs (Klipy)", sx + 17, sy + 3.6f, 0.78f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        else Draw.text(g, gifQuery + (gifFocus && caret() ? "|" : ""), sx + 17, sy + 3.6f, 0.78f, Draw.withAlpha(Theme.TEXT, a));
        hit(sx, sy, sw, 14, () -> gifFocus = true);
        float gy = sy + 19, gh = py + ph - 5 - gy;
        if (gifError != null) {
            Draw.centered(g, gifError, px + pw / 2, gy + gh / 2 - 4, 0.8f, Draw.withAlpha(0xF07878, a));
            return;
        }
        if (gifLoading && gifs.isEmpty()) {
            Draw.centered(g, "Loading…", px + pw / 2, gy + gh / 2 - 4, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            return;
        }
        if (gifs.isEmpty()) {
            Draw.centered(g, "No GIF found", px + pw / 2, gy + gh / 2 - 4, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            return;
        }
        int cols = Math.max(2, (int) ((pw - 12) / 62));
        float cw = (pw - 12 - (cols - 1) * 4) / cols, chh = cw * 0.7f;
        float content = ((gifs.size() + cols - 1) / cols) * (chh + 4);
        gifScroll = Math.max(0, Math.min(Math.max(0, content - gh), gifScroll));
        g.enableScissor((int) px + 6, (int) gy, (int) (px + pw - 6), (int) (gy + gh));
        long now = System.currentTimeMillis();
        for (int i = 0; i < gifs.size(); i++) {
            gg.aurora.Media.Gif gf = gifs.get(i);
            float cx = px + 6 + (i % cols) * (cw + 4), cy = gy + (i / cols) * (chh + 4) - gifScroll;
            if (cy + chh < gy || cy > gy + gh) continue;
            boolean hv = inside(mx, my, cx, cy, cw, chh) && my >= gy && my < gy + gh;
            pointer |= hv;
            Draw.rrect(g, cx, cy, cw, chh, 4, Draw.withAlpha(Theme.ROW, a));
            var im = gg.aurora.PlayerPages.remoteImage(gf.preview());
            if (im != null && !im.failed() && !im.frames().isEmpty()) {
                float k = Math.max(cw / im.w(), chh / im.h()), iw = im.w() * k, ih = im.h() * k;
                g.enableScissor((int) Math.max(cx, px + 6), (int) Math.max(cy, gy), (int) Math.min(cx + cw, px + pw - 6), (int) Math.min(cy + chh, gy + gh));
                Draw.image(g, im.at(now), cx + (cw - iw) / 2, cy + (chh - ih) / 2, iw, ih, im.w(), im.h(), 0, 0, im.w(), im.h(), Draw.withAlpha(0xFFFFFF, a));
                g.disableScissor();
                g.enableScissor((int) px + 6, (int) gy, (int) (px + pw - 6), (int) (gy + gh));
            }
            if (hv) Draw.ring(g, cx, cy, cw, chh, 4, Draw.withAlpha(Theme.accent(), 0.9f * a));
            hit(cx, Math.max(gy, cy), cw, Math.min(chh, gy + gh - cy), () -> sendGif(gf));
        }
        g.disableScissor();
        Draw.text(g, "Powered by KLIPY", px + pw - 8 - Draw.width("Powered by KLIPY", 0.6f), py + ph + 2 - 9, 0.6f, Draw.withAlpha(Theme.TEXT_MUTED, 0.8f * a));
    }

    private void sendGif(gg.aurora.Media.Gif gf) {
        if (selected == null || sendingImage) return;
        sendingImage = true;
        gifOpen = false;
        gifFocus = false;
        click(1.2f);
        gg.aurora.Media.sendGifUrl(selected, gf.url(), this::imageDone);
    }

    /** Taille d'affichage d'une image de message : dans maxW x 110, sans agrandir. */
    private static float[] imageSize(gg.aurora.Media.Image im, float maxW) {
        if (im.texture() == null) return new float[]{90, 34};
        float k = Math.min(1f, Math.min(maxW / im.w(), 110f / im.h()));
        k = Math.min(k, 160f / Math.max(im.w(), im.h()));
        return new float[]{Math.max(8, im.w() * k), Math.max(8, im.h() * k)};
    }

    private void imageDone(String err) {
        sendingImage = false;
        if (err != null) flash(err, true);
        else chatScrollTarget = 0;
    }

    private void pickImage() {
        if (selected == null || sendingImage) return;
        click(1.1f);
        UUID to = selected;
        gg.aurora.Media.pickAndSend(to, this::imageDone);
    }

    /** Ctrl+V : image copiée (capture d'écran…) ou lien d'image -> envoyée ; sinon vrai texte collé. */
    private boolean pasteImage(String clip) {
        if (selected == null || sendingImage) return false;
        UUID to = selected;
        String link = clip == null ? "" : clip.trim();
        boolean looksImage = gg.aurora.Capes.looksLikeImageLink(link);
        if (looksImage) {
            sendingImage = true;
            gg.aurora.Media.sendLink(to, link, this::imageDone);
            return true;
        }
        if (link.isEmpty()) {
            var frames = gg.aurora.Media.clipboardImage();
            if (frames == null) return false;
            sendingImage = true;
            gg.aurora.Media.sendImage(to, frames.w(), frames.h(), frames.argb().get(0), this::imageDone);
            return true;
        }
        return false;
    }

    private static List<String> wrap(String text, float max, float scale) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String test = line.isEmpty() ? word : line + " " + word;
            if (Draw.width(test, scale) <= max || line.isEmpty()) {
                line.setLength(0);
                line.append(test);
                while (Draw.width(line.toString(), scale) > max && line.length() > 1) {
                    int cut = line.length() - 1;
                    while (cut > 1 && Draw.width(line.substring(0, cut), scale) > max) cut--;
                    out.add(line.substring(0, cut));
                    line.delete(0, cut);
                }
            } else {
                out.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (!line.isEmpty()) out.add(line.toString());
        return out;
    }

    private void select(UUID id) {
        click(1.05f);
        selected = id.equals(selected) ? null : id;
        chatScrollTarget = 0;
        chatScroll.set(0);
        focus = selected != null ? Field.CHAT : addOpen ? Field.ADD : Field.NONE;
        confirmRemoveUntil = 0;
        menuOpen = false;
    }

    private void sendRequest() {
        if (sending || addInput.isBlank()) {
            focus = Field.ADD;
            return;
        }
        sending = true;
        String name = addInput.trim();
        Friends.add(name, err -> {
            sending = false;
            if (err == null) {
                flash("Request sent to " + name, false);
                addInput = "";
                click(1.25f);
            } else {
                flash(err, true);
                click(0.7f);
            }
        });
    }

    private void sendChat() {
        if (selected == null || chatInput.isBlank()) return;
        String text = chatInput;
        chatInput = "";
        gg.aurora.module.Live.stoppedTyping();
        chatScrollTarget = 0;
        Friends.send(selected, text, err -> {
            if (err != null) flash(err, true);
        });
        click(1.15f);
    }

    @Override
    protected boolean clickPage(double mx, double my) {
        menuWasOpen = menuOpen;
        menuOpen = false;
        Field before = focus;
        focus = Field.NONE;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (inside(mx, my, h.x(), h.y(), h.w(), h.h())) {
                h.run().run();
                if (focus == Field.NONE && before == Field.CHAT && selected != null) focus = Field.CHAT;
                return true;
            }
        }
        if (selected == null && options.click(mx, my)) return true;
        if (selected != null) focus = Field.CHAT;
        return false;
    }

    @Override
    protected boolean onScrolled(double mx, double my, double sx, double sy) {
        if (gifOpen && inside(mx, my, rx, ry, rw, rh - 24)) {
            gifScroll -= (float) sy * 24;
            return true;
        }
        if (inside(mx, my, rx, ry, rw, rh)) {
            if (selected != null) chatScrollTarget += (float) sy * 24;
            else options.scroll(mx, my, sy);
        } else {
            scrollTarget -= (float) sy * 28;
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        String c = event.codepointAsString();
        if (gifOpen && gifFocus && event.isAllowedChatCharacter() && gifQuery.length() < 40) {
            gifQuery += c;
            gifTypedAt = System.currentTimeMillis();
            return true;
        }
        if (focus == Field.ADD && addInput.length() < 16 && c.matches("[A-Za-z0-9_]")) {
            addInput += c;
            return true;
        }
        if (focus == Field.CHAT && event.isAllowedChatCharacter() && chatInput.length() < 256) {
            chatInput += c;
            gg.aurora.module.Live.typed();
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        boolean ctrl = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
        if (gifOpen) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                gifOpen = false;
                gifFocus = false;
                return true;
            }
            if (gifFocus && key == GLFW.GLFW_KEY_BACKSPACE) {
                if (!gifQuery.isEmpty()) gifQuery = ctrl ? "" : gifQuery.substring(0, gifQuery.length() - 1);
                gifTypedAt = System.currentTimeMillis();
                return true;
            }
            if (gifFocus && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
                if (!gifs.isEmpty()) sendGif(gifs.get(0));
                return true;
            }
        }
        if (focus != Field.NONE) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (focus == Field.ADD && !addInput.isEmpty()) addInput = ctrl ? "" : addInput.substring(0, addInput.length() - 1);
                if (focus == Field.CHAT && !chatInput.isEmpty()) chatInput = ctrl ? "" : chatInput.substring(0, chatInput.length() - 1);
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (focus == Field.ADD) sendRequest();
                else sendChat();
                return true;
            }
            if (key == GLFW.GLFW_KEY_V && ctrl) {
                String clip = minecraft.keyboardHandler.getClipboard();
                if (focus == Field.CHAT && pasteImage(clip)) return true;
                if (focus == Field.CHAT && clip != null) chatInput = (chatInput + clip.replace('\n', ' ')).substring(0, Math.min(256, chatInput.length() + clip.length()));
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && menuOpen) {
            menuOpen = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && selected != null) {
            selected = null;
            focus = addOpen ? Field.ADD : Field.NONE;
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void removed() {
        gg.aurora.module.Live.stoppedTyping();
        super.removed();
    }
}
