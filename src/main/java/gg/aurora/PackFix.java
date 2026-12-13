package gg.aurora;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Repairs the pack zips Minecraft silently drops: files zipped inside a top folder (pack.mcmeta not at the root),
 * a pack.mcmeta with raw line breaks or control characters in its strings, and format lines 1.21.9+ refuses.
 */
public final class PackFix {
    private PackFix() {}

    /** The fixed zip, or the same array when it needed nothing (or is not a zip we can read). */
    public static byte[] fix(byte[] zip) {
        try {
            Map<String, byte[]> files = new LinkedHashMap<>();
            try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                    if (!e.isDirectory() && !e.getName().startsWith("__MACOSX/")) files.put(e.getName(), in.readAllBytes());
                }
            }
            String prefix = "";
            if (!files.containsKey("pack.mcmeta")) {
                // folders (one or more inside each other) holding pack.mcmeta, and every file inside them
                String found = null;
                for (String n : files.keySet()) {
                    if (!n.endsWith("/pack.mcmeta")) continue;
                    String p = n.substring(0, n.length() - "pack.mcmeta".length());
                    if (found == null || p.length() < found.length()) found = p;
                }
                if (found == null) return zip;
                for (String n : files.keySet()) if (!n.startsWith(found)) return zip;
                prefix = found;
            }
            byte[] meta = files.get(prefix + "pack.mcmeta"), clean = cleanMeta(meta);
            if (prefix.isEmpty() && clean == meta) return zip;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(zip.length);
            try (ZipOutputStream out = new ZipOutputStream(bytes)) {
                for (var f : files.entrySet()) {
                    String name = f.getKey().substring(prefix.length());
                    if (name.isEmpty()) continue;
                    out.putNextEntry(new ZipEntry(name));
                    out.write(name.equals("pack.mcmeta") ? clean : f.getValue());
                    out.closeEntry();
                }
            }
            return bytes.toByteArray();
        } catch (IOException | IllegalArgumentException e) {
            return zip; // unreadable: left as it is, Minecraft reports it
        }
    }

    /** Control characters inside strings (Minecraft reads strictly) and format lines it refuses. Unchanged: same array. */
    static byte[] cleanMeta(byte[] meta) {
        String s = new String(meta, StandardCharsets.UTF_8);
        String body = s.startsWith("\uFEFF") ? s.substring(1) : s; // Minecraft reads past it: not a reason to rewrite
        String c = formats(controls(body));
        return c.equals(body) ? meta : c.getBytes(StandardCharsets.UTF_8);
    }

    /** Line breaks and tabs inside strings become spaces, other control characters go; the layout between values stays. */
    static String controls(String s) {
        StringBuilder b = null;
        boolean in = false, esc = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean drop = false;
            if (in) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') in = false;
                else if (c < 0x20) drop = true;
            } else if (c == '"') in = true;
            else if (c < 0x20 && c != '\n' && c != '\r' && c != '\t') drop = true;
            if (drop && b == null) b = new StringBuilder(s.length()).append(s, 0, i);
            if (b == null) continue;
            if (!drop) b.append(c);
            else if (in && (c == '\n' || c == '\r' || c == '\t')) b.append(' ');
        }
        return b == null ? s : b.toString();
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    /** Last format before min_format / max_format (1.21.9): a pack claiming a newer one without them is dropped. */
    private static final int LAST_OLD = 64;

    /**
     * The format lines 1.21.9+ refuses, written the way it reads them: a range reaching past 64 becomes
     * min_format / max_format (every version this mod runs on is past 64), an old pack keeps its lone pack_format.
     */
    static String formats(String json) {
        JsonObject root;
        try {
            root = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException e) {
            return json; // Minecraft says what is wrong with it
        }
        boolean changed = false;
        if (root.get("pack") instanceof JsonObject pack) changed = range(pack, "supported_formats", true);
        if (root.get("overlays") instanceof JsonObject ov && ov.get("entries") instanceof JsonArray entries) {
            for (JsonElement e : entries) if (e instanceof JsonObject entry) changed |= range(entry, "formats", false);
        }
        return changed ? GSON.toJson(root) : json;
    }

    private static boolean range(JsonObject o, String oldKey, boolean main) {
        if (o.has("min_format") || o.has("max_format")) return false;
        Integer pf = main ? number(o.get("pack_format")) : null;
        int lo = pf == null ? Integer.MAX_VALUE : pf, hi = pf == null ? Integer.MIN_VALUE : pf;
        JsonElement old = o.get(oldKey);
        int[] r = bounds(old);
        if (r != null) {
            lo = Math.min(lo, r[0]);
            hi = Math.max(hi, r[1]);
        }
        if (hi == Integer.MIN_VALUE) return false;
        if (hi > LAST_OLD) {
            o.remove("pack_format");
            o.remove(oldKey);
            o.addProperty("min_format", Math.max(LAST_OLD + 1, lo));
            o.addProperty("max_format", hi);
            return true;
        }
        // old pack: a list that is not [min, max], a range without its pack_format, or a pack_format below 15 over several versions
        boolean bad = r != null && (old.isJsonArray() && old.getAsJsonArray().size() != 2
                || pf != null && (pf < r[0] || pf > r[1] || pf < 15 && r[0] != r[1]));
        if (!main || !bad) return false;
        o.remove(oldKey);
        if (pf == null) o.addProperty("pack_format", hi);
        return true;
    }

    /** [min, max] of a format field: a number, a list of numbers, or { min_inclusive, max_inclusive }. */
    private static int[] bounds(JsonElement e) {
        if (e == null) return null;
        Integer n = number(e);
        if (n != null) return new int[]{n, n};
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        if (e instanceof JsonArray a) {
            for (JsonElement x : a) {
                Integer v = number(x);
                if (v == null) continue;
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
        } else if (e instanceof JsonObject o) {
            Integer a = number(o.get("min_inclusive")), b = number(o.get("max_inclusive"));
            if (a != null) lo = hi = a;
            if (b != null) {
                lo = Math.min(lo, b);
                hi = Math.max(hi, b);
            }
        }
        return hi == Integer.MIN_VALUE ? null : new int[]{lo, hi};
    }

    private static Integer number(JsonElement e) {
        try {
            return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsInt() : null;
        } catch (RuntimeException x) {
            return null;
        }
    }

    /**
     * Called with a pack file name before it is rewritten: whoever keeps that zip open closes it, or Windows
     * refuses to replace the file (the texture screen reads every pack of the folder).
     */
    public static volatile java.util.function.Consumer<String> release = n -> {};

    /** Fixes a pack of the resourcepacks folder (zip or folder) in place. True when it was rewritten. */
    public static boolean fix(Path file) {
        try {
            if (Files.isDirectory(file)) {
                Path meta = file.resolve("pack.mcmeta");
                if (!Files.isRegularFile(meta)) return false;
                byte[] m = Files.readAllBytes(meta), c = cleanMeta(m);
                if (c == m) return false;
                Files.write(meta, c);
                Aurora.LOGGER.info("Pack repaired: {}", file.getFileName());
                return true;
            }
            if (!Files.isRegularFile(file) || healthy(file)) return false;
            byte[] b = Files.readAllBytes(file), f = fix(b);
            if (f == b) return false;
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, f);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException locked) {
                release.accept(file.getFileName().toString());
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            Aurora.LOGGER.info("Pack repaired: {}", file.getFileName());
            return true;
        } catch (IOException e) {
            Aurora.LOGGER.warn("Pack not repaired: {} ({})", file.getFileName(), e.toString());
            return false;
        }
    }

    /** pack.mcmeta at the root and nothing to change: read without loading the whole zip. */
    private static boolean healthy(Path file) {
        try (ZipFile z = new ZipFile(file.toFile())) {
            ZipEntry e = z.getEntry("pack.mcmeta");
            if (e == null) return false;
            byte[] m;
            try (var in = z.getInputStream(e)) {
                m = in.readAllBytes();
            }
            return cleanMeta(m) == m;
        } catch (IOException e) {
            return true; // not a zip we can read: left as it is
        }
    }
}
