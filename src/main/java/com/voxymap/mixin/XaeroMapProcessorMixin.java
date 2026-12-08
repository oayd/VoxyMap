package com.voxymap.mixin;

import com.voxymap.VoxyCacheBackfill;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "xaero.map.MapProcessor", remap = false)
public abstract class XaeroMapProcessorMixin {
    @Redirect(
        method = "run",
        at = @At(value = "INVOKE", target = "Ljava/lang/Thread;sleep(J)V", remap = false),
        require = 0
    )
    private void vxb$fastSleepDuringBackfill(long millis) throws InterruptedException {
        if (VoxyCacheBackfill.isRunning() && millis > 1L) {
            java.util.concurrent.locks.LockSupport.parkNanos(250_000L);
        } else {
            Thread.sleep(millis);
        }
    }
}
