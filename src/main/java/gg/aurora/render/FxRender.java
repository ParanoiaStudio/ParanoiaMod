package gg.aurora.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import gg.aurora.mixin.RenderPipelinesAccessor;
import gg.aurora.mixin.RenderTypeInvoker;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * Rendu « lumière » des effets : shader d'entité émissif avec mélange additif (SRC_ALPHA, ONE), sans
 * écriture de profondeur ni élimination des faces. Les couleurs s'ajoutent à la scène comme une
 * vraie source lumineuse (bloom naturel là où les effets se superposent), tout en restant cachées
 * derrière les blocs. L'alpha (couleur et texture) règle l'intensité ajoutée.
 */
public final class FxRender {
    private FxRender() {}

    private static RenderPipeline pipeline;
    private static final Map<Identifier, RenderType> TYPES = new HashMap<>();

    private static RenderPipeline pipeline() {
        if (pipeline == null) {
            pipeline = RenderPipeline.builder(RenderPipelinesAccessor.aurora$matricesFog())
                    .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/fx_additive"))
                    .withVertexShader("core/entity")
                    .withFragmentShader("core/entity")
                    .withShaderDefine("EMISSIVE")
                    .withShaderDefine("NO_OVERLAY")
                    .withShaderDefine("NO_CARDINAL_LIGHTING")
                    .withSampler("Sampler0")
                    .withBlend(BlendFunction.LIGHTNING)
                    .withDepthWrite(false)
                    .withCull(false)
                    .withVertexFormat(DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS)
                    .build();
            IrisCompat.assign(pipeline, "EMISSIVE_ENTITIES");
        }
        return pipeline;
    }

    private static RenderPipeline mirror;
    private static final Map<Identifier, RenderType> MIRROR = new HashMap<>();

    /**
     * Sol miroir : modèle translucide sans test de profondeur (le reflet est sous le sol, il doit
     * apparaître « dans » sa surface). Dessiné avant le joueur, qui le recouvre ensuite.
     */
    public static RenderType mirror(Identifier texture) {
        if (mirror == null) {
            mirror = RenderPipeline.builder(RenderPipelinesAccessor.aurora$matricesFog())
                    .withLocation(Identifier.fromNamespaceAndPath("aurora", "pipeline/mirror"))
                    .withVertexShader("core/entity")
                    .withFragmentShader("core/entity")
                    .withShaderDefine("EMISSIVE")
                    .withShaderDefine("NO_OVERLAY")
                    .withShaderDefine("NO_CARDINAL_LIGHTING")
                    .withShaderDefine("ALPHA_CUTOUT", 0.1f)
                    .withSampler("Sampler0")
                    .withBlend(BlendFunction.TRANSLUCENT)
                    .withDepthWrite(false)
                    .withDepthTestFunction(com.mojang.blaze3d.platform.DepthTestFunction.NO_DEPTH_TEST)
                    .withCull(false)
                    .withVertexFormat(DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS)
                    .build();
            IrisCompat.assign(mirror, "ENTITIES_TRANSLUCENT");
        }
        return MIRROR.computeIfAbsent(texture, t -> RenderTypeInvoker.aurora$create("aurora_mirror",
                RenderSetup.builder(mirror).withTexture("Sampler0", t).sortOnUpload().createRenderSetup()));
    }

    /** Sommet plein feu (lumière max, sans overlay) des effets. */
    public static void vertex(VertexConsumer vc, Matrix4f m, float x, float y, float z, float u, float v, int col) {
        vc.addVertex(m, x, y, z).setColor(col).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0).setNormal(0, 1, 0);
    }

    /** Quad face caméra (r, u : axes droite et haut de la caméra), demi-largeur w, demi-hauteur h. */
    public static void quad(VertexConsumer vc, Matrix4f m, Vector3f r, Vector3f u, float x, float y, float z, float w, float h, int col) {
        float rx = r.x * w, ry = r.y * w, rz = r.z * w, ux = u.x * h, uy = u.y * h, uz = u.z * h;
        vertex(vc, m, x - rx - ux, y - ry - uy, z - rz - uz, 0, 1, col);
        vertex(vc, m, x + rx - ux, y + ry - uy, z + rz - uz, 1, 1, col);
        vertex(vc, m, x + rx + ux, y + ry + uy, z + rz + uz, 1, 0, col);
        vertex(vc, m, x - rx + ux, y - ry + uy, z - rz + uz, 0, 0, col);
    }

    /** Sprite carré face caméra, opacité a (0..1) ; rien si invisible. */
    public static void sprite(VertexConsumer vc, Matrix4f m, Vector3f r, Vector3f u, float x, float y, float z, float s, int rgb, float a) {
        if (a <= 0.004f) return;
        quad(vc, m, r, u, x, y, z, s, s, (Math.min(255, Math.round(a * 255)) << 24) | (rgb & 0xFFFFFF));
    }

    /** Type de rendu additif pour une texture (blanche pour la géométrie, halo doux pour le bloom). */
    public static RenderType additive(Identifier texture) {
        return TYPES.computeIfAbsent(texture, t -> RenderTypeInvoker.aurora$create("aurora_fx_additive",
                RenderSetup.builder(pipeline()).withTexture("Sampler0", t).createRenderSetup()));
    }
}
