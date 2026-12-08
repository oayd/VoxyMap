package com.voxymap.mixin;

import com.voxymap.SurfaceRuleNormalizer;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.SurfaceRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "mobius.voxyseedgen.terrain.BiomeSurfaces", remap = false)
public abstract class BiomeSurfacesMixin {
    @Redirect(
        method = "read",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/NoiseGeneratorSettings;surfaceRule()Lnet/minecraft/world/level/levelgen/SurfaceRules$RuleSource;",
            remap = false
        ),
        require = 0
    )
    private static SurfaceRules.RuleSource vxb$normalizeMainSurfaceRule(NoiseGeneratorSettings settings) {
        return SurfaceRuleNormalizer.normalize(settings.surfaceRule());
    }

    @ModifyVariable(method = "read", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private static SurfaceRules.RuleSource vxb$normalizeExtraSurfaceRule(SurfaceRules.RuleSource ruleSource) {
        return SurfaceRuleNormalizer.normalize(ruleSource);
    }
}
