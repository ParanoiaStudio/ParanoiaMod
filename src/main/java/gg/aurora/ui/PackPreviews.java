package gg.aurora.ui;

import static gg.aurora.ui.Draw.fit;
import gg.aurora.ItemPacks;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.world.item.ItemStack;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;

/** Previews for {@link ItemPacksScreen}: a pack's texture for an item, armor and end crystals as 3D models, blocks as cubes. */
final class PackPreviews {
    private final ItemPacksScreen screen;

    PackPreviews(ItemPacksScreen screen) {
        this.screen = screen;
    }

    static boolean isArmor(String key) {
        return key.endsWith("_armor");
    }

    static boolean isCrystal(String key) {
        return key.equals("cat:crystal");
    }

    /**
     * Tile picture. No pack = the real screen.vanilla texture (never whatever happens to be loaded), so a label
     * and its picture always agree. Crystals and armor show the entity, not the item.
     */
    void icon(GuiGraphics g, String key, String pack, float x, float y, float s, float a) {
        Identifier first = ItemPacks.itemsOf(key).isEmpty() ? null : ItemPacks.itemsOf(key).get(0);
        String name = pack == null ? ItemPacks.VANILLA : pack;
        PackResources r = screen.pack(name);
        if (first != null && r != null && (isArmor(key) || isCrystal(key))) {
            // armor: a real armor stand wearing the pack's textures, exactly like the vanilla preview
            if (isArmor(key) && Minecraft.getInstance().level != null && entity(g, key, name, r, first, x, y, s)) return;
            // crystal: the real spinning 3D crystal on every card, each with its own pack texture
            if (isCrystal(key) && Minecraft.getInstance().level != null) {
                Identifier f = ItemPacks.entityFiles(first).get(0);
                Identifier tex = ItemPacks.load(name, r, f);
                if (tex == null) tex = ItemPacks.load(ItemPacks.VANILLA, screen.pack(ItemPacks.VANILLA), f);
                if (tex != null && entity(g, key, null, null, null, x, y, s, tex)) return;
            }
            // already applied: the real 3D entity with the loaded textures
            String loaded = ItemPacks.mapping(screen.applied).get(key);
            boolean live = java.util.Objects.equals(loaded, pack) && Minecraft.getInstance().level != null;
            if (live && entity(g, key, null, null, null, x, y, s)) return;
            if (isArmor(key) ? mannequin(g, name, r, first, x, y, s, a) : crystal(g, name, r, first, x, y, s, a)) return;
        }
        if (first != null && r != null && blockFaces(g, key, name, r, x + s / 2, y + s / 2, s * 0.5f, a)) return;
        Identifier tex = r == null || first == null ? null : ItemPacks.previewTexture(name, r, first);
        if (tex == null) {
            g.pose().pushMatrix();
            g.pose().translate(x + (s - 32) / 2, y + (s - 32) / 2);
            g.pose().scale(2, 2);
            g.renderItem(ItemPacksScreen.iconOf(key), 0, 0);
            g.pose().popMatrix();
            return;
        }
        if (ItemPacksScreen.iconOf(key).getItem() instanceof net.minecraft.world.item.BlockItem && !ItemPacks.flatBlock(first)) cube(g, tex, x + s / 2, y + s / 2, s * 0.5f, a);
        else picture(g, tex, x, y, s, a);
    }

    /** Draws a loaded texture, playing its animation if it has one. */
    void picture(GuiGraphics g, Identifier tex, float x, float y, float s, float a) {
        int[] i = ItemPacks.info(tex);
        if (i == null) {
            Draw.image(g, tex, x, y, s, s, 1, 1, 0, 0, 1, 1, Draw.withAlpha(0xFFFFFF, a));
            return;
        }
        int frame = i[2] <= 1 ? 0 : (int) (System.currentTimeMillis() / (50L * i[3]) % i[2]);
        Draw.image(g, tex, x, y, s, s, i[0], i[1] * i[2], 0, frame * i[1], i[0], i[1], Draw.withAlpha(0xFFFFFF, a));
    }

    final Map<String, net.minecraft.world.entity.Entity> entities = new HashMap<>();

    /**
     * Real entity in the tile (armor stand with the full set, end crystal). False if it can't be built.
     * With a pack, the armor pieces point to a preview equipment asset built from that pack's textures
     * (screen.vanilla asset if the pack has none for screen armor, so the tile still shows the real thing).
     */
    boolean entity(GuiGraphics g, String key, String packName, PackResources r, Identifier first, float x, float y, float s) {
        return entity(g, key, packName, r, first, x, y, s, null);
    }

    boolean entity(GuiGraphics g, String key, String packName, PackResources r, Identifier first, float x, float y, float s, Identifier crystalTex) {
        net.minecraft.resources.ResourceKey<net.minecraft.world.item.equipment.EquipmentAsset> asset =
                packName == null || r == null || first == null ? null : ItemPacks.previewAsset(packName, r, first);
        if (packName != null && asset == null && !ItemPacks.VANILLA.equals(packName)) return false;
        try {
            var e = entities.computeIfAbsent(packName == null ? key : key + "|" + packName, k -> {
                if (isCrystal(key)) return new net.minecraft.world.entity.boss.enderdragon.EndCrystal(Minecraft.getInstance().level, 0, 0, 0);
                var st = new net.minecraft.world.entity.decoration.ArmorStand(Minecraft.getInstance().level, 0, 0, 0);
                for (Identifier id : ItemPacks.itemsOf(key)) {
                    ItemStack it = new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(id));
                    var eq = it.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
                    if (eq == null) continue;
                    if (asset != null) {
                        it.set(net.minecraft.core.component.DataComponents.EQUIPPABLE,
                                net.minecraft.world.item.equipment.Equippable.builder(eq.slot()).setAsset(asset).setEquipSound(eq.equipSound()).build());
                    }
                    st.setItemSlot(eq.slot(), it);
                }
                return st;
            });
            var render = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(e);
            var state = render.createRenderState(e, 1f);
            if (crystalTex != null) ItemPacks.CRYSTAL_PREVIEW.put(state, crystalTex);
            state.lightCoords = 0xF000F0;
            state.shadowPieces.clear();
            state.outlineColor = 0;
            state.ageInTicks = (System.currentTimeMillis() % 100000L) / 50f;
            float height = isCrystal(key) ? 2f : 2.1f;
            if (state instanceof net.minecraft.client.renderer.entity.state.LivingEntityRenderState l) {
                l.bodyRot = 200;
                l.yRot = 0;
                l.xRot = 0;
            }
            var rot = new org.joml.Quaternionf().rotateZ((float) Math.PI);
            Draw.entity3d(g, state, s / height, new org.joml.Vector3f(0, height / 2, 0), rot, null,
                    Math.round(x), Math.round(y), Math.round(x + s), Math.round(y + s));
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** Pack preview of a full armor set: front view on a small stand, drawn from the worn textures. */
    boolean mannequin(GuiGraphics g, String name, PackResources r, Identifier first, float x, float y, float s, float a) {
        var files = ItemPacks.entityFiles(first);
        if (files.size() < 2) return false;
        Identifier body = ItemPacks.load(name, r, files.get(0)), legs = ItemPacks.load(name, r, files.get(1));
        if (body == null) {
            PackResources van = screen.pack(ItemPacks.VANILLA);
            body = ItemPacks.load(ItemPacks.VANILLA, van, files.get(0));
            legs = ItemPacks.load(ItemPacks.VANILLA, van, files.get(1));
        }
        if (body == null) return false;
        float k = s / 44f, ox = x + s / 2 - 1 * k, oy = y + s * 0.5f - 15 * k;
        int tint = first.getPath().contains("leather") ? 0xA06540 : 0xFFFFFF;
        // painter's order for a three-quarter view from the front right
        box(g, STAND, 64, 64, ox, oy, k, -6, 31, -6, 12, 1, 12, 0, 32, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, -3, 20, -1, 2, 11, 2, 8, 0, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, 1, 20, -1, 2, 11, 2, 40, 16, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, -4, 18, -1, 8, 2, 2, 0, 48, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, -6, 8, -1.5f, 12, 3, 3, 0, 26, 0xFFFFFF, a);
        box(g, STAND, 64, 64, ox, oy, k, -1, 1, -1, 2, 7, 2, 0, 0, 0xFFFFFF, a);
        int tw = texW(body), th = texH(body);
        box(g, body, tw, th, ox, oy, k, -9, 7, -3, 6, 14, 6, 40, 16, 4, 12, 4, tint, a);
        if (legs != null) {
            int lw = texW(legs), lh = texH(legs);
            box(g, legs, lw, lh, ox, oy, k, -4.5f, 19.5f, -2.5f, 5, 13, 5, 0, 16, 4, 12, 4, tint, a);
            box(g, legs, lw, lh, ox, oy, k, -0.5f, 19.5f, -2.5f, 5, 13, 5, 0, 16, 4, 12, 4, tint, a);
        }
        box(g, body, tw, th, ox, oy, k, -5, 19, -3, 6, 14, 6, 0, 16, 4, 12, 4, tint, a);
        box(g, body, tw, th, ox, oy, k, -1, 19, -3, 6, 14, 6, 0, 16, 4, 12, 4, tint, a);
        box(g, body, tw, th, ox, oy, k, -5, 7, -3, 10, 14, 6, 16, 16, 8, 12, 4, tint, a);
        box(g, body, tw, th, ox, oy, k, 3, 7, -3, 6, 14, 6, 40, 16, 4, 12, 4, tint, a);
        box(g, body, tw, th, ox, oy, k, -5, -1, -5, 10, 10, 10, 0, 0, 8, 8, 8, tint, a);
        return true;
    }

    static final Identifier STAND = Identifier.withDefaultNamespace("textures/entity/armorstand/wood.png");
    /** Screen axes of the three-quarter view: x to the right, y down, z towards the viewer. */
    static final float EXX = 0.87f, EXY = 0.17f, EZX = -0.5f, EZY = 0.3f;

    static int texW(Identifier t) {
        int[] i = ItemPacks.info(t);
        return i == null ? 64 : i[0];
    }

    static int texH(Identifier t) {
        int[] i = ItemPacks.info(t);
        return i == null ? 32 : i[1];
    }

    void box(GuiGraphics g, Identifier tex, int tw, int th, float ox, float oy, float k, float x, float y, float z, float w, float h, float d,
                     int u, int v, int tint, float a) {
        box(g, tex, tw, th, ox, oy, k, x, y, z, w, h, d, u, v, (int) w, (int) h, (int) d, tint, a);
    }

    /** A model cube: position and size in model pixels, then its texture net (inflated cubes keep their net). */
    void box(GuiGraphics g, Identifier tex, int tw, int th, float ox, float oy, float k, float x, float y, float z, float w, float h, float d,
                     int u, int v, int nw, int nh, int nd, int tint, float a) {
        float q = tw / 64f;
        float x1 = x + w, z1 = z + d;
        // right side, top, front: the three faces this view shows
        face(g, tex, tw, th, ox + k * (x1 * EXX + z1 * EZX), oy + k * (x1 * EXY + z1 * EZY + y), -EZX * k, -EZY * k, 0, k, d, h,
                u * q, (v + nd) * q, nd * q, nh * q, tint, 0.68f, a);
        face(g, tex, tw, th, ox + k * (x * EXX + z * EZX), oy + k * (x * EXY + z * EZY + y), EXX * k, EXY * k, EZX * k, EZY * k, w, d,
                (u + nd) * q, v * q, nw * q, nd * q, tint, 1f, a);
        face(g, tex, tw, th, ox + k * (x * EXX + z1 * EZX), oy + k * (x * EXY + z1 * EZY + y), EXX * k, EXY * k, 0, k, w, h,
                (u + nd) * q, (v + nd) * q, nw * q, nh * q, tint, 0.86f, a);
    }

    void face(GuiGraphics g, Identifier tex, int tw, int th, float px, float py, float ax, float ay, float bx, float by, float w, float h,
                      float u, float v, float uw, float vh, int tint, float shade, float a) {
        g.pose().pushMatrix();
        g.pose().translate(px, py);
        g.pose().mul(new org.joml.Matrix3x2f(ax, ay, bx, by, 0, 0));
        int r = Math.round((tint >> 16 & 255) * shade), gr = Math.round((tint >> 8 & 255) * shade), b = Math.round((tint & 255) * shade);
        Draw.image(g, tex, 0, 0, w, h, tw, th, u, v, uw, vh, Draw.withAlpha(r << 16 | gr << 8 | b, a));
        g.pose().popMatrix();
    }

    /** Pack preview of the crystal: its entity texture on a cube over the bedrock base. */
    boolean crystal(GuiGraphics g, String name, PackResources r, Identifier first, float x, float y, float s, float a) {
        Identifier f = ItemPacks.entityFiles(first).get(0);
        Identifier tex = ItemPacks.load(name, r, f);
        if (tex == null) tex = ItemPacks.load(ItemPacks.VANILLA, screen.pack(ItemPacks.VANILLA), f);
        if (tex == null) return false;
        float c = s * 0.34f, cx = x + s / 2, cy = y + s * 0.5f;
        int[] i = ItemPacks.info(tex);
        float q = i == null ? 1 : i[0] / 64f;
        int tw = i == null ? 64 : i[0], th = i == null ? 32 : i[1];
        // each face its own square of the box layout: glass frame (u 0) around the rune core (u 32)
        float[][] uv = {{8, 0}, {0, 8}, {8, 8}};
        for (int k = 0; k < 3; k++) {
            float[] fc = FACES[k];
            face(g, cx, cy, c, fc);
            int v = shade(fc, a);
            Draw.image(g, tex, c * 0.2f, c * 0.2f, c * 0.6f, c * 0.6f, tw, th, (uv[k][0] + 32) * q, uv[k][1] * q, 8 * q, 8 * q, v);
            Draw.image(g, tex, 0, 0, c, c, tw, th, uv[k][0] * q, uv[k][1] * q, 8 * q, 8 * q, v);
            g.pose().popMatrix();
        }
        return true;
    }

    /** Isometric faces: shear matrix, offset from the centre (in radii) and shading. Top, left, right. */
    static final float[][] FACES = {{1, 0.5f, -1, 0.5f, 0, -1, 1f}, {1, 0.5f, 0, 1, -1, -0.5f, 0.62f}, {1, -0.5f, 0, 1, 0, 0, 0.8f}};

    /** Pushes the pose of one cube face; draw in 0..r then pop. */
    static void face(GuiGraphics g, float cx, float cy, float r, float[] f) {
        g.pose().pushMatrix();
        g.pose().translate(cx + f[4] * r, cy + f[5] * r);
        g.pose().mul(new org.joml.Matrix3x2f(f[0], f[1], f[2], f[3], 0, 0));
    }

    static int shade(float[] f, float a) {
        int c = Math.round(255 * f[6]);
        return Draw.withAlpha((c << 16) | (c << 8) | c, a);
    }

    /** Current frame of a loaded texture: {width, frame height, v offset}. */
    static int[] frame(Identifier tex) {
        int[] i = ItemPacks.info(tex);
        if (i == null) return new int[]{16, 16, 0, 16};
        int f = i[2] <= 1 ? 0 : (int) (System.currentTimeMillis() / (50L * i[3]) % i[2]);
        return new int[]{i[0], i[1], f * i[1], i[1] * i[2]};
    }

    /** Whole texture (current frame) on a face. */
    static void full(GuiGraphics g, Identifier tex, float r, int argb) {
        int[] f = frame(tex);
        Draw.image(g, tex, 0, 0, r, r, f[0], f[3], 0, f[2], f[0], f[1], argb);
    }

    /** Isometric cube from one texture: three sheared faces with simple shading. */
    void cube(GuiGraphics g, Identifier tex, float cx, float cy, float r, float a) {
        cube(g, tex, tex, tex, cx, cy, r, a);
    }

    void cube(GuiGraphics g, Identifier top, Identifier left, Identifier right, float cx, float cy, float r, float a) {
        Identifier[] t = {top, left, right};
        for (int k = 0; k < 3; k++) {
            face(g, cx, cy, r, FACES[k]);
            full(g, t[k], r, shade(FACES[k], a));
            g.pose().popMatrix();
        }
    }

    /** Pack texture, or the game's own when the pack doesn't have it. */
    Identifier tex(String name, PackResources r, String path) {
        Identifier id = Identifier.withDefaultNamespace(path);
        Identifier out = ItemPacks.load(name, r, id);
        return out != null ? out : ItemPacks.load(ItemPacks.VANILLA, screen.pack(ItemPacks.VANILLA), id);
    }

    /**
     * Blocks whose faces differ: the charged respawn anchor (glowing top, level 4 side) and the ender chest
     * (entity texture: lid, latch side with the eye). False if the textures can't be found.
     */
    boolean blockFaces(GuiGraphics g, String key, String name, PackResources r, float cx, float cy, float rad, float a) {
        if (key.equals("cat:anchor")) {
            Identifier top = tex(name, r, "textures/block/respawn_anchor_top.png"), side = tex(name, r, "textures/block/respawn_anchor_side4.png");
            if (top == null || side == null) return false;
            cube(g, top, side, side, cx, cy, rad, a);
            return true;
        }
        if (!key.equals("cat:ender_chest")) return false;
        Identifier id = Identifier.withDefaultNamespace("textures/entity/chest/ender.png");
        Identifier t = ItemPacks.loadFlipped(name, r, id);
        if (t == null) t = ItemPacks.loadFlipped(ItemPacks.VANILLA, screen.pack(ItemPacks.VANILLA), id);
        if (t == null) return false;
        int[] i = ItemPacks.info(t);
        int tw = i == null ? 64 : i[0], th = i == null ? 64 : i[1];
        float q = tw / 64f, c = rad * 0.9f;
        cy += rad * 0.08f;
        // chest model is drawn upside down: every part of its texture is flipped vertically
        for (int k = 0; k < 3; k++) {
            face(g, cx, cy, c, FACES[k]);
            int col = shade(FACES[k], a);
            if (k == 0) {
                flipped(g, t, 0, 0, c, c, tw, th, 28 * q, 0, 14 * q, 14 * q, col);
            } else {
                float u = (k == 1 ? 0 : 42) * q; // left: side, right: front with the eye
                flipped(g, t, 0, 0, c, c / 3f, tw, th, u, 14 * q, 14 * q, 5 * q, col);
                flipped(g, t, 0, c / 3f, c, c * 2 / 3f, tw, th, u, 33 * q, 14 * q, 10 * q, col);
                if (k == 2) flipped(g, t, c * 6 / 14f, c * 2 / 15f, c * 2 / 14f, c * 4 / 15f, tw, th, 1 * q, 1 * q, 2 * q, 4 * q, col);
            }
            g.pose().popMatrix();
        }
        return true;
    }

    /** Region (u, v, uw, vh) of the texture, shown upside down: read from the flipped copy, drawn upright. */
    static void flipped(GuiGraphics g, Identifier tex, float x, float y, float w, float h, int tw, int th, float u, float v, float uw, float vh, int argb) {
        Draw.image(g, tex, x, y, w, h, tw, th, u, th - v - vh, uw, vh, argb);
    }

    /** Applies the current choices now (same reload as the screen.vanilla pack screen). */
}
