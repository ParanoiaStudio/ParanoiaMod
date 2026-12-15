package gg.aurora;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a picture (or every frame of a GIF) into the shield model texture, like tools/gen_gear.py does for the
 * shield designs: the chosen part becomes the front of the plate (12 x 22 in vanilla pixels), a darker mirror the
 * back, the rim and the handle come from the vanilla shield. The texture is 64k x 64k (k pixels per vanilla pixel).
 */
public final class ShieldImport {
    private ShieldImport() {}

    /** Width / height of the front of the plate. */
    public static final float RATIO = 12f / 22f;
    private static final Identifier BASE = Identifier.fromNamespaceAndPath("aurora", "textures/cosmetic/shield_base.png");
    private static volatile int[] base;

    /** Pixels per vanilla shield pixel: sharp for a still image, smaller for animations so memory stays low. */
    public static int scaleFor(int frames) {
        return frames <= 1 ? 16 : frames <= 48 ? 4 : 3;
    }

    /** Vanilla shield without pattern, 64 x 64 ARGB (read once from the mod's resources). */
    private static int[] base() {
        int[] b = base;
        if (b != null) return b;
        try (var in = Minecraft.getInstance().getResourceManager().open(BASE); NativeImage img = NativeImage.read(in)) {
            b = new int[64 * 64];
            for (int y = 0; y < 64; y++) {
                for (int x = 0; x < 64; x++) b[y * 64 + x] = img.getPixel(x, y);
            }
        } catch (Exception e) {
            b = new int[64 * 64];
            java.util.Arrays.fill(b, 0xFF6B5034);
        }
        base = b;
        return b;
    }

    /** Model frames from the crop rectangle (source pixels, 12:22). */
    public static CapeImport.Frames build(CapeImport.Frames src, int cx, int cy, int cw, int ch) {
        return build(src, cx, cy, cw, ch, scaleFor(src.argb().size()));
    }

    /** Model frames from front frames that are already 12:22 (a shield downloaded from the server). */
    public static CapeImport.Frames fromFaces(CapeImport.Frames faces, int k) {
        if (faces.w() != 12 * k || faces.h() != 22 * k) return build(faces, 0, 0, faces.w(), faces.h(), k);
        return model(faces, k);
    }

    private static CapeImport.Frames build(CapeImport.Frames src, int cx, int cy, int cw, int ch, int k) {
        List<int[]> faces = new ArrayList<>(src.argb().size());
        for (int[] f : src.argb()) faces.add(CapeImport.sample(f, src.w(), src.h(), cx, cy, cw, ch, 12 * k, 22 * k));
        return model(new CapeImport.Frames(12 * k, 22 * k, faces, src.delays()), k);
    }

    private static CapeImport.Frames model(CapeImport.Frames faces, int k) {
        int[] b = base();
        int W = 64 * k;
        int[] template = new int[W * W];
        for (int y = 0; y < W; y++) {
            for (int x = 0; x < W; x++) template[y * W + x] = b[(y / k) * 64 + x / k];
        }
        List<int[]> out = new ArrayList<>(faces.argb().size());
        int fw = 12 * k, fh = 22 * k;
        for (int[] face : faces.argb()) {
            int[] img = template.clone();
            for (int y = 0; y < fh; y++) {
                for (int x = 0; x < fw; x++) {
                    int p = face[y * fw + x];
                    if ((p >>> 24) < 255) p = blend(0xFF141418, p);
                    img[(k + y) * W + k + x] = p;
                    img[(k + y) * W + 14 * k + (fw - 1 - x)] = shade(p, 0.5f);
                }
            }
            out.add(img);
        }
        return new CapeImport.Frames(W, W, out, faces.delays());
    }

    /**
     * Front of every frame of a built model strip (pasted unchanged at (k, k), 12k x 22k).
     * @param strip pixels of the shield file, frames stacked top to bottom, each w x w
     */
    public static CapeImport.Frames faces(int[] strip, int w, int[] delays) {
        int k = w / 64, n = delays.length, fw = 12 * k, fh = 22 * k;
        List<int[]> out = new ArrayList<>(n);
        for (int f = 0; f < n; f++) {
            int[] face = new int[fw * fh];
            for (int y = 0; y < fh; y++) System.arraycopy(strip, (f * w + k + y) * w + k, face, y * fw, fw);
            out.add(face);
        }
        return new CapeImport.Frames(fw, fh, out, delays.clone());
    }

    /** Wardrobe card: the front, centred on a 256 x 256 transparent square like the built-in designs. */
    public static int[] icon(int[] face, int fw, int fh) {
        int[] out = new int[256 * 256];
        int h = 220, w = 120;
        int[] small = CapeImport.sample(face, fw, fh, 0, 0, fw, fh, w, h);
        int ox = (256 - w) / 2, oy = (256 - h) / 2;
        for (int y = 0; y < h; y++) System.arraycopy(small, y * w, out, (oy + y) * 256 + ox, w);
        return out;
    }

    private static int blend(int under, int p) {
        int a = p >>> 24;
        int r = ((p >> 16 & 255) * a + (under >> 16 & 255) * (255 - a)) / 255;
        int g = ((p >> 8 & 255) * a + (under >> 8 & 255) * (255 - a)) / 255;
        int bl = ((p & 255) * a + (under & 255) * (255 - a)) / 255;
        return 0xFF000000 | r << 16 | g << 8 | bl;
    }

    private static int shade(int p, float f) {
        return p & 0xFF000000 | Math.round((p >> 16 & 255) * f) << 16 | Math.round((p >> 8 & 255) * f) << 8 | Math.round((p & 255) * f);
    }
}
