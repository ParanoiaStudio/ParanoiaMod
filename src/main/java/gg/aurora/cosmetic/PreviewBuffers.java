package gg.aurora.cosmetic;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lets the world effects (pets) draw inside a render layer: their vertices are recorded already
 * transformed, then handed to the layer's collector, one submission per render type.
 */
final class PreviewBuffers implements MultiBufferSource {
    private static final PoseStack IDENTITY = new PoseStack();
    private final SubmitNodeCollector out;
    private final Map<RenderType, Recorder> pending = new LinkedHashMap<>();

    PreviewBuffers(SubmitNodeCollector out) {
        this.out = out;
    }

    @Override
    public VertexConsumer getBuffer(RenderType type) {
        return pending.computeIfAbsent(type, t -> new Recorder());
    }

    void flush() {
        for (Map.Entry<RenderType, Recorder> e : pending.entrySet()) {
            Recorder r = e.getValue();
            if (r.count > 0) out.submitCustomGeometry(IDENTITY, e.getKey(), (pose, vc) -> r.replay(vc));
        }
        pending.clear();
    }

    private static final class Recorder implements VertexConsumer {
        private static final int STRIDE = 14, MASK = 13, COLOR = 1, UV = 2, UV1 = 4, UV2 = 8, NORMAL = 16;
        private float[] d = new float[STRIDE * 64];
        int count;

        private int put(int bit) {
            int i = (count - 1) * STRIDE;
            d[i + MASK] = Float.intBitsToFloat(Float.floatToRawIntBits(d[i + MASK]) | bit);
            return i;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            if ((count + 1) * STRIDE > d.length) d = Arrays.copyOf(d, d.length * 2);
            int i = count++ * STRIDE;
            Arrays.fill(d, i, i + STRIDE, 0f);
            d[i] = x;
            d[i + 1] = y;
            d[i + 2] = z;
            return this;
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(a << 24 | r << 16 | g << 8 | b); }
        @Override public VertexConsumer setColor(int argb) { d[put(COLOR) + 3] = Float.intBitsToFloat(argb); return this; }
        @Override public VertexConsumer setUv(float u, float v) { int i = put(UV); d[i + 4] = u; d[i + 5] = v; return this; }
        @Override public VertexConsumer setUv1(int u, int v) { int i = put(UV1); d[i + 6] = u; d[i + 7] = v; return this; }
        @Override public VertexConsumer setUv2(int u, int v) { int i = put(UV2); d[i + 8] = u; d[i + 9] = v; return this; }
        @Override public VertexConsumer setLineWidth(float w) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { int i = put(NORMAL); d[i + 10] = x; d[i + 11] = y; d[i + 12] = z; return this; }

        void replay(VertexConsumer vc) {
            for (int v = 0; v < count; v++) {
                int i = v * STRIDE, m = Float.floatToRawIntBits(d[i + MASK]);
                vc.addVertex(d[i], d[i + 1], d[i + 2]);
                if ((m & COLOR) != 0) vc.setColor(Float.floatToRawIntBits(d[i + 3]));
                if ((m & UV) != 0) vc.setUv(d[i + 4], d[i + 5]);
                if ((m & UV1) != 0) vc.setUv1((int) d[i + 6], (int) d[i + 7]);
                if ((m & UV2) != 0) vc.setUv2((int) d[i + 8], (int) d[i + 9]);
                if ((m & NORMAL) != 0) vc.setNormal(d[i + 10], d[i + 11], d[i + 12]);
            }
        }
    }
}
