package gg.aurora;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.aurora.cosmetic.Cosmetics;
import gg.aurora.nametag.NametagSync;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Link with the launcher shop: its capes, what this account owns, its ParaCoins, the capes the other players
 * bought, and the wings, pets... picked on either side. The API is the only judge of ownership. Buying happens in the launcher.
 * The capes of the mod stay free and are shared with the launcher as « mod_… » items.
 */
public final class Shop {
    private Shop() {}

    private static final String BASE = System.getProperty("paranoia.api", "https://api.paranoiastudio.fr");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "Paranoia shop");
        t.setDaemon(true);
        return t;
    });

    /** Items of the cosmetics shipped with the mod: free for everyone, see the API (cosmetics.store.ts). */
    static final String MOD = "mod_";

    // written by the shop thread, read by the game thread
    private static volatile Map<String, ShopData.Item> items = Map.of(); // by id
    private static volatile Set<String> owned = Set.of();
    private static volatile Set<String> slotItems = Set.of();           // wings, pets... of the mod
    private static volatile List<String> equipped = List.of();
    private static volatile String worn = "";                            // item id
    private static volatile Map<UUID, String> others = Map.of();         // item id
    private static volatile String balance;                              // null until the first answer
    private static volatile UUID synced;                                 // account whose /me answered, null before
    private static volatile int choices;                                 // choices made in game
    private static volatile List<UUID> visible = List.of();
    private static volatile String username, accessToken;
    private static volatile UUID profileId;

    // shop thread only
    private static String token;
    private static UUID authed;                                          // account of the token
    private static long catalogueAt;
    private static int failures, skip;
    private static boolean started;

    /** Game thread, every tick. */
    public static void tick(Minecraft mc) {
        if (mc.getUser() == null) return;
        username = mc.getUser().getName();
        UUID id = mc.getUser().getProfileId();
        if (profileId != null && !profileId.equals(id)) {
            // account switched: nothing of the previous one is kept, its answers still in flight are ignored
            choices++;
            synced = null;
            EXEC.execute(Shop::forget);
        }
        profileId = id;
        accessToken = mc.getUser().getAccessToken();
        if (mc.getConnection() == null) visible = List.of();
        else {
            List<UUID> seen = new ArrayList<>();
            for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
                if (!info.getProfile().id().equals(profileId) && seen.size() < 500) seen.add(info.getProfile().id());
            }
            visible = seen;
        }
        if (!started) {
            started = true;
            EXEC.scheduleWithFixedDelay(Shop::cycle, 5, 30, TimeUnit.SECONDS);
        }
    }

    /** Cape id (see Capes.SHOP_PREFIX) this account wears from the shop, "" if none. */
    public static String ownCape() {
        return capeId(worn);
    }

    /** Same for another player, as checked by the API. */
    public static String capeOf(UUID player) {
        return capeId(others.getOrDefault(player, ""));
    }

    public static boolean owns(String capeId) {
        return owned.contains(itemId(capeId));
    }

    public static int price(String capeId) {
        ShopData.Item item = items.get(itemId(capeId));
        return item == null ? 0 : item.price();
    }

    /** "1200 ParaCoins", or null when the shop has not answered. */
    public static String balanceText() {
        String b = balance;
        return b == null ? null : b + " ParaCoins";
    }

    /**
     * Game thread. Tells the account which cape was picked: a shop one, a cape of the mod (published as
     * « mod_… » so the launcher shows it too), or nothing for the others ("", imported).
     */
    public static void wear(String capeId) {
        boolean free = !capeId.startsWith(Capes.SHOP_PREFIX);
        String next = itemId(capeId), before = worn;
        int choice = ++choices;
        // a free choice always wins: saved until the API takes it, turned into an item id only when sent
        Settings.shopPending = free ? profileId + "|" + capeId : "";
        worn = next;
        // before the first /me the worn list is unknown, a PUT would take everything else off: the cycle sends it
        if (free ? !profileId.equals(synced) : next.equals(before)) return;
        EXEC.execute(() -> {
            try {
                if (free) flush();
                else apply(equip(next), choice);
            } catch (Exception e) {
                if (!free && choice == choices) worn = before;
                Toasts.push(Icons.INFO, "Cape not saved", "The Paranoia shop did not answer", false);
                AuroraClient.LOGGER.warn("Shop: equip failed: {}", e.toString());
            }
        });
    }

    private static HttpRequest.Builder equip(String item) {
        return request("/v1/cosmetics/equipped").header("content-type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(ShopData.equipBody(equipped, items.keySet(), item)));
    }

    private static void flush() throws Exception {
        UUID account = synced;
        if (account == null || !account.equals(profileId)) return;
        int seen = choices;
        String cape = ShopData.pendingCape(Settings.shopPending, account);
        if (cape == null) return;
        String item = itemId(cape);
        apply(item.isEmpty() ? request("/v1/cosmetics/equipped?type=cape").DELETE() : equip(item), seen);
        Minecraft.getInstance().execute(() -> {
            if (seen != choices) return;
            Settings.shopPending = "";
            Config.save();
        });
    }

    /** Shop thread: drops what belongs to the previous account. The saved choice names its account, it stays. */
    private static void forget() {
        token = null;
        synced = null;
        owned = Set.of();
        worn = "";
        equipped = List.of();
        balance = null;
        skip = failures = 0;
    }

    private static void apply(HttpRequest.Builder req, int seen) throws Exception {
        adopt(ShopData.strings(send(req).getAsJsonObject().get("equipped")), seen);
    }

    /** What the account wears. A cape of the mod picked or removed in the launcher moves the in-game choice too. */
    private static void adopt(List<String> ids, int seen) {
        equipped = ids;
        if (seen != choices) return; // picked again in game meanwhile
        String cape = ShopData.wornCape(ids, items.keySet());
        worn = cape;
        String mod = cape.startsWith(MOD) ? cape : "";
        Minecraft.getInstance().execute(() -> {
            if (seen != choices || mod.equals(Settings.shopWorn)) return;
            if (!mod.isEmpty()) Settings.cape = mod.substring(MOD.length());
            else if (Settings.shopWorn.equals(MOD + Settings.cape)) Settings.cape = "";
            Settings.shopWorn = mod;
            Config.save();
            NametagSync.markDirty();
        });
    }

    /** Same link for the other slots, whatever screen or command changed them: compared at each answer. */
    private static void syncSlots(List<String> worn) {
        Set<String> published = slotItems;
        if (published.isEmpty()) return;
        UUID account = synced;
        Minecraft.getInstance().execute(() -> {
            if (!profileId.equals(account)) return;
            Map<String, String> local = new LinkedHashMap<>(), agreed = ShopData.decode(Settings.shopSlots);
            for (Cosmetics.Type t : Cosmetics.Type.values()) local.put(t.name().toLowerCase(java.util.Locale.ROOT), Cosmetics.selected(t));
            ShopData.Sync sync = ShopData.sync(local, published, worn, agreed);
            sync.apply().forEach((slot, id) -> Cosmetics.select(Cosmetics.Type.valueOf(slot.toUpperCase(java.util.Locale.ROOT)), id));
            agree(agreed);
            if (!sync.apply().isEmpty()) NametagSync.markDirty();
            if (!sync.push().isEmpty()) EXEC.execute(() -> pushSlots(sync.push()));
        });
    }

    private static void pushSlots(Map<String, String> push) {
        if (!profileId.equals(synced)) return;
        try {
            equipped = ShopData.strings(send(request("/v1/cosmetics/equipped").header("content-type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(ShopData.slotBody(equipped, push)))).getAsJsonObject().get("equipped"));
            Minecraft.getInstance().execute(() -> {
                Map<String, String> agreed = ShopData.decode(Settings.shopSlots);
                agreed.putAll(push);
                agree(agreed);
            });
        } catch (Exception e) {
            // not agreed, so sent again at the next cycle
            AuroraClient.LOGGER.warn("Shop: cosmetics not saved: {}", e.toString());
        }
    }

    private static void agree(Map<String, String> slots) {
        String saved = ShopData.encode(slots);
        if (saved.equals(Settings.shopSlots)) return;
        Settings.shopSlots = saved;
        Config.save();
    }

    private static String capeId(String itemId) {
        if (itemId.isEmpty()) return "";
        return itemId.startsWith(MOD) ? itemId.substring(MOD.length()) : Capes.SHOP_PREFIX + itemId;
    }

    private static String itemId(String capeId) {
        if (capeId.startsWith(Capes.SHOP_PREFIX)) return capeId.substring(Capes.SHOP_PREFIX.length());
        return items.containsKey(MOD + capeId) ? MOD + capeId : "";
    }

    private static void cycle() {
        if (skip > 0) {
            skip--;
            return;
        }
        try {
            if (token == null) authenticate();
            send(post("/v1/presence/heartbeat", "{}"));
            if (System.currentTimeMillis() - catalogueAt > 300_000) catalogue();
            me();
            lookup();
            failures = 0;
        } catch (Exception e) {
            // an offline account is refused every time: back off up to ten minutes
            skip = Math.min(20, 1 << Math.min(failures, 5));
            if (failures++ == 0) AuroraClient.LOGGER.warn("Shop unreachable: {}", e.toString());
        }
    }

    /** Same proof as the launcher: Mojang confirms the session, the game token never reaches Paranoia. */
    private static void authenticate() throws Exception {
        String name = username, mojang = accessToken;
        UUID id = profileId;
        String serverId = ShopData.str(send(post("/v1/auth/begin", "{}")).getAsJsonObject(), "serverId");
        JsonObject join = new JsonObject();
        join.addProperty("accessToken", mojang);
        join.addProperty("selectedProfile", id.toString().replace("-", ""));
        join.addProperty("serverId", serverId);
        int status = HTTP.send(HttpRequest.newBuilder(URI.create("https://sessionserver.mojang.com/session/minecraft/join"))
                .timeout(Duration.ofSeconds(15)).header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(join.toString())).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status != 204 && status != 200) throw new IllegalStateException("Mojang join refused (" + status + ")");
        JsonObject proof = new JsonObject();
        proof.addProperty("username", name);
        proof.addProperty("serverId", serverId);
        token = ShopData.str(send(post("/v1/auth/complete", proof.toString())).getAsJsonObject(), "token");
        authed = id;
    }

    private static void catalogue() throws Exception {
        JsonElement catalogue = send(request("/v1/cosmetics/catalog").GET());
        slotItems = ShopData.slotItems(catalogue);
        List<ShopData.Item> capes = ShopData.capes(catalogue, BASE);
        items = capes.stream().collect(Collectors.toMap(ShopData.Item::id, i -> i, (a, b) -> b));
        catalogueAt = System.currentTimeMillis();
        Minecraft.getInstance().execute(() -> Capes.setShop(capes));
    }

    private static void me() throws Exception {
        int seen = choices;
        JsonObject me = send(request("/v1/cosmetics/me").GET()).getAsJsonObject();
        if (!authed.equals(profileId)) return;
        owned = Set.copyOf(ShopData.strings(me.get("owned")));
        List<String> ids = ShopData.strings(me.get("equipped"));
        JsonElement b = me.get("balance");
        balance = b == null || b.isJsonNull() ? "∞" : b.getAsString();
        equipped = ids;
        synced = authed;
        // an unsent choice goes first: adopting the account's cape would overwrite it in game
        if (ShopData.pendingCape(Settings.shopPending, authed) == null) adopt(ids, seen);
        else flush();
        syncSlots(equipped);
    }

    private static void lookup() throws Exception {
        List<UUID> ids = visible;
        if (ids.isEmpty() || items.isEmpty()) {
            others = Map.of();
            return;
        }
        String list = ids.stream().map(u -> '"' + u.toString() + '"').collect(Collectors.joining(","));
        JsonObject answer = send(post("/v1/users/lookup", "{\"uuids\":[" + list + "]}")).getAsJsonObject();
        JsonElement cosmetics = answer.get("cosmetics");
        Map<UUID, String> found = new HashMap<>();
        if (cosmetics != null && cosmetics.isJsonObject()) {
            Map<String, UUID> asked = ids.stream()
                    .collect(Collectors.toMap(u -> u.toString().replace("-", ""), u -> u, (a, b) -> a));
            for (var e : cosmetics.getAsJsonObject().entrySet()) {
                UUID id = asked.get(e.getKey().replace("-", "").toLowerCase(java.util.Locale.ROOT));
                String cape = ShopData.wornCape(ShopData.strings(e.getValue()), items.keySet());
                if (id != null && !cape.isEmpty()) found.put(id, cape);
            }
        }
        others = found;
    }

    private static HttpRequest.Builder request(String path) {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofSeconds(15));
        if (token != null) req.header("authorization", "Bearer " + token);
        return req;
    }

    private static HttpRequest.Builder post(String path, String body) {
        return request(path).header("content-type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private static JsonElement send(HttpRequest.Builder req) throws Exception {
        HttpResponse<String> res = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 401) token = null;
        if (res.statusCode() / 100 != 2) throw new IllegalStateException(res.uri().getPath() + " " + res.statusCode());
        return JsonParser.parseString(res.body());
    }
}
