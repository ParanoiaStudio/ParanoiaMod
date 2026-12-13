package gg.aurora.module;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import gg.aurora.Aurora;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Writes config/aurora-modules.json: the list of modules with their names, categories and groups.
 * The Paranoia launcher reads it to show and toggle modules while the game is closed; the state
 * itself stays in aurora.json. Written at every start so it follows the installed mod version.
 */
public final class ModuleExport {
    private ModuleExport() {}

    public static void write() {
        JsonObject root = new JsonObject();
        root.addProperty("schema", 1);
        root.addProperty("modVersion", FabricLoader.getInstance().getModContainer(Aurora.MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("0"));

        JsonArray categories = new JsonArray();
        for (Category c : Category.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", c.name().toLowerCase());
            o.addProperty("label", c.label);
            categories.add(o);
        }
        root.add("categories", categories);

        JsonArray modules = new JsonArray();
        for (Module m : Modules.ALL) {
            JsonObject o = new JsonObject();
            o.addProperty("id", m.id);
            o.addProperty("name", m.name);
            o.addProperty("category", m.category.name().toLowerCase());
            o.addProperty("group", m.group);
            o.addProperty("groupOrder", m.groupOrder);
            o.addProperty("enabledByDefault", m.def);
            o.addProperty("hud", m instanceof HudModule);
            if (m.conflict != null) o.addProperty("conflict", m.conflict);
            modules.add(o);
        }
        root.add("modules", modules);

        Path file = FabricLoader.getInstance().getConfigDir().resolve("aurora-modules.json");
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            Aurora.LOGGER.warn("Impossible d'écrire {}", file, e);
        }
    }
}
