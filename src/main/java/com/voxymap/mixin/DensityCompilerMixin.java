package com.voxymap.mixin;

import com.voxymap.BridgeConfig;
import com.voxymap.DensityCompilerFixer;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Pseudo
@Mixin(targets = "mobius.voxyseedgen.sample.DensityCompiler", remap = false)
public abstract class DensityCompilerMixin {
    @Shadow
    @Final
    private List<Object> remembered;

    @Inject(method = "rebuild", at = @At("RETURN"), cancellable = true, require = 0)
    private void vxb$onRebuildReturn(DensityFunction original, CallbackInfoReturnable<DensityFunction> cir) {
        DensityFunction rebuilt = cir.getReturnValue();
        if (rebuilt == null || rebuilt == original) return;

        // Fix VoxySeedGen 0.3.1 bug: LastValue -> CompiledField$Remembered was not registered in remembered list
        if (rebuilt.getClass().getName().equals("mobius.voxyseedgen.sample.CompiledField$Remembered")) {
            if (this.remembered != null && !this.remembered.contains(rebuilt)) {
                this.remembered.add(rebuilt);
            }
        }

        if (DensityCompilerFixer.shouldSkip(rebuilt)) {
            cir.setReturnValue(original);
            return;
        }

        DensityCompilerFixer.recordPair(original, rebuilt);
    }
}
