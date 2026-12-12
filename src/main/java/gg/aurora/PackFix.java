package gg.aurora;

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
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Repairs the two pack zips Minecraft silently drops ("Missing metadata"): files zipped inside a top folder
 * (pack.mcmeta not at the root), and a pack.mcmeta with raw line breaks or control characters in its strings.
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
                // one top folder holding pack.mcmeta, and every file inside it
                String found = null;
                for (String n : files.keySet()) {
                    int slash = n.indexOf('/');
                    if (slash > 0 && n.substring(slash + 1).equals("pack.mcmeta")) found = n.substring(0, slash + 1);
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

    /** Line breaks and tabs become spaces (same JSON outside strings, valid inside), other control characters go. */
    static byte[] cleanMeta(byte[] meta) {
        String s = new String(meta, StandardCharsets.UTF_8);
        String c = s.replace("﻿", "").replaceAll("[\\r\\n\\t]", " ").replaceAll("[\\x00-\\x1F]", "");
        return c.equals(s) ? meta : c.getBytes(StandardCharsets.UTF_8);
    }

    /** Fixes a zip of the resourcepacks folder in place. True when it was rewritten. */
    public static boolean fix(Path file) {
        try {
            byte[] b = Files.readAllBytes(file), f = fix(b);
            if (f == b) return false;
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, f);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            AuroraClient.LOGGER.info("Pack repaired: {}", file.getFileName());
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
