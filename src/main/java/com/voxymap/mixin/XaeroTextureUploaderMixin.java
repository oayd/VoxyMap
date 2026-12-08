package com.voxymap.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "xaero.map.graphics.TextureUploader", remap = false)
public abstract class XaeroTextureUploaderMixin {
    @Shadow
    public abstract long requestNormal(
        int glTexture, int glPbo, int target, int level, int internalFormat,
        int width, int height, int border, long pixelsBufferOffset, int format, int type
    );

    @Inject(method = "requestSubsequentNormal(IIIIIIIJIIII)J", at = @At("HEAD"), cancellable = true, require = 0)
    private void voxyxaero$avoidCompressedSubImageCrash(
        int glTexture, int glPbo, int target, int level,
        int width, int height, int border, long pixelsBufferOffset,
        int format, int type, int xOffset, int yOffset,
        CallbackInfoReturnable<Long> cir
    ) {
        // When updating a full map tile texture (xOffset == 0 && yOffset == 0), use glTexImage2D (requestNormal
        // with GL_RGBA8 = 32856) instead of glTexSubImage2D. If the texture previously held a compressed cache
        // texture loaded from disk (.zip), glTexSubImage2D fails with GL_INVALID_VALUE (OpenGL error 1281:
        // "Invalid texture format"), crashing Xaero's World Map during LOD backfill updates.
        if (xOffset == 0 && yOffset == 0) {
            cir.setReturnValue(this.requestNormal(
                glTexture, glPbo, target, level, 32856,
                width, height, border, pixelsBufferOffset, format, type
            ));
        }
    }
}
