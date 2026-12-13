import com.google.gson.JsonParser;
import gg.aurora.ShopData;

import java.util.List;
import java.util.Map;
import java.util.Set;

public class ShopDataTest {
    // javac -d /tmp/shoptest -cp gson.jar src/main/java/gg/aurora/ShopData.java tools/ShopDataTest.java
    // java -ea -cp /tmp/shoptest:gson.jar ShopDataTest
    public static void main(String[] args) {
        var capes = ShopData.capes(JsonParser.parseString("""
                [{"id":"cape_uwu","type":"cape","name":"Cape UwU","previewUrl":"https://x/c.png","rarity":"epic","price":900},
                 {"id":"wings_a","type":"wings","previewUrl":"https://x/w.png"},
                 {"id":"../evil","type":"cape","previewUrl":"https://x/c.png"},
                 {"id":"clear","type":"cape","previewUrl":"http://x/c.png"},
                 {"id":"jpg","type":"cape","previewUrl":"https://x/c.jpg"}, 3]"""), "https://api");
        assert capes.size() == 1 && capes.get(0).price() == 900 && capes.get(0).url().equals("https://x/c.png");
        assert ShopData.capes(JsonParser.parseString("{}"), "https://api").isEmpty();
        Set<String> ids = Set.of("cape_a", "cape_b");
        assert ShopData.wornCape(List.of("halo", "cape_b"), ids).equals("cape_b");
        assert ShopData.wornCape(List.of("halo"), ids).isEmpty();
        assert ShopData.equipBody(List.of("cape_a", "halo"), ids, "cape_b").equals("{\"ids\":[\"halo\",\"cape_b\"]}");
        var published = ShopData.slotItems(JsonParser.parseString("""
                [{"id":"mod_wings_angel"},{"id":"mod_wings_demon"},{"id":"mod_shield_royal"},{"id":"mod_paranoia"},{"id":"mod_x_y"}]"""));
        assert published.equals(Set.of("mod_wings_angel", "mod_wings_demon", "mod_shield_royal"));
        // first sync: what was picked in game is sent, an empty slot takes the account's
        var agreed = ShopData.decode("");
        var sync = ShopData.sync(Map.of("wings", "angel", "shield", ""), published, List.of("mod_shield_royal"), agreed);
        assert sync.push().equals(Map.of("wings", "angel")) && sync.apply().equals(Map.of("shield", "royal"));
        assert !agreed.containsKey("wings") : "not agreed before the API took it";
        // changed in the launcher only, then removed there
        agreed = ShopData.decode("wings=angel");
        sync = ShopData.sync(Map.of("wings", "angel"), published, List.of("mod_wings_demon"), agreed);
        assert sync.apply().equals(Map.of("wings", "demon")) && ShopData.encode(agreed).equals("wings=demon");
        sync = ShopData.sync(Map.of("wings", "demon"), published, List.of(), agreed);
        assert sync.apply().equals(Map.of("wings", "")) && sync.push().isEmpty();
        // an imported shield is not on the account: it must not be erased
        agreed = ShopData.decode("shield=royal");
        sync = ShopData.sync(Map.of("shield", "u_mine"), published, List.of("mod_shield_royal"), agreed);
        assert sync.push().equals(Map.of("shield", "")) && sync.apply().isEmpty();
        sync = ShopData.sync(Map.of("shield", "u_mine"), published, List.of(), ShopData.decode("shield="));
        assert sync.apply().isEmpty() && sync.push().isEmpty();
        assert ShopData.slotBody(List.of("mod_wings_angel", "cape_a"), Map.of("wings", "demon")).equals("{\"ids\":[\"cape_a\",\"mod_wings_demon\"]}");
        assert ShopData.slotBody(List.of("mod_wings_angel"), Map.of("wings", "")).equals("{\"ids\":[]}");
        // an unsent cape choice belongs to the account that made it, "" means take off
        var me = java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");
        var other = java.util.UUID.fromString("00000000-0000-0000-0000-000000000002");
        assert ShopData.pendingCape(me + "|toile", me).equals("toile");
        assert ShopData.pendingCape(me + "|", me).isEmpty();
        assert ShopData.pendingCape(me + "|toile", other) == null && ShopData.pendingCape("", me) == null;
        System.out.println("OK");
    }
}
