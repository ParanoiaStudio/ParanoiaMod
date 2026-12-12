package gg.aurora;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import gg.aurora.ui.Icons;
import gg.aurora.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.repository.PackRepository;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Resource pack profiles: a name and the enabled packs in their order (bottom to top, the vanilla pack screen's ids
 * such as "vanilla" or "file/Faithful.zip"), switched in one click. Kept in config/aurora/pack_profiles.json.
 * Profiles can be shared with the community: each pack that is also a community pack carries its id, so the
 * player who takes the profile downloads the packs they miss.
 */
public final class PackProfiles {
    private PackProfiles() {}

    /** A folder: enabled packs (bottom to top) and the per-item choices, same format as Settings.itemPacks ("" = leave them). */
    public record Profile(String name, List<String> packs, String items) {
        public int itemCount() {
            return ItemPacks.mapping(items).size();
        }
    }

    /** Community profile: packs as { name, id? }. */
    public static final class Shared {
        public final String id, name, author;
        public final List<String[]> packs = new ArrayList<>();
        /** Item styles (« cat:x=Pack.zip;… ») and the packs they use, as { file name, community id? }. */
        public final String items;
        public final List<String[]> itemPacks = new ArrayList<>();
        public final int uses;
        public final boolean mine;

        Shared(JsonObject o) {
            id = o.get("id").getAsString();
            name = o.get("name").getAsString();
            author = o.get("author").getAsString();
            uses = o.get("uses").getAsInt();
            mine = o.get("mine").getAsBoolean();
            for (JsonElement e : o.getAsJsonArray("packs")) {
                JsonObject p = e.getAsJsonObject();
                packs.add(new String[]{p.get("name").getAsString(), p.has("id") ? p.get("id").getAsString() : null});
            }
            JsonObject it = o.has("items") && o.get("items").isJsonObject() ? o.getAsJsonObject("items") : null;
            items = it != null && it.has("map") ? it.get("map").getAsString() : "";
            if (it != null && it.has("packs")) for (JsonElement e : it.getAsJsonArray("packs")) {
                JsonObject p = e.getAsJsonObject();
                itemPacks.add(new String[]{p.get("name").getAsString(), p.has("id") ? p.get("id").getAsString() : null});
            }
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private static final long MAX_BYTES = 20L << 20;
    private static List<Profile> profiles;
    /** Pack file name -> community pack id, learned from downloads and the community list. */
    private static final Map<String, String> known = new LinkedHashMap<>();

    public static volatile List<Shared> shared = List.of();
    public static volatile boolean loading, busy;
    public static volatile String error;

    private static Path file() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("aurora/pack_profiles.json");
    }

    // ------------------------------------------------------------------ local profiles

    public static synchronized List<Profile> all() {
        if (profiles == null) load();
        return List.copyOf(profiles);
    }

    private static void load() {
        profiles = new ArrayList<>();
        try {
            JsonObject o = GSON.fromJson(Files.readString(file()), JsonObject.class);
            for (JsonElement e : o.getAsJsonArray("profiles")) {
                JsonObject p = e.getAsJsonObject();
                List<String> ids = new ArrayList<>();
                for (JsonElement id : p.getAsJsonArray("packs")) ids.add(id.getAsString());
                profiles.add(new Profile(p.get("name").getAsString(), List.copyOf(ids), p.has("items") ? p.get("items").getAsString() : ""));
            }
            if (o.has("known")) for (var k : o.getAsJsonObject("known").entrySet()) known.put(k.getKey(), k.getValue().getAsString());
        } catch (Exception e) {
            // no file yet
        }
    }

    private static synchronized void save() {
        JsonObject o = new JsonObject();
        JsonArray list = new JsonArray();
        for (Profile p : profiles) {
            JsonObject j = new JsonObject();
            j.addProperty("name", p.name());
            JsonArray ids = new JsonArray();
            p.packs().forEach(ids::add);
            j.add("packs", ids);
            if (!p.items().isEmpty()) j.addProperty("items", p.items());
            list.add(j);
        }
        o.add("profiles", list);
        JsonObject k = new JsonObject();
        known.forEach(k::addProperty);
        o.add("known", k);
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(o));
        } catch (java.io.IOException e) {
            AuroraClient.LOGGER.warn("Pack profiles not saved: {}", e.toString());
        }
    }

    /** Enabled packs right now, bottom to top. */
    public static List<String> current() {
        return List.copyOf(Minecraft.getInstance().getResourcePackRepository().getSelectedIds());
    }

    public static boolean isActive(Profile p) {
        return p.name().equalsIgnoreCase(Settings.activeFolder);
    }

    /** Turns a folder on in place of the one before: its packs in its order and its item styles (none when it has none). */
    public static void turnOn(Profile p) {
        boolean items = !p.items().equals(Settings.itemPacks);
        Settings.itemPacks = p.items();
        Settings.activeFolder = p.name();
        Config.save();
        List<String> before = current();
        apply(p.packs());
        if (items && current().equals(before)) Minecraft.getInstance().reloadResourcePacks(); // apply() only reloads when the pack list changed
    }

    /** Saves the enabled packs under this name (replaces a profile of the same name). */
    public static synchronized void saveCurrent(String name) {
        if (profiles == null) load();
        String n = name.trim();
        if (n.isEmpty()) n = "Profile " + (profiles.size() + 1);
        String fn = n;
        profiles.removeIf(p -> p.name().equalsIgnoreCase(fn));
        profiles.add(new Profile(n, current(), Settings.itemPacks));
        save();
        Toasts.push(Icons.CHECK, "Folder saved", n, false);
    }

    /** New folder from the packs enabled now, named « Folder N » (first free number). */
    public static synchronized Profile createFromCurrent() {
        if (profiles == null) load();
        int n = profiles.size() + 1;
        while (find("Folder " + n) != null) n++;
        Profile p = new Profile("Folder " + n, current(), Settings.itemPacks);
        profiles.add(p);
        save();
        // it is the setup on now
        Settings.activeFolder = p.name();
        Config.save();
        return p;
    }

    public static synchronized Profile find(String name) {
        if (profiles == null) load();
        for (Profile p : profiles) if (p.name().equalsIgnoreCase(name)) return p;
        return null;
    }

    /** Replaces a folder (same place in the list). Returns the stored one, or the old one when the new name is taken. */
    public static synchronized Profile update(Profile old, Profile now) {
        if (profiles == null) load();
        int i = profiles.indexOf(old);
        if (i < 0) return old;
        String name = now.name().trim();
        if (name.isEmpty() || !name.equalsIgnoreCase(old.name()) && find(name) != null) name = old.name();
        Profile p = new Profile(name.length() > 32 ? name.substring(0, 32) : name, List.copyOf(now.packs()), now.items());
        profiles.set(i, p);
        save();
        if (old.name().equalsIgnoreCase(Settings.activeFolder)) {
            Settings.activeFolder = p.name();
            Config.save();
        }
        return p;
    }

    /** Packs a folder can hold: the ones of the pack screen, minus the always-on ones (vanilla, Fabric mods). */
    public static List<String> choices() {
        List<String> out = new ArrayList<>();
        PackRepository repo = Minecraft.getInstance().getResourcePackRepository();
        for (String id : repo.getAvailableIds()) {
            var pack = repo.getPack(id);
            if (pack != null && !pack.isRequired() && !pack.isFixedPosition()) out.add(id);
        }
        return out;
    }

    /** True for packs shown in a folder (not the always-on ones). */
    public static boolean listed(String id) {
        var pack = Minecraft.getInstance().getResourcePackRepository().getPack(id);
        if (pack == null) return id.startsWith("file/");
        return !pack.isRequired() && !pack.isFixedPosition();
    }

    /** Name shown for a pack: its title, or the file name when it is missing. */
    public static String title(String id) {
        var pack = Minecraft.getInstance().getResourcePackRepository().getPack(id);
        String t = pack == null ? null : pack.getTitle().getString();
        if (t == null || t.isBlank()) t = id.startsWith("file/") ? id.substring(5) : id;
        return t.replaceAll("§.", "").replaceAll("(?i)[.]zip$", "");
    }

    public static boolean present(String id) {
        return Minecraft.getInstance().getResourcePackRepository().getPack(id) != null;
    }

    private static final Map<String, net.minecraft.resources.Identifier> ICONS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> NO_ICON = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static int iconSeq;

    /** pack.png of a pack as a texture (render thread, read once), or null. */
    public static net.minecraft.resources.Identifier icon(String id) {
        var tex = ICONS.get(id);
        if (tex != null || NO_ICON.contains(id) || !com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()) return tex;
        NO_ICON.add(id);
        var pack = Minecraft.getInstance().getResourcePackRepository().getPack(id);
        if (pack == null) return null;
        //? if >=26.3 {
        /*try (var res = pack.openMetadata()) {
        *///?} else {
        try (var res = pack.open()) {
        //?}
            var in = res.getRootResource("pack.png");
            if (in == null) return null;
            com.mojang.blaze3d.platform.NativeImage img;
            try (var stream = in.get()) {
                img = com.mojang.blaze3d.platform.NativeImage.read(stream);
            }
            tex = net.minecraft.resources.Identifier.fromNamespaceAndPath("aurora", "dynamic/pack_icon_" + (iconSeq++));
            Minecraft.getInstance().getTextureManager().register(tex, new net.minecraft.client.renderer.texture.DynamicTexture(() -> "Paranoia pack icon", img));
            ICONS.put(id, tex);
            NO_ICON.remove(id);
            return tex;
        } catch (Exception e) {
            return null;
        }
    }

    public static synchronized void delete(Profile p) {
        if (profiles == null) load();
        profiles.remove(p);
        save();
        if (isActive(p)) {
            Settings.activeFolder = "";
            Config.save();
        }
    }

    /** Enables these packs in this order and reloads the resources (only when something changed). Missing packs are skipped. */
    public static void apply(List<String> ids) {
        Minecraft mc = Minecraft.getInstance();
        PackRepository repo = mc.getResourcePackRepository();
        repo.reload();
        var available = repo.getAvailableIds();
        List<String> keep = new ArrayList<>();
        int missing = 0;
        for (String id : ids) {
            String found = available.contains(id) ? id : moved(id, available);
            if (found != null && !keep.contains(found)) keep.add(found);
            else if (found == null) missing++;
        }
        repo.setSelected(keep);
        mc.options.updateResourcePacks(repo);
        if (missing > 0) Toasts.push(Icons.INFO, "Pack folder", missing + (missing == 1 ? " pack is missing" : " packs are missing") + ", skipped", false);
    }

    private static String movedName(String id) {
        return id.toLowerCase(Locale.ROOT).endsWith(".zip") ? id.substring(0, id.length() - 4) : id + ".zip";
    }

    /** Same pack after it was unzipped or zipped again ("file/X.zip" <-> "file/X"), or null. */
    private static String moved(String id, java.util.Collection<String> available) {
        if (!id.startsWith("file/")) return null;
        String other = id.toLowerCase(Locale.ROOT).endsWith(".zip") ? id.substring(0, id.length() - 4) : id + ".zip";
        return available.contains(other) ? other : null;
    }

    /** Turns a folder off: its packs leave the enabled list, the other enabled packs stay as they are. */
    public static void turnOff(Profile p) {
        boolean items = !Settings.itemPacks.isEmpty();
        Settings.itemPacks = "";
        Settings.activeFolder = "";
        Config.save();
        List<String> next = new ArrayList<>(current());
        for (String id : p.packs()) if (listed(id)) next.remove(id);
        if (items && next.equals(current())) Minecraft.getInstance().reloadResourcePacks();
        apply(next);
    }

    // ------------------------------------------------------------------ community

    private static HttpRequest.Builder request(String path) throws Exception {
        if (!Friends.ensureSession()) throw new IllegalStateException("session");
        return HttpRequest.newBuilder(URI.create(Friends.api() + path)).timeout(Duration.ofSeconds(60))
                .header("authorization", "Bearer " + Friends.token());
    }

    private static String message(HttpResponse<String> r) {
        try {
            return GSON.fromJson(r.body(), JsonObject.class).get("message").getAsString();
        } catch (RuntimeException e) {
            return "Error " + r.statusCode();
        }
    }

    private static void toast(String title, String text) {
        AuroraClient.LOGGER.warn("{}: {}", title, text);
        Minecraft.getInstance().execute(() -> Toasts.push(Icons.INFO, title, text, false));
    }

    /** A community pack now in the resourcepacks folder under this file name. */
    public static synchronized void remember(String fileName, String communityId) {
        if (profiles == null) load();
        known.put(fileName, communityId);
        save();
    }

    /** Community id of a pack of the resourcepacks folder ("file/Name.zip"), or null. */
    private static synchronized String communityId(String packId) {
        if (!packId.startsWith("file/")) return null;
        String file = packId.substring(5);
        if (profiles == null) load();
        String id = known.get(file);
        if (id != null) return id;
        return match(file, CommunityPacks.list);
    }

    private static String match(String file, List<CommunityPacks.Entry> list) {
        for (CommunityPacks.Entry e : list) {
            if (CommunityPacks.fileFor(e).getFileName().toString().equals(file) || e.mine && e.name.equals(CommunityPacks.serverName(file))) return e.id;
        }
        return null;
    }

    public static void refresh(boolean newest) {
        if (loading) return;
        loading = true;
        CompletableFuture.runAsync(() -> {
            try {
                HttpResponse<String> r = HTTP.send(request("/v2/packs/profiles?sort=" + (newest ? "new" : "popular")).GET().build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() != 200) {
                    error = r.statusCode() == 404 ? "Shared folders are not online yet" : message(r);
                    return;
                }
                List<Shared> out = new ArrayList<>();
                for (JsonElement e : GSON.fromJson(r.body(), JsonObject.class).getAsJsonArray("profiles")) out.add(new Shared(e.getAsJsonObject()));
                shared = out;
                error = null;
            } catch (IllegalStateException e) {
                error = "Sign in with your Minecraft account to use Community";
            } catch (Exception e) {
                error = "Could not reach the community server";
            } finally {
                loading = false;
            }
        });
    }

    /** Shares a local profile; packs that are community packs carry their id so others can download them. */
    public static void publish(Profile p, Runnable done) {
        if (busy) {
            toast("Folder not shared", "Still sending the last one, try again in a moment");
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("name", p.name());
        JsonArray packs = new JsonArray();
        List<JsonObject> noId = new ArrayList<>();
        int local = 0;
        // vanilla and the mods' packs are on for everyone: only the chosen ones travel
        for (String id : p.packs()) {
            if (!listed(id)) continue;
            JsonObject j = new JsonObject();
            j.addProperty("name", id);
            String cid = communityId(id);
            if (cid != null) j.addProperty("id", cid);
            else if (id.startsWith("file/")) {
                local++;
                noId.add(j);
            }
            packs.add(j);
        }
        body.add("packs", packs);
        if (!p.items().isEmpty()) {
            JsonObject items = new JsonObject();
            items.addProperty("map", p.items());
            JsonArray used = new JsonArray();
            for (String file : new java.util.LinkedHashSet<>(ItemPacks.mapping(p.items()).values())) {
                JsonObject j = new JsonObject();
                j.addProperty("name", file);
                String cid = communityId("file/" + file);
                if (cid != null) j.addProperty("id", cid);
                else if (!p.packs().contains("file/" + file)) {
                    local++;
                    noId.add(j);
                }
                used.add(j);
            }
            items.add("packs", used);
            body.add("items", items);
        }
        if (packs.isEmpty() && p.items().isEmpty()) {
            toast("Folder not shared", "It is empty: add packs or item styles first");
            return;
        }
        int localCount = local;
        busy = true;
        CompletableFuture.runAsync(() -> {
            try {
                // packs I published but never seen in the list this session: look their id up, or friends could not download them
                int onlyHere = localCount;
                if (!noId.isEmpty()) {
                    List<CommunityPacks.Entry> mine = CommunityPacks.fetchNewest();
                    for (JsonObject j : noId) {
                        String n = j.get("name").getAsString(), file = n.startsWith("file/") ? n.substring(5) : n;
                        String cid = match(file, mine);
                        if (cid == null) continue;
                        j.addProperty("id", cid);
                        remember(file, cid);
                        onlyHere--;
                    }
                }
                int left = onlyHere;
                HttpResponse<String> r = HTTP.send(request("/v2/packs/profiles").header("content-type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body))).build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() != 200) {
                    toast("Folder not shared", r.statusCode() == 404 ? "Shared folders are not online yet" : message(r));
                    return;
                }
                Minecraft.getInstance().execute(() -> {
                    Toasts.push(Icons.CHECK, "Folder shared", left == 0 ? p.name()
                            : left + (left == 1 ? " pack is" : " packs are") + " not in Community: publish them so friends get them", false);
                    done.run();
                });
            } catch (IllegalStateException e) {
                toast("Folder not shared", "Sign in with your Minecraft account first");
            } catch (Exception e) {
                toast("Folder not shared", "Could not reach the community server");
            } finally {
                busy = false;
            }
        });
    }

    /** Downloads the community packs of this profile that are not here yet, then enables the profile. */
    public static void use(Shared s, Runnable done) {
        if (busy) return;
        busy = true;
        CompletableFuture.runAsync(() -> {
            int failed = 0;
            try {
                List<String[]> need = new ArrayList<>(s.packs);
                for (String[] p : s.itemPacks) need.add(new String[]{"file/" + p[0], p[1]});
                failed = fetch(need);
                HTTP.send(request("/v2/packs/profiles/" + s.id + "/use").POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
            } catch (Exception e) {
                failed++;
            } finally {
                busy = false;
            }
            int f = failed;
            Minecraft.getInstance().execute(() -> {
                turnOn(keep(s));
                // packs the author never published: nothing to download, say which ones instead of a silent skip
                List<String> missing = new ArrayList<>();
                for (String[] p : s.packs) if (p[0].startsWith("file/") && !present(p[0]) && !present(movedName(p[0]))) missing.add(title(p[0]));
                for (String[] p : s.itemPacks) if (!here(p[0]) && !missing.contains(title("file/" + p[0]))) missing.add(title("file/" + p[0]));
                if (!missing.isEmpty()) Toasts.push(Icons.INFO, "Folder turned on, packs missing",
                        String.join(", ", missing) + ": not in Community, ask " + s.author + " to publish " + (missing.size() == 1 ? "it" : "them"), false);
                else Toasts.push(Icons.CHECK, "Folder turned on", f == 0 ? s.name : s.name + " (" + f + " pack" + (f == 1 ? "" : "s") + " could not be downloaded)", false);
                done.run();
            });
        });
    }

    /** Downloads only the packs its item styles use, so the folder's gallery shows their real textures. Nothing is turned on. */
    public static void preview(Shared s, Runnable done) {
        if (busy) return;
        busy = true;
        CompletableFuture.runAsync(() -> {
            int failed;
            try {
                List<String[]> need = new ArrayList<>();
                for (String[] p : s.itemPacks) need.add(new String[]{"file/" + p[0], p[1]});
                failed = fetch(need);
            } catch (Exception e) {
                failed = -1;
            } finally {
                busy = false;
            }
            int f = failed;
            Minecraft.getInstance().execute(() -> {
                if (f != 0) toast("Preview", f < 0 ? "Download failed, try again" : f + (f == 1 ? " pack" : " packs") + " could not be downloaded");
                done.run();
            });
        });
    }

    /** True when this pack file is in the resourcepacks folder. */
    public static boolean here(String file) {
        return safeFile(file) && Files.exists(ItemPacks.packDir().resolve(file));
    }

    /** A plain file name in the resourcepacks folder, nothing else. */
    private static boolean safeFile(String file) {
        return !file.isEmpty() && !file.contains("/") && !file.contains("\\") && !file.contains("..") && file.toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    /** Downloads the community packs ({ "file/name", id }) missing here; returns how many failed. */
    private static int fetch(List<String[]> need) throws Exception {
        int failed = 0;
        for (String[] p : need) {
            String name = p[0], cid = p[1];
            if (cid == null || !name.startsWith("file/")) continue;
            String file = name.substring(5);
            if (!safeFile(file)) continue;
            Path dest = ItemPacks.packDir().resolve(file);
            if (Files.exists(dest)) {
                PackFix.fix(dest); // downloaded broken by an older version
                continue;
            }
            HttpResponse<byte[]> r = HTTP.send(request("/v2/packs/" + cid + "/file").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            byte[] b = r.body();
            if (r.statusCode() != 200 || b.length < 4 || b.length > MAX_BYTES || b[0] != 'P' || b[1] != 'K') {
                failed++;
                continue;
            }
            Files.write(dest, PackFix.fix(b));
            remember(file, cid);
        }
        return failed;
    }

    /** Copies a community profile into the local list (packs and item styles) without enabling it. */
    public static synchronized Profile keep(Shared s) {
        if (profiles == null) load();
        List<String> ids = new ArrayList<>();
        for (String[] p : s.packs) ids.add(p[0]);
        profiles.removeIf(p -> p.name().equalsIgnoreCase(s.name));
        Profile out = new Profile(s.name, List.copyOf(ids), s.items);
        profiles.add(out);
        save();
        return out;
    }

    public static void report(Shared s) {
        post(s, "report", () -> toast("Community", "Thanks, this folder will be reviewed"));
    }

    public static void delete(Shared s, Runnable done) {
        post(s, "delete", () -> Minecraft.getInstance().execute(done));
    }

    private static void post(Shared s, String action, Runnable ok) {
        CompletableFuture.runAsync(() -> {
            try {
                HttpResponse<String> r = HTTP.send(request("/v2/packs/profiles/" + s.id + "/" + action).POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() == 200) ok.run();
                else toast("Community", message(r));
            } catch (Exception e) {
                toast("Community", "Could not reach the community server");
            }
        });
    }
}
