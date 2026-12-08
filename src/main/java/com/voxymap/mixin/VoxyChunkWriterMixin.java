package com.voxymap.mixin;

import com.voxymap.VoxyCacheBackfill;
import com.voxymap.VoxyXaeroBridge;
import mobius.voxyseedgen.terrain.ColumnSpans;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;

@Pseudo
@Mixin(targets = "mobius.voxyseedgen.voxy.VoxyChunkWriter", remap = false)
public abstract class VoxyChunkWriterMixin {
    @Shadow
    @Final
    private int minY;

    @Unique
    private final VoxyXaeroBridge.ChunkBuffer vxb$buffer = new VoxyXaeroBridge.ChunkBuffer();

    @Unique
    private boolean vxb$engineCaptured = false;

    @Unique
    private static volatile Field vxb$engineField;

    @Inject(method = "startChunk", at = @At("TAIL"), require = 0)
    private void vxb$onStartChunk(CallbackInfo ci) {
        this.vxb$buffer.reset();
    }

    @Inject(method = "column", at = @At("HEAD"), require = 0)
    private void vxb$onColumn(int blockX, int blockZ, int stride, ColumnSpans spans, CallbackInfo ci) {
        if (!this.vxb$engineCaptured) {
            this.vxb$engineCaptured = true;
            try {
                Field f = vxb$engineField;
                if (f == null) {
                    f = this.getClass().getDeclaredField("engine");
                    f.setAccessible(true);
                    vxb$engineField = f;
                }
                VoxyCacheBackfill.captureEngine(f.get(this));
            } catch (Throwable ignored) {}
        }

        if (spans == null) return;
        int count = spans.count();
        if (count <= 0) return;

        VoxyXaeroBridge.ChunkBuffer buf = this.vxb$buffer;
        int colIdx = buf.colCount;
        if (colIdx >= 256) return;

        int base = colIdx * VoxyXaeroBridge.MAX_SPANS_PER_COL;
        int kept = 0;

        for (int i = count - 1; i >= 0 && kept < VoxyXaeroBridge.MAX_SPANS_PER_COL; i--) {
            BlockState st = spans.state(i);
            if (st == null || st.isAir()) continue;
            int topY = this.minY + spans.top(i);
            int botY = this.minY + spans.bottom(i);
            if (topY <= botY) continue;
            int maxSpan = !st.getFluidState().isEmpty() ? 256 : 8;
            if (topY - botY > maxSpan) {
                botY = topY - maxSpan;
            }
            int slot = base + kept;
            buf.spanBottom[slot] = botY;
            buf.spanTop[slot] = topY;
            buf.spanState[slot] = st;
            buf.spanBiome[slot] = spans.biome(i);
            buf.spanLight[slot] = spans.light(i);
            kept++;
        }

        if (kept > 0) {
            buf.colLocalX[colIdx] = blockX & 15;
            buf.colLocalZ[colIdx] = blockZ & 15;
            buf.colStride[colIdx] = Math.max(1, Math.min(16, stride));
            buf.colSpanCount[colIdx] = kept;
            buf.colCount = colIdx + 1;
        }
    }

    @Inject(method = "chunkFinished", at = @At("HEAD"), require = 0)
    private void vxb$onChunkFinished(int chunkX, int chunkZ, CallbackInfo ci) {
        try {
            VoxyXaeroBridge.submitChunk(chunkX, chunkZ, this.minY, this.vxb$buffer);
        } finally {
            this.vxb$buffer.reset();
        }
    }
}
