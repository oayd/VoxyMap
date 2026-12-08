package com.voxymap.mixin;

import com.voxymap.BridgeConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "xaero.map.world.MapDimension", remap = false)
public abstract class XaeroMapDimensionMixin {
    @Inject(method = "isUsingWorldSave", at = @At("HEAD"), cancellable = true, require = 0)
    private void vxb$persistSingleplayerMapTiles(CallbackInfoReturnable<Boolean> cir) {
        if (BridgeConfig.get().persistSingleplayerMap) {
            cir.setReturnValue(false);
        }
    }
}
