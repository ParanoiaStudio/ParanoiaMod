package gg.aurora;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;

/** Appels du jeu qui changent de forme selon la version de Minecraft (le reste passe par stonecutter.gradle.kts). */
public final class Compat {
    private Compat() {}

    /** Matrice de projection de la caméra pour ce champ de vision. */
    public static Matrix4f projection(Minecraft mc, float fov) {
        //? if >=26.2 {
        /*
        var cam = mc.gameRenderer.mainCamera();
        return cam.getViewRotationProjectionMatrix(new Matrix4f()).mul(cam.getViewRotationMatrix(new Matrix4f()).invert());
        *///?} else {
        return mc.gameRenderer.getProjectionMatrix(fov);
        //?}
    }

    /** Lumière (bloc + ciel) d'une position, au format des sommets. */
    public static int light(Level level, BlockPos pos) {
        //? if >=26.2 {
        /*return net.minecraft.util.LightCoordsUtil.pack(level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos),
                level.getBrightness(net.minecraft.world.level.LightLayer.SKY, pos));
        *///?} else {
        return net.minecraft.client.renderer.LevelRenderer.getLightColor(level, pos);
        //?}
    }

    /** Reconstruit tous les chunks affichés (après un changement d'option de rendu). */
    public static void reloadChunks(Minecraft mc) {
        if (mc.level == null) return;
        //? if >=26.2 {
        /*mc.levelRenderer.invalidateCompiledGeometry(mc.level, mc.options, mc.gameRenderer.mainCamera(), mc.getBlockColors());
        *///?} else {
        mc.levelRenderer.allChanged();
        //?}
    }

    /** Ajoute un quad de modèle avec une couleur (0..1) et une lumière uniformes. */
    public static void quad(VertexConsumer vc, PoseStack.Pose pose, BakedQuad q, float r, float g, float b, float a, int light, int overlay) {
        //? if >=26.2 {
        /*var qi = new com.mojang.blaze3d.vertex.QuadInstance();
        qi.setColor(net.minecraft.util.ARGB.colorFromFloat(a, r, g, b));
        qi.setLightCoords(light);
        qi.setOverlayCoords(overlay);
        vc.putBakedQuad(pose, q, qi);
        *///?} else {
        vc.putBulkData(pose, q, r, g, b, a, light, overlay);
        //?}
    }

    /**
     * Sélecteur de fichier natif (ouvrir ou enregistrer), bloquant : à appeler hors du thread de rendu.
     * Renvoie le chemin choisi, ou null si annulé. exts : extensions sans point ("png", "gif").
     */
    public static String fileDialog(boolean save, String title, String defaultPath, String desc, String... exts) {
        //? if >=26.3 {
        /*
        var done = new java.util.concurrent.CompletableFuture<String>();
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            var filters = org.lwjgl.sdl.SDL_DialogFileFilter.calloc(1);
            var name = org.lwjgl.system.MemoryUtil.memUTF8(desc);
            var pattern = org.lwjgl.system.MemoryUtil.memUTF8(String.join(";", exts));
            filters.get(0).name(name).pattern(pattern);
            var holder = new org.lwjgl.sdl.SDL_DialogFileCallback[1];
            holder[0] = org.lwjgl.sdl.SDL_DialogFileCallback.create((user, list, filter) -> {
                String path = null;
                if (list != 0) {
                    long first = org.lwjgl.system.MemoryUtil.memGetAddress(list);
                    if (first != 0) path = org.lwjgl.system.MemoryUtil.memUTF8(first);
                }
                filters.free();
                org.lwjgl.system.MemoryUtil.memFree(name);
                org.lwjgl.system.MemoryUtil.memFree(pattern);
                holder[0].free();
                done.complete(path);
            });
            if (save) org.lwjgl.sdl.SDLDialog.SDL_ShowSaveFileDialog(holder[0], 0, mc.getWindow().handle(), filters, defaultPath);
            else org.lwjgl.sdl.SDLDialog.SDL_ShowOpenFileDialog(holder[0], 0, mc.getWindow().handle(), filters, (CharSequence) null, false);
        });
        return done.join();
        *///?} else {
        try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
            var filter = stack.mallocPointer(exts.length);
            for (String e : exts) filter.put(stack.UTF8("*." + e));
            filter.flip();
            return save ? org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_saveFileDialog(title, defaultPath, filter, desc)
                    : org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_openFileDialog(title, defaultPath, filter, desc, false);
        }
        //?}
    }
}
