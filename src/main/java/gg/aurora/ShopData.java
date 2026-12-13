package gg.aurora;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Reading of the launcher shop answers (api.paranoiastudio.fr). No Minecraft here: tools/ShopDataTest.java. */
public final class ShopData {
    private ShopData() {}

    public record Item(String id, String name, String rarity, int price, String url) {}

    /** The capes of the catalogue. Only the capes are downloaded, see slotItems for the rest. */
    public static List<Item> capes(JsonElement catalogue, String base) {
        List<Item> out = new ArrayList<>();
        if (catalogue == null || !catalogue.isJsonArray()) return out;
        for (JsonElement e : catalogue.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            String id = str(o, "id"), url = str(o, "textureUrl");
            if (url.isEmpty()) url = str(o, "previewUrl");
            // the id names a texture, the url is downloaded: both come from the network
            if (!"cape".equals(str(o, "type")) || !id.matches("[a-z0-9_]{1,40}")) continue;
            if (!url.startsWith("https://") && !url.startsWith(base + "/")) continue;
            // the game only reads PNG: a jpg or webp cape would be sold and never drawn
            if (!url.split("\\?", 2)[0].endsWith(".png")) continue;
            String name = str(o, "name");
            out.add(new Item(id, name.isEmpty() ? id : name, str(o, "rarity"), num(o, "price"), url));
        }
        return out;
    }

    /** Wings, pets... of the mod published as « mod_<slot>_<id> ». The launcher's own ones have no model here. */
    public static Set<String> slotItems(JsonElement catalogue) {
        Set<String> out = new HashSet<>();
        if (catalogue == null || !catalogue.isJsonArray()) return out;
        for (JsonElement e : catalogue.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            String id = str(e.getAsJsonObject(), "id");
            if (id.matches("mod_(wings|aura|halo|back|pet|shield)_[a-z0-9_]{1,40}")) out.add(id);
        }
        return out;
    }

    /** apply = picked in the launcher, to wear in game. push = picked in game, to send. Slot -> id, "" = nothing. */
    public record Sync(Map<String, String> apply, Map<String, String> push) {}

    /**
     * Three-way merge of the game, the account (worn) and what both last agreed on. The game wins when both moved.
     * agreed is updated for everything but push: that is only agreed once the API has taken it.
     */
    public static Sync sync(Map<String, String> local, Set<String> published, List<String> worn, Map<String, String> agreed) {
        Sync out = new Sync(new LinkedHashMap<>(), new LinkedHashMap<>());
        local.forEach((slot, picked) -> {
            String prefix = "mod_" + slot + "_";
            if (published.stream().noneMatch(id -> id.startsWith(prefix))) return;
            String here = published.contains(prefix + picked) ? picked : ""; // imported or not published yet
            String there = "";
            for (String id : worn) if (id.startsWith(prefix) && published.contains(id)) there = id.substring(prefix.length());
            if (here.equals(there)) agreed.put(slot, there);
            else if (!here.equals(agreed.getOrDefault(slot, ""))) out.push().put(slot, here);
            else {
                out.apply().put(slot, there);
                agreed.put(slot, there);
            }
        });
        return out;
    }

    /** Body of PUT /equipped once the pushed slots replaced theirs. */
    public static String slotBody(List<String> worn, Map<String, String> push) {
        JsonArray ids = new JsonArray();
        for (String id : worn) if (push.keySet().stream().noneMatch(slot -> id.startsWith("mod_" + slot + "_"))) ids.add(id);
        push.forEach((slot, id) -> {
            if (!id.isEmpty()) ids.add("mod_" + slot + "_" + id);
        });
        JsonObject body = new JsonObject();
        body.add("ids", ids);
        return body.toString();
    }

    /** "wings=angel,pet=" <-> map, for the settings file. */
    public static Map<String, String> decode(String saved) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : saved.split(",")) {
            int eq = part.indexOf('=');
            if (eq > 0) out.put(part.substring(0, eq), part.substring(eq + 1));
        }
        return out;
    }

    public static String encode(Map<String, String> slots) {
        return slots.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(java.util.stream.Collectors.joining(","));
    }

    /** Cape of a saved "profile|cape" choice ("" = take off), null when this account has none to send. */
    public static String pendingCape(String saved, UUID account) {
        String prefix = account + "|";
        return saved.startsWith(prefix) ? saved.substring(prefix.length()) : null;
    }

    /** Text values of a JSON array, anything else ignored. */
    public static List<String> strings(JsonElement array) {
        List<String> out = new ArrayList<>();
        if (array == null || !array.isJsonArray()) return out;
        for (JsonElement e : array.getAsJsonArray())
            if (e.isJsonPrimitive()) out.add(e.getAsString());
        return out;
    }

    /** The cape among worn ids, "" when there is none. */
    public static String wornCape(List<String> worn, Set<String> capes) {
        for (String id : worn) if (capes.contains(id)) return id;
        return "";
    }

    /** Body of PUT /equipped: everything else stays worn, the cape is replaced. */
    public static String equipBody(List<String> worn, Set<String> capes, String cape) {
        JsonArray ids = new JsonArray();
        for (String id : worn) if (!capes.contains(id)) ids.add(id);
        ids.add(cape);
        JsonObject body = new JsonObject();
        body.add("ids", ids);
        return body.toString();
    }

    public static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static int num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsInt() : 0;
    }
}
