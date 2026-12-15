package gg.aurora.ui;

import gg.aurora.Friends;
import gg.aurora.Host;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Fenêtre « Host » du menu Échap (façon Essential) : onglets Members / General / Game Rules / Packs à gauche,
 * état du monde en bas, et la fenêtre « Add Members » pour cocher les amis à inviter.
 */
public class HostScreen extends SubScreen {
    private static final String[] TABS = {"Members", "General", "Game Rules", "Packs"};
    private static final float HEAD = 28, SIDE = 96, ROW = 22, GAP = 3;
    private static final int GREEN = 0x3FA45B, RED = 0xD9534F, ONLINE = 0x5EE6A8, PENDING = 0xF6C343;

    private record Rule(String label, String desc, GameRule<Boolean> rule) {}

    private static final List<Rule> RULES = List.of(
            new Rule("Keep inventory", "Keep your items when you die", GameRules.KEEP_INVENTORY),
            new Rule("PvP", "Players can hurt each other", GameRules.PVP),
            new Rule("Daylight cycle", "Time moves forward", GameRules.ADVANCE_TIME),
            new Rule("Weather cycle", "Rain and storms come and go", GameRules.ADVANCE_WEATHER),
            new Rule("Mob spawning", "Mobs appear naturally", GameRules.SPAWN_MOBS),
            new Rule("Mob griefing", "Creepers and endermen change blocks", GameRules.MOB_GRIEFING),
            new Rule("Phantoms", "Phantoms hunt players who skip sleep", GameRules.SPAWN_PHANTOMS),
            new Rule("Natural regeneration", "Health comes back with a full hunger bar", GameRules.NATURAL_HEALTH_REGENERATION),
            new Rule("Immediate respawn", "Skip the death screen", GameRules.IMMEDIATE_RESPAWN),
            new Rule("Fall damage", "Falling hurts", GameRules.FALL_DAMAGE),
            new Rule("Fire damage", "Fire and lava hurt", GameRules.FIRE_DAMAGE),
            new Rule("TNT explodes", "TNT can be lit", GameRules.TNT_EXPLODES),
            new Rule("Death messages", "Show deaths in chat", GameRules.SHOW_DEATH_MESSAGES),
            new Rule("Locator bar", "See where other players are", GameRules.LOCATOR_BAR));

    private static final String[] DIFFS = {"Peaceful", "Easy", "Normal", "Hard"};
    private static final String[] MODES = {"Survival", "Creative", "Adventure"};
    private static final GameType[] MODE_TYPES = {GameType.SURVIVAL, GameType.CREATIVE, GameType.ADVENTURE};

    private int tab;
    private final Spring tabSlide = Motion.slide(0);
    private final Map<String, Spring> springs = new HashMap<>();
    private final List<Object[]> hits = new ArrayList<>();
    private final Spring scroll = new Spring(0, 260, 1f);
    private float scrollTarget, listH, contentH;
    private final Segmented difficulty = new Segmented(), gameMode = new Segmented();
    /** Règles changées à l'instant : affichées tout de suite, le serveur les applique au tick suivant. */
    private final Map<GameRule<Boolean>, Boolean> ruleShown = new HashMap<>();

    private boolean picking;
    private final Spring pick = new Spring(0, 260, 1f);
    private float px0, py0, pw0, ph0;
    /** Les boutons de la fenêtre « Add Members » commencent à cet index de hits. */
    private int pickHits;
    private String query = "";
    private final Set<UUID> selected = new LinkedHashSet<>();
    private final Set<UUID> pending = new HashSet<>();
    private final Spring pickScroll = new Spring(0, 260, 1f);
    private float pickTarget, pickListH, pickContentH;

    public HostScreen(Screen parent) {
        super(parent, "Host");
        Friends.sync(false);
    }

    @Override
    protected boolean ownChrome() {
        return true;
    }

    @Override
    protected boolean seeThrough() {
        return true;
    }

    @Override
    protected float maxW() {
        return 380;
    }

    @Override
    protected float maxH() {
        return 260;
    }

    private IntegratedServer server() {
        return minecraft.getSingleplayerServer();
    }

    private float hv(String key, boolean on) {
        Spring s = springs.computeIfAbsent(key, k -> Motion.hover(0));
        s.update(dt, on ? 1 : 0);
        return s.value;
    }

    private void hit(float x, float y, float w, float h, Runnable r) {
        hits.add(new Object[]{x, y, w, h, r});
    }

    @Override
    protected void renderPage(GuiGraphics g, int mx, int my, float a) {
        hits.clear();
        pick.update(dt, picking ? 1 : 0);
        int bmx = picking ? -9999 : mx, bmy = picking ? -9999 : my;

        IntegratedServer server = server();
        String world = server != null ? server.getWorldData().getLevelName() : "World";

        Draw.text(g, Draw.fit(world, 1.1f, ww - 60), wx + 14, wy + 10, 1.1f, Draw.withAlpha(Theme.TEXT, a));
        closeButton(g, wx + ww - 24, wy + 6, bmx, bmy, a, this::leave);
        Draw.rect(g, wx, wy + HEAD, ww, 0.7f, Draw.withAlpha(0xFFFFFF, 0.08f * a));
        Draw.rect(g, wx + SIDE, wy + HEAD, 0.7f, wh - HEAD, Draw.withAlpha(0xFFFFFF, 0.08f * a));

        sidebar(g, bmx, bmy, a);

        float cx = wx + SIDE + 12, cw = ww - SIDE - 24, cy = wy + HEAD + 10;
        switch (tab) {
            case 0 -> members(g, cx, cy, cw, bmx, bmy, a);
            case 1 -> general(g, server, cx, cy, cw, bmx, bmy, a);
            case 2 -> rules(g, server, cx, cy, cw, bmx, bmy, a);
            default -> packs(g, server, cx, cy, cw, a);
        }

        pickHits = hits.size();
        if (pick.value > 0.01f) picker(g, mx, my, a * Draw.clamp01(pick.value));
    }

    private void sidebar(GuiGraphics g, int mx, int my, float a) {
        float tx = wx + 8, tw = SIDE - 16, ty = wy + HEAD + 10, th = 17, gap = 3;
        tabSlide.update(dt, tab);
        Draw.rrect(g, tx, ty + tabSlide.value * (th + gap), tw, th, th / 2, Draw.withAlpha(0xFFFFFF, 0.95f * a));
        for (int i = 0; i < TABS.length; i++) {
            float y = ty + i * (th + gap);
            boolean on = inside(mx, my, tx, y, tw, th);
            float e = hv("tab" + i, on && i != tab);
            if (i != tab) Draw.rrect(g, tx, y, tw, th, th / 2, Draw.withAlpha(Theme.ROW_HOVER, e * a));
            int col = i == tab ? 0x000000 : Draw.lerpColor(Theme.TEXT_DIM, Theme.TEXT, e);
            Draw.text(g, TABS[i], tx + 9, y + 5, 0.95f, Draw.withAlpha(col, a));
            pointer |= on && i != tab;
            int idx = i;
            if (i != tab) hit(tx, y, tw, th, () -> {
                click(1f);
                tab = idx;
                scrollTarget = 0;
                scroll.set(0);
            });
        }

        String status;
        int statusCol;
        if (Host.hosting() && Host.domain() != null) {
            status = "Online";
            statusCol = ONLINE;
        } else if (Host.hosting()) {
            status = "Starting…";
            statusCol = PENDING;
        } else {
            status = "Offline";
            statusCol = RED;
        }
        String version = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("minecraft")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
        float iy = wy + wh - 76;
        info(g, "Status", status, statusCol, tx + 2, iy, tw, a);
        info(g, "Host", status.equals("Online") ? minecraft.getUser().getName() : "n/a", Theme.TEXT, tx + 2, iy + 24, tw, a);
        info(g, "Version", version + " Fabric", Theme.TEXT, tx + 2, iy + 48, tw, a);
    }

    private void info(GuiGraphics g, String label, String value, int col, float x, float y, float w, float a) {
        Draw.text(g, label, x, y, 0.85f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        Draw.text(g, Draw.fit(value, 0.95f, w), x, y + 10, 0.95f, Draw.withAlpha(col, a));
    }

    private void closeButton(GuiGraphics g, float x, float y, int mx, int my, float a, Runnable action) {
        float s = 16;
        boolean on = inside(mx, my, x, y, s, s);
        float e = hv("close" + (int) x, on);
        Draw.rrect(g, x, y, s, s, s / 2, Draw.withAlpha(Theme.ROW_HOVER, e * a));
        cross(g, x + s / 2, y + s / 2, Draw.withAlpha(Draw.lerpColor(Theme.TEXT_DIM, Theme.TEXT, e), a));
        pointer |= on;
        hit(x, y, s, s, action);
    }

    /** Croix 5×5 en pixels, centrée. */
    private static void cross(GuiGraphics g, float cx, float cy, int argb) {
        float p = 1.2f, x = cx - 2.5f * p, y = cy - 2.5f * p;
        for (int i = 0; i < 5; i++) {
            Draw.rect(g, x + i * p, y + i * p, p, p, argb);
            if (i != 2) Draw.rect(g, x + (4 - i) * p, y + i * p, p, p, argb);
        }
    }

    /** Intitulé de section suivi d'un filet jusqu'au bord (« Playing [1/8] ———— »). */
    private void heading(GuiGraphics g, String label, float x, float y, float w, float a) {
        Draw.text(g, label, x, y, 0.9f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        float lw = Draw.width(label, 0.9f) + 6;
        Draw.rect(g, x + lw, y + 3.5f, w - lw, 0.7f, Draw.withAlpha(0xFFFFFF, 0.12f * a));
    }

    private float beginList(GuiGraphics g, float x, float top, float w, float bottom) {
        listH = bottom - top;
        scrollTarget = Math.max(0, Math.min(scrollTarget, Math.max(0, contentH - listH)));
        scroll.update(dt, scrollTarget);
        g.enableScissor((int) x - 1, (int) top, (int) Math.ceil(x + w + 1), (int) Math.ceil(bottom));
        return top - scroll.value;
    }

    private void endList(GuiGraphics g, float x, float top, float w, float contentTop, float y, float a) {
        contentH = y - contentTop;
        g.disableScissor();
        if (contentH > listH) {
            float th = Math.max(16, listH * listH / contentH), tt = top + (listH - th) * (scroll.value / (contentH - listH));
            Draw.rrect(g, x + w + 4, tt, 2.5f, th, 1.25f, Draw.withAlpha(0xFFFFFF, 0.22f * a));
        }
    }

    private record Member(UUID id, String name, PlayerSkin skin, boolean host, boolean joined) {}

    private List<Member> members() {
        List<Member> out = new ArrayList<>();
        UUID me = minecraft.player != null ? minecraft.player.getUUID() : null;
        Set<UUID> seen = new HashSet<>();
        if (minecraft.getConnection() != null) {
            for (PlayerInfo info : minecraft.getConnection().getOnlinePlayers()) {
                UUID id = info.getProfile().id();
                if (!seen.add(id)) continue;
                Member m = new Member(id, info.getProfile().name(), info.getSkin(), id.equals(me), true);
                if (m.host()) out.add(0, m);
                else out.add(m);
            }
        }
        for (Map.Entry<UUID, String> e : Host.invitedNames().entrySet()) {
            if (seen.add(e.getKey())) out.add(new Member(e.getKey(), e.getValue(), Friends.skin(e.getKey(), e.getValue()), false, false));
        }
        return out;
    }

    private void members(GuiGraphics g, float cx, float cy, float cw, int mx, int my, float a) {
        IntegratedServer server = server();
        List<Member> list = members();
        int joined = 0;
        for (Member m : list) if (m.joined()) joined++;
        int max = server != null ? server.getPlayerList().getMaxPlayers() : 8;
        heading(g, "Playing [" + joined + "/" + max + "]", cx, cy, cw, a);

        float by = wy + wh - 32, top = cy + 14;
        float y = beginList(g, cx, top, cw, by - 8), start = y;
        boolean inList = my >= top && my < by - 8;
        for (Member m : list) {
            memberRow(g, m, cx, y, cw, mx, my, inList, a);
            y += ROW + GAP;
        }
        if (list.size() <= 1) {
            String hint = Host.hosting() ? "Add members to invite your friends" : "Start hosting or add members to play together";
            Draw.centered(g, hint, cx + cw / 2, y + 8, 0.9f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            y += 24;
        }
        endList(g, cx, top, cw, start, y, a);

        float bw = (cw - 6) / 2, bh = 22;
        boolean hosting = Host.hosting();
        button(g, "host", hosting ? "Stop Hosting" : "Start Hosting", hosting ? RED : GREEN, cx, by, bw, bh, mx, my, true, a,
                hosting ? this::stopHosting : this::startHosting);
        button(g, "add", "Add Members", Theme.accent(), cx + bw + 6, by, bw, bh, mx, my, true, a, this::openPicker);
    }

    private void memberRow(GuiGraphics g, Member m, float x, float y, float w, int mx, int my, boolean inList, float a) {
        boolean onRow = inList && inside(mx, my, x, y, w, ROW);
        float e = hv("m" + m.id(), onRow);
        Draw.rrect(g, x, y, w, ROW, 8, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e), a));
        head(g, m.skin(), m.name(), x + 6, y + (ROW - 12) / 2, a * (m.joined() ? 1 : 0.6f));
        if (m.joined()) Draw.rrect(g, x + 15, y + ROW / 2 + 3, 4.5f, 4.5f, 2.25f, Draw.withAlpha(ONLINE, a));
        float nx = x + 24;
        Draw.text(g, m.name(), nx, y + ROW / 2 - 4, 1f, Draw.withAlpha(m.joined() ? Theme.TEXT : Theme.TEXT_DIM, a));
        if (m.host()) PixelArt.crown(g, nx + Draw.width(m.name(), 1f) + 5, y + ROW / 2 - 3.5f, 1.2f, a);
        float right = x + w - 6;
        if (!m.host()) {
            float s = 14, bx = right - s, byy = y + (ROW - s) / 2;
            boolean onX = onRow && inside(mx, my, bx, byy, s, s);
            float ex = hv("x" + m.id(), onX);
            if (e > 0.02f) {
                Draw.rrect(g, bx, byy, s, s, s / 2, Draw.withAlpha(Draw.lerpColor(Theme.ROW_HOVER, RED, ex), e * a));
                cross(g, bx + s / 2, byy + s / 2, Draw.withAlpha(Theme.TEXT, e * a));
            }
            pointer |= onX;
            if (onRow) hit(bx, byy, s, s, () -> {
                click(0.9f);
                Host.remove(m.id());
            });
            right = bx - 6;
        }
        if (!m.joined()) {
            String tag = "Invited";
            Draw.text(g, tag, right - Draw.width(tag, 0.85f), y + ROW / 2 - 3.5f, 0.85f, Draw.withAlpha(PENDING, a));
        }
    }

    private static void head(GuiGraphics g, PlayerSkin skin, String name, float x, float y, float a) {
        if (skin != null) PlayerFaceRenderer.draw(g, skin, Math.round(x), Math.round(y), 12);
        else {
            Draw.rrect(g, x, y, 12, 12, 3, Draw.withAlpha(Draw.lerpColor(Theme.accent(), Theme.TILE, 0.45f), a));
            Draw.centered(g, name.substring(0, 1).toUpperCase(Locale.ROOT), x + 6, y + 2.5f, 0.85f, Draw.withAlpha(Theme.TEXT, a));
        }
    }

    private void button(GuiGraphics g, String key, String label, int col, float x, float y, float w, float h,
                        int mx, int my, boolean enabled, float a, Runnable action) {
        boolean on = enabled && inside(mx, my, x, y, w, h);
        float e = hv("btn" + key, on);
        int fill = enabled ? Draw.lerpColor(col, 0xFFFFFF, 0.12f * e) : Draw.lerpColor(col, Theme.ROW, 0.7f);
        Draw.rrect(g, x, y, w, h, h / 2, Draw.withAlpha(fill, a));
        int text = enabled ? Theme.on(col) : Theme.TEXT_MUTED;
        Draw.centered(g, label, x + w / 2, y + (h - 8) / 2 + 0.5f, 1f, Draw.withAlpha(text, a));
        pointer |= on;
        if (enabled) hit(x, y, w, h, action);
    }

    private void startHosting() {
        click(1.1f);
        if (!Host.available()) {
            Toasts.push(Icons.GLOBE, "Hosting unavailable", "e4mc is missing from your mods", false);
            return;
        }
        String err = Host.open();
        if (err != null) Toasts.push(Icons.GLOBE, "Could not host", err, false);
    }

    private void stopHosting() {
        click(0.9f);
        Host.stop();
    }

    private void general(GuiGraphics g, IntegratedServer server, float cx, float cy, float cw, int mx, int my, float a) {
        heading(g, "World", cx, cy, cw, a);
        if (server == null) return;
        float y = cy + 14, rh = 26;

        settingRow(g, "Name", server.getWorldData().getLevelName(), cx, y, cw, a);
        y += rh + GAP;

        boolean locked = server.getWorldData().isDifficultyLocked();
        settingRow(g, "Difficulty", locked ? "Locked" : null, cx, y, cw, a);
        if (!locked) {
            float sw = difficulty.width(DIFFS, 0.75f);
            difficulty.draw(g, cx + cw - sw - 6, y + 5, 16, DIFFS, server.getWorldData().getDifficulty().ordinal(), mx, my, dt, a);
            pointer |= difficulty.hovered(mx, my);
        }
        y += rh + GAP;

        settingRow(g, "Guest game mode", null, cx, y, cw, a);
        int mode = 0;
        for (int i = 0; i < MODE_TYPES.length; i++) if (MODE_TYPES[i] == server.getDefaultGameType()) mode = i;
        float sw = gameMode.width(MODES, 0.75f);
        gameMode.draw(g, cx + cw - sw - 6, y + 5, 16, MODES, mode, mx, my, dt, a);
        pointer |= gameMode.hovered(mx, my);
        y += rh + GAP;

        String d = Host.domain();
        if (Host.hosting() && d != null) {
            settingRow(g, "Address", null, cx, y, cw, a);
            float bw = 38, bh = 16, bx = cx + cw - bw - 6;
            Draw.text(g, Draw.fit(d, 0.85f, cw - 100 - bw), bx - 6 - Math.min(Draw.width(d, 0.85f), cw - 100 - bw), y + rh / 2 - 3.5f, 0.85f,
                    Draw.withAlpha(Theme.TEXT_DIM, a));
            button(g, "copy", "Copy", Theme.ROW_HOVER, bx, y + 5, bw, bh, mx, my, true, a, () -> {
                click(1.1f);
                minecraft.keyboardHandler.setClipboard(d);
                Toasts.push(Icons.COPY, "Address copied", d, false);
            });
        }
    }

    private void settingRow(GuiGraphics g, String label, String value, float x, float y, float w, float a) {
        float rh = 26;
        Draw.rrect(g, x, y, w, rh, 8, Draw.withAlpha(Theme.ROW, a));
        Draw.text(g, label, x + 9, y + rh / 2 - 4, 1f, Draw.withAlpha(Theme.TEXT, a));
        if (value != null) {
            String v = Draw.fit(value, 0.95f, w / 2);
            Draw.text(g, v, x + w - 9 - Draw.width(v, 0.95f), y + rh / 2 - 4, 0.95f, Draw.withAlpha(Theme.TEXT_DIM, a));
        }
    }

    private void rules(GuiGraphics g, IntegratedServer server, float cx, float cy, float cw, int mx, int my, float a) {
        heading(g, "Game Rules", cx, cy, cw, a);
        if (server == null) return;
        GameRules rules = server.overworld().getGameRules();
        float top = cy + 14, bottom = wy + wh - 10, rh = 28;
        float y = beginList(g, cx, top, cw, bottom), start = y;
        boolean inList = my >= top && my < bottom;
        for (Rule r : RULES) {
            boolean live = Boolean.TRUE.equals(rules.get(r.rule()));
            Boolean shown = ruleShown.get(r.rule());
            if (shown != null && shown == live) ruleShown.remove(r.rule());
            boolean on = shown != null ? shown : live;
            boolean onRow = inList && inside(mx, my, cx, y, cw, rh);
            float e = hv("rule" + r.label(), onRow);
            Draw.rrect(g, cx, y, cw, rh, 8, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e), a));
            Draw.text(g, r.label(), cx + 9, y + 5, 1f, Draw.withAlpha(Theme.TEXT, a));
            Draw.text(g, Draw.fit(r.desc(), 0.8f, cw - 50), cx + 9, y + 16, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            Spring k = springs.computeIfAbsent("knob" + r.label(), key -> Motion.knob(on ? 1 : 0));
            k.update(dt, on ? 1 : 0);
            Draw.toggle(g, cx + cw - 29, y + (rh - 10.5f) / 2, k.value, k.velocity, a);
            pointer |= onRow;
            if (onRow) hit(cx, y, cw, rh, () -> {
                click(on ? 0.9f : 1.1f);
                boolean v = !on;
                ruleShown.put(r.rule(), v);
                server.execute(() -> server.overworld().getGameRules().set(r.rule(), v, server));
            });
            y += rh + GAP;
        }
        endList(g, cx, top, cw, start, y, a);
    }

    private void packs(GuiGraphics g, IntegratedServer server, float cx, float cy, float cw, float a) {
        heading(g, "Data packs", cx, cy, cw, a);
        if (server == null) return;
        List<net.minecraft.server.packs.repository.Pack> list;
        try {
            list = List.copyOf(server.getPackRepository().getSelectedPacks());
        } catch (RuntimeException e) {
            return;
        }
        float top = cy + 14, bottom = wy + wh - 22, rh = 24;
        float y = beginList(g, cx, top, cw, bottom), start = y;
        for (var p : list) {
            Draw.rrect(g, cx, y, cw, rh, 8, Draw.withAlpha(Theme.ROW, a));
            Draw.text(g, Draw.fit(p.getTitle().getString(), 1f, cw * 0.6f), cx + 9, y + rh / 2 - 4, 1f, Draw.withAlpha(Theme.TEXT, a));
            String id = Draw.fit(p.getId(), 0.8f, cw * 0.35f);
            Draw.text(g, id, cx + cw - 9 - Draw.width(id, 0.8f), y + rh / 2 - 3, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
            y += rh + GAP;
        }
        endList(g, cx, top, cw, start, y, a);
        Draw.text(g, "Guests get the same data packs as your world", cx, wy + wh - 16, 0.8f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    private void openPicker() {
        click(1.1f);
        picking = true;
        query = "";
        selected.clear();
        pickTarget = 0;
        pickScroll.set(0);
    }

    private void closePicker() {
        picking = false;
    }

    private List<Friends.Friend> candidates() {
        Set<UUID> inWorld = new HashSet<>();
        if (minecraft.getConnection() != null) for (PlayerInfo i : minecraft.getConnection().getOnlinePlayers()) inWorld.add(i.getProfile().id());
        String q = query.toLowerCase(Locale.ROOT);
        List<Friends.Friend> online = new ArrayList<>(), offline = new ArrayList<>();
        for (Friends.Friend f : Friends.all()) {
            if (Host.invited(f.id()) || inWorld.contains(f.id())) continue;
            if (!q.isEmpty() && !f.name().toLowerCase(Locale.ROOT).contains(q)) continue;
            (f.online() ? online : offline).add(f);
        }
        online.addAll(offline);
        return online;
    }

    private void picker(GuiGraphics g, int mx, int my, float a) {
        Draw.rrect(g, wx, wy, ww, wh, 14, Draw.withAlpha(0x000000, 0.55f * a));
        pw0 = Math.min(230, ww - 40);
        ph0 = wh - 24;
        px0 = wx + (ww - pw0) / 2;
        py0 = wy + 12 + (1 - a) * 6;
        Draw.glow(g, px0, py0 + 4, pw0, ph0, 14, Draw.withAlpha(0x000000, 0.5f * a));
        Draw.glass(g, px0, py0, pw0, ph0, 12, Draw.withAlpha(Theme.PANEL, 0.98f * a), Draw.withAlpha(0xFFFFFF, 0.14f * a));

        float x = px0 + 12, w = pw0 - 24;
        Draw.text(g, "Select friends to invite", x, py0 + 11, 1f, Draw.withAlpha(Theme.TEXT, a));
        IntegratedServer server = server();
        String world = server != null ? server.getWorldData().getLevelName() : "your world";
        Draw.text(g, Draw.fit("to " + world, 0.9f, w - 24), x, py0 + 22, 0.9f, Draw.withAlpha(Theme.TEXT_DIM, a));
        closeButton(g, px0 + pw0 - 24, py0 + 8, mx, my, a, this::closePicker);

        float sy = py0 + 38, sh = 20;
        Draw.rrect(g, x, sy, w, sh, 10, Draw.withAlpha(Theme.ROW, a));
        Draw.icon(g, Icons.SEARCH, x + 12, sy + sh / 2, 9, Draw.withAlpha(Theme.TEXT_MUTED, a));
        boolean caret = (System.currentTimeMillis() / 500) % 2 == 0;
        if (query.isEmpty()) Draw.text(g, "Search", x + 22, sy + 6, 1f, Draw.withAlpha(Theme.TEXT_MUTED, a));
        else Draw.text(g, query + (caret ? "_" : ""), x + 22, sy + 6, 1f, Draw.withAlpha(Theme.TEXT, a));

        float ly = sy + sh + 8, by = py0 + ph0 - 32;
        pickListH = by - 8 - ly;
        pickTarget = Math.max(0, Math.min(pickTarget, Math.max(0, pickContentH - pickListH)));
        pickScroll.update(dt, pickTarget);
        g.enableScissor((int) x - 1, (int) ly, (int) Math.ceil(x + w + 1), (int) Math.ceil(ly + pickListH));
        float y = ly - pickScroll.value, top = y;
        boolean inList = my >= ly && my < ly + pickListH;
        List<Friends.Friend> list = candidates();
        if (!Friends.connected) {
            empty(g, Friends.status, "Your friends will show up here", x, y, w, a);
            y += 40;
        } else if (list.isEmpty()) {
            empty(g, query.isEmpty() ? "Everyone is already invited" : "Nobody named \"" + query + "\"",
                    query.isEmpty() ? "Add more friends from the Friends page" : "Check the spelling", x, y, w, a);
            y += 40;
        } else {
            for (Friends.Friend f : list) {
                pickRow(g, f, x, y, w, mx, my, inList, a);
                y += ROW + GAP;
            }
        }
        pickContentH = y - top;
        g.disableScissor();
        if (pickContentH > pickListH) {
            float th = Math.max(16, pickListH * pickListH / pickContentH), tt = ly + (pickListH - th) * (pickScroll.value / (pickContentH - pickListH));
            Draw.rrect(g, x + w + 4, tt, 2.5f, th, 1.25f, Draw.withAlpha(0xFFFFFF, 0.22f * a));
        }

        int n = selected.size();
        button(g, "confirm", n > 1 ? "Add " + n + " Members" : "Add Members", Theme.accent(), x, by, w, 22, mx, my, n > 0, a, this::confirm);
    }

    private void empty(GuiGraphics g, String title, String sub, float x, float y, float w, float a) {
        Draw.centered(g, title, x + w / 2, y + 10, 1f, Draw.withAlpha(Theme.TEXT, a));
        Draw.centered(g, sub, x + w / 2, y + 22, 0.9f, Draw.withAlpha(Theme.TEXT_MUTED, a));
    }

    private void pickRow(GuiGraphics g, Friends.Friend f, float x, float y, float w, int mx, int my, boolean inList, float a) {
        boolean checked = selected.contains(f.id());
        boolean onRow = inList && inside(mx, my, x, y, w, ROW);
        float e = hv("p" + f.id(), onRow);
        Draw.rrect(g, x, y, w, ROW, 8, Draw.withAlpha(Draw.lerpColor(Theme.ROW, Theme.ROW_HOVER, e), a));
        head(g, Friends.skin(f.id(), f.name()), f.name(), x + 6, y + (ROW - 12) / 2, a);
        if (f.online()) Draw.rrect(g, x + 15, y + ROW / 2 + 3, 4.5f, 4.5f, 2.25f, Draw.withAlpha(ONLINE, a));
        Draw.text(g, Draw.fit(f.name(), 1f, w - 50), x + 24, y + ROW / 2 - 4, 1f, Draw.withAlpha(f.online() ? Theme.TEXT : Theme.TEXT_DIM, a));

        float s = 11, bx = x + w - s - 7, byy = y + (ROW - s) / 2;
        Spring c = springs.computeIfAbsent("chk" + f.id(), k -> Motion.hover(checked ? 1 : 0));
        c.update(dt, checked ? 1 : 0);
        Draw.rrect(g, bx, byy, s, s, 3, Draw.withAlpha(Draw.lerpColor(0x2A2A2A, Theme.accent(), c.value), a));
        Draw.ring(g, bx, byy, s, s, 3, Draw.withAlpha(0xFFFFFF, (0.18f + 0.2f * e) * (1 - c.value) * a));
        if (c.value > 0.05f) Draw.icon(g, Icons.CHECK, bx + s / 2, byy + s / 2, 8, Draw.withAlpha(Theme.on(Theme.accent()), c.value * a));
        pointer |= onRow;
        if (onRow) hit(x, y, w, ROW, () -> {
            click(checked ? 0.9f : 1.1f);
            if (!selected.remove(f.id())) selected.add(f.id());
        });
    }

    private void confirm() {
        click(1.1f);
        for (UUID id : List.copyOf(selected)) {
            Friends.Friend f = Friends.get(id);
            if (f == null || !pending.add(id)) continue;
            Host.invite(f, err -> {
                pending.remove(id);
                if (err != null) Toasts.push(Icons.GLOBE, "Could not invite " + f.name(), err, false);
                else Toasts.push(Icons.GLOBE, f.name() + " invited", "They can join from their Friends page", false);
            });
        }
        selected.clear();
        closePicker();
    }

    @Override
    protected boolean clickPage(double mx, double my) {
        if (!picking) {
            IntegratedServer server = server();
            if (tab == 1 && server != null) {
                int d = server.getWorldData().isDifficultyLocked() ? -1 : difficulty.hit(mx, my);
                if (d >= 0) {
                    click(1f);
                    Difficulty diff = Difficulty.values()[d];
                    server.execute(() -> server.setDifficulty(diff, false));
                    return true;
                }
                int m = gameMode.hit(mx, my);
                if (m >= 0) {
                    click(1f);
                    GameType type = MODE_TYPES[m];
                    server.execute(() -> server.setDefaultGameType(type));
                    return true;
                }
            }
        }
        List<Object[]> live = picking ? List.copyOf(hits.subList(Math.min(pickHits, hits.size()), hits.size())) : List.copyOf(hits);
        for (Object[] h : live) {
            if (inside(mx, my, (float) h[0], (float) h[1], (float) h[2], (float) h[3])) {
                ((Runnable) h[4]).run();
                return true;
            }
        }
        if (picking && !inside(mx, my, px0, py0, pw0, ph0)) closePicker();
        return picking;
    }

    @Override
    protected boolean onScrolled(double mx, double my, double sx, double sy) {
        if (picking) pickTarget -= (float) sy * (ROW + GAP) * 2;
        else scrollTarget -= (float) sy * (ROW + GAP) * 2;
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        String c = event.codepointAsString();
        if (picking && query.length() < 16 && c.matches("[A-Za-z0-9_]")) {
            query += c;
            pickTarget = 0;
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (picking) {
            if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
                closePicker();
                return true;
            }
            if (event.key() == GLFW.GLFW_KEY_BACKSPACE && !query.isEmpty()) {
                boolean ctrl = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
                query = ctrl ? "" : query.substring(0, query.length() - 1);
                return true;
            }
            if ((event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) && !selected.isEmpty()) {
                confirm();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean typing() {
        return picking;
    }

    @Override
    public boolean consumesEscape() {
        return picking;
    }
}
