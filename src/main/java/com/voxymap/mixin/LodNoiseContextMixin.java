package com.voxymap.mixin;

import com.voxymap.BridgeConfig;
import com.voxymap.DensityCompilerFixer;
import com.voxymap.VoxyMapMod;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "mobius.voxyseedgen.sample.LodNoiseContext", remap = false)
public abstract class LodNoiseContextMixin {
    @Shadow
    public static String compiledMismatch(RandomState randomState, NoiseGeneratorSettings settings) {
        return null;
    }

    @Inject(method = "compiledMismatch", at = @At("HEAD"), require = 0)
    private static void vxb$beforeMismatchCheck(RandomState randomState, NoiseGeneratorSettings settings, CallbackInfoReturnable<String> cir) {
        if (!BridgeConfig.get().fixCompiledDensity) return;
        DensityCompilerFixer.beginCheck();
    }

    @Inject(method = "compiledMismatch", at = @At("RETURN"), cancellable = true, require = 0)
    private static void vxb$afterMismatchCheck(RandomState randomState, NoiseGeneratorSettings settings, CallbackInfoReturnable<String> cir) {
        if (!BridgeConfig.get().fixCompiledDensity) return;
        String mismatch = cir.getReturnValue();
        int depth = DensityCompilerFixer.getRetryDepth();
        try {
            if (mismatch == null) {
                if (depth > 0) {
                    VoxyMapMod.LOGGER.info("[VoxyMap] Voxy SeedGen compiled density functions PASSED verification after pinpoint fix!");
                }
                return;
            }
            if (depth < 3 && DensityCompilerFixer.diagnoseAndSkipFromMismatch(mismatch)) {
                DensityCompilerFixer.setRetryDepth(depth + 1);
                try {
                    String retry = compiledMismatch(randomState, settings);
                    cir.setReturnValue(retry);
                } finally {
                    DensityCompilerFixer.setRetryDepth(depth);
                }
            }
        } finally {
            if (depth == 0) {
                DensityCompilerFixer.endCheck();
            }
        }
    }
}
