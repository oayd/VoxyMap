package com.voxymap.mixin;

import com.voxymap.VoxyCacheBackfill;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.IOException;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Pseudo
@Mixin(targets = "xaero.map.file.MapSaveLoad", remap = false)
public abstract class XaeroMapSaveLoadMixin {
    @Redirect(
        method = "saveRegion",
        at = @At(value = "INVOKE", target = "Ljava/util/zip/ZipOutputStream;putNextEntry(Ljava/util/zip/ZipEntry;)V", remap = false),
        require = 0
    )
    private void voxyxaero$fastZipDuringBackfill(ZipOutputStream zos, ZipEntry entry) throws IOException {
        if (VoxyCacheBackfill.isRunning()) {
            zos.setLevel(Deflater.BEST_SPEED);
        }
        zos.putNextEntry(entry);
    }
}
