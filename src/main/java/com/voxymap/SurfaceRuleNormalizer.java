package com.voxymap;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.random.SimpleWeightedRandomList;
import net.minecraft.util.random.WeightedEntry;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.SurfaceRules;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SurfaceRuleNormalizer {
    private SurfaceRuleNormalizer() {}

    private static final class Stats {
        int transientMerged;
        int reference;
        int weighted;
        int bands;
        int namespaced;
        int allOf;
        int anyOf;
        int biomeCond;
    }

    public static SurfaceRules.RuleSource normalize(SurfaceRules.RuleSource root) {
        if (root == null || !BridgeConfig.get().normalizeSurfaceRules) return root;
        Stats stats = new Stats();
        try {
            SurfaceRules.RuleSource out = walk(root, stats, 0);
            if (stats.transientMerged > 0 || stats.reference > 0 || stats.weighted > 0 || stats.bands > 0
                || stats.allOf > 0 || stats.anyOf > 0 || stats.biomeCond > 0) {
                VoxyMapMod.LOGGER.info(
                    "[VoxyMap] Normalized modded surface rules for Voxy SeedGen: TransientMerged={}, Reference={}, Weighted={}, Bands={}, Namespaced={}, AllOf={}, AnyOf={}, BiomeCond={}",
                    stats.transientMerged, stats.reference, stats.weighted, stats.bands, stats.namespaced,
                    stats.allOf, stats.anyOf, stats.biomeCond
                );
            }
            return out != null ? out : root;
        } catch (Throwable t) {
            VoxyMapMod.LOGGER.warn("[VoxyMap] Surface rule normalization failed, using original: {}", t.toString());
            return root;
        }
    }

    @SuppressWarnings("unchecked")
    private static SurfaceRules.RuleSource walk(SurfaceRules.RuleSource node, Stats stats, int depth) throws Throwable {
        if (node == null || depth > 64) return node;
        String cls = node.getClass().getName();

        // 1. Lithostitched TransientMergedRule(List<RuleSource> rules, RuleSource original)
        if (cls.equals("dev.worldgen.lithostitched.impl.worldgen.surface.rule.TransientMergedRule")) {
            stats.transientMerged++;
            Method mRules = node.getClass().getMethod("rules");
            Method mOrig = node.getClass().getMethod("original");
            List<SurfaceRules.RuleSource> rules = (List<SurfaceRules.RuleSource>) mRules.invoke(node);
            SurfaceRules.RuleSource orig = (SurfaceRules.RuleSource) mOrig.invoke(node);
            List<SurfaceRules.RuleSource> flat = new ArrayList<>();
            if (rules != null) {
                for (SurfaceRules.RuleSource r : rules) {
                    SurfaceRules.RuleSource nr = walk(r, stats, depth + 1);
                    if (nr != null) flat.add(nr);
                }
            }
            if (orig != null) {
                SurfaceRules.RuleSource no = walk(orig, stats, depth + 1);
                if (no != null) flat.add(no);
            }
            if (flat.isEmpty()) return orig;
            if (flat.size() == 1) return flat.get(0);
            return SurfaceRules.sequence(flat.toArray(new SurfaceRules.RuleSource[0]));
        }

        // 2. Lithostitched ReferenceRule(HolderSet<RuleSource> rules)
        if (cls.equals("dev.worldgen.lithostitched.impl.worldgen.surface.rule.ReferenceRule")) {
            stats.reference++;
            Method mRules = node.getClass().getMethod("rules");
            HolderSet<SurfaceRules.RuleSource> hs = (HolderSet<SurfaceRules.RuleSource>) mRules.invoke(node);
            List<SurfaceRules.RuleSource> flat = new ArrayList<>();
            if (hs != null) {
                for (Holder<SurfaceRules.RuleSource> h : hs) {
                    if (h != null && h.isBound()) {
                        SurfaceRules.RuleSource nr = walk(h.value(), stats, depth + 1);
                        if (nr != null) flat.add(nr);
                    }
                }
            }
            if (flat.isEmpty()) return node;
            if (flat.size() == 1) return flat.get(0);
            return SurfaceRules.sequence(flat.toArray(new SurfaceRules.RuleSource[0]));
        }

        // 3. TerraBlender NamespacedSurfaceRuleSource(RuleSource base, Map<String, RuleSource> sources)
        if (cls.equals("terrablender.worldgen.surface.NamespacedSurfaceRuleSource")) {
            stats.namespaced++;
            Method mBase = node.getClass().getMethod("base");
            Method mSources = node.getClass().getMethod("sources");
            SurfaceRules.RuleSource base = (SurfaceRules.RuleSource) mBase.invoke(node);
            Map<String, SurfaceRules.RuleSource> sources = (Map<String, SurfaceRules.RuleSource>) mSources.invoke(node);

            SurfaceRules.RuleSource newBase = walk(base, stats, depth + 1);
            Map<String, SurfaceRules.RuleSource> newSources = new LinkedHashMap<>();
            if (sources != null) {
                for (Map.Entry<String, SurfaceRules.RuleSource> e : sources.entrySet()) {
                    newSources.put(e.getKey(), walk(e.getValue(), stats, depth + 1));
                }
            }
            // Reconstruct NamespacedSurfaceRuleSource if possible, otherwise flatten into sequence
            try {
                Constructor<?> ctor = node.getClass().getConstructor(SurfaceRules.RuleSource.class, Map.class);
                return (SurfaceRules.RuleSource) ctor.newInstance(newBase, newSources);
            } catch (Throwable ignored) {
                List<SurfaceRules.RuleSource> flat = new ArrayList<>();
                flat.addAll(newSources.values());
                if (newBase != null) flat.add(newBase);
                return SurfaceRules.sequence(flat.toArray(new SurfaceRules.RuleSource[0]));
            }
        }

        // 4. Oh The Biomes We've Gone WeightedRuleSource -> pick highest-weight RuleSource
        if (cls.equals("net.potionstudios.biomeswevegone.world.level.levelgen.surfacerules.WeightedRuleSource")) {
            stats.weighted++;
            Method mList = node.getClass().getMethod("ruleSources");
            SimpleWeightedRandomList<SurfaceRules.RuleSource> list = (SimpleWeightedRandomList<SurfaceRules.RuleSource>) mList.invoke(node);
            SurfaceRules.RuleSource best = pickHeaviest(list);
            return best != null ? walk(best, stats, depth + 1) : node;
        }

        // 5. Oh The Biomes We've Gone BandsRuleSource -> pick highest-weight BlockState
        if (cls.equals("net.potionstudios.biomeswevegone.world.level.levelgen.surfacerules.BandsRuleSource")) {
            stats.bands++;
            Method mList = node.getClass().getMethod("bandStates");
            SimpleWeightedRandomList<BlockState> list = (SimpleWeightedRandomList<BlockState>) mList.invoke(node);
            BlockState best = pickHeaviest(list);
            return best != null ? SurfaceRules.state(best) : node;
        }

        // 6. Vanilla SequenceRuleSource
        if (cls.equals("net.minecraft.world.level.levelgen.SurfaceRules$SequenceRuleSource")) {
            Method mSeq = node.getClass().getDeclaredMethod("sequence");
            mSeq.setAccessible(true);
            List<SurfaceRules.RuleSource> seq = (List<SurfaceRules.RuleSource>) mSeq.invoke(node);
            boolean changed = false;
            List<SurfaceRules.RuleSource> out = new ArrayList<>(seq.size());
            for (SurfaceRules.RuleSource child : seq) {
                SurfaceRules.RuleSource nc = walk(child, stats, depth + 1);
                if (nc != child) changed = true;
                out.add(nc);
            }
            return changed ? SurfaceRules.sequence(out.toArray(new SurfaceRules.RuleSource[0])) : node;
        }

        // 7. Vanilla TestRuleSource (also lower Lithostitched AllOf / AnyOf / BiomeCondition + Not combinations)
        if (cls.equals("net.minecraft.world.level.levelgen.SurfaceRules$TestRuleSource")) {
            Method mCond = node.getClass().getDeclaredMethod("ifTrue");
            Method mThen = node.getClass().getDeclaredMethod("thenRun");
            mCond.setAccessible(true);
            mThen.setAccessible(true);
            SurfaceRules.ConditionSource cond = (SurfaceRules.ConditionSource) mCond.invoke(node);
            SurfaceRules.RuleSource thenRun = (SurfaceRules.RuleSource) mThen.invoke(node);
            SurfaceRules.RuleSource newThen = walk(thenRun, stats, depth + 1);
            SurfaceRules.RuleSource lowered = lowerTest(cond, newThen, stats, depth + 1);
            if (lowered != null) return lowered;
            return newThen != thenRun ? SurfaceRules.ifTrue(cond, newThen) : node;
        }

        return node;
    }

    @SuppressWarnings("unchecked")
    private static SurfaceRules.RuleSource lowerTest(
        SurfaceRules.ConditionSource cond,
        SurfaceRules.RuleSource thenRun,
        Stats stats,
        int depth
    ) throws Throwable {
        if (cond == null || depth > 64) return null;
        String cCls = cond.getClass().getName();

        // lithostitched:all_of -> nested vanilla ifTrue(c0, ifTrue(c1, ... thenRun))
        if (cCls.equals("dev.worldgen.lithostitched.impl.worldgen.surface.condition.AllOfCondition")) {
            stats.allOf++;
            Method mConds = cond.getClass().getMethod("conditions");
            List<SurfaceRules.ConditionSource> list = (List<SurfaceRules.ConditionSource>) mConds.invoke(cond);
            if (list == null || list.isEmpty()) return thenRun;
            SurfaceRules.RuleSource cur = thenRun;
            for (int i = list.size() - 1; i >= 0; i--) {
                SurfaceRules.ConditionSource sub = list.get(i);
                SurfaceRules.RuleSource l = lowerTest(sub, cur, stats, depth + 1);
                cur = l != null ? l : SurfaceRules.ifTrue(sub, cur);
            }
            return cur;
        }

        // lithostitched:any_of -> vanilla sequence(ifTrue(c0, thenRun), ifTrue(c1, thenRun), ...)
        if (cCls.equals("dev.worldgen.lithostitched.impl.worldgen.surface.condition.AnyOfCondition")) {
            stats.anyOf++;
            Method mConds = cond.getClass().getMethod("conditions");
            List<SurfaceRules.ConditionSource> list = (List<SurfaceRules.ConditionSource>) mConds.invoke(cond);
            if (list == null || list.isEmpty()) return SurfaceRules.sequence();
            List<SurfaceRules.RuleSource> branches = new ArrayList<>(list.size());
            for (SurfaceRules.ConditionSource sub : list) {
                SurfaceRules.RuleSource l = lowerTest(sub, thenRun, stats, depth + 1);
                branches.add(l != null ? l : SurfaceRules.ifTrue(sub, thenRun));
            }
            return branches.size() == 1 ? branches.get(0) : SurfaceRules.sequence(branches.toArray(new SurfaceRules.RuleSource[0]));
        }

        // lithostitched:biome -> vanilla SurfaceRules.isBiome(keys...)
        if (cCls.equals("dev.worldgen.lithostitched.impl.worldgen.surface.condition.BiomeCondition")) {
            SurfaceRules.ConditionSource vanilla = convertBiomeCondition(cond, stats);
            if (vanilla != null) return SurfaceRules.ifTrue(vanilla, thenRun);
            return null;
        }

        // vanilla NotConditionSource wrapping AllOf / AnyOf / BiomeCondition (De Morgan's laws)
        if (cCls.equals("net.minecraft.world.level.levelgen.SurfaceRules$NotConditionSource")) {
            Method mTarget = cond.getClass().getDeclaredMethod("target");
            mTarget.setAccessible(true);
            SurfaceRules.ConditionSource inner = (SurfaceRules.ConditionSource) mTarget.invoke(cond);
            if (inner == null) return null;
            String iCls = inner.getClass().getName();
            if (iCls.equals("dev.worldgen.lithostitched.impl.worldgen.surface.condition.AllOfCondition")) {
                // !(A && B) == !A || !B
                stats.allOf++;
                Method mConds = inner.getClass().getMethod("conditions");
                List<SurfaceRules.ConditionSource> list = (List<SurfaceRules.ConditionSource>) mConds.invoke(inner);
                if (list == null || list.isEmpty()) return SurfaceRules.sequence();
                List<SurfaceRules.RuleSource> branches = new ArrayList<>(list.size());
                for (SurfaceRules.ConditionSource sub : list) {
                    SurfaceRules.ConditionSource neg = SurfaceRules.not(sub);
                    SurfaceRules.RuleSource l = lowerTest(neg, thenRun, stats, depth + 1);
                    branches.add(l != null ? l : SurfaceRules.ifTrue(neg, thenRun));
                }
                return branches.size() == 1 ? branches.get(0) : SurfaceRules.sequence(branches.toArray(new SurfaceRules.RuleSource[0]));
            }
            if (iCls.equals("dev.worldgen.lithostitched.impl.worldgen.surface.condition.AnyOfCondition")) {
                // !(A || B) == !A && !B
                stats.anyOf++;
                Method mConds = inner.getClass().getMethod("conditions");
                List<SurfaceRules.ConditionSource> list = (List<SurfaceRules.ConditionSource>) mConds.invoke(inner);
                if (list == null || list.isEmpty()) return thenRun;
                SurfaceRules.RuleSource cur = thenRun;
                for (int i = list.size() - 1; i >= 0; i--) {
                    SurfaceRules.ConditionSource neg = SurfaceRules.not(list.get(i));
                    SurfaceRules.RuleSource l = lowerTest(neg, cur, stats, depth + 1);
                    cur = l != null ? l : SurfaceRules.ifTrue(neg, cur);
                }
                return cur;
            }
            if (iCls.equals("dev.worldgen.lithostitched.impl.worldgen.surface.condition.BiomeCondition")) {
                SurfaceRules.ConditionSource vanilla = convertBiomeCondition(inner, stats);
                if (vanilla != null) return SurfaceRules.ifTrue(SurfaceRules.not(vanilla), thenRun);
            }
        }

        return null;
    }

    @SuppressWarnings("unchecked")
    private static SurfaceRules.ConditionSource convertBiomeCondition(SurfaceRules.ConditionSource cond, Stats stats) throws Throwable {
        Method mBiomes = cond.getClass().getMethod("biomes");
        HolderSet<Biome> hs = (HolderSet<Biome>) mBiomes.invoke(cond);
        if (hs == null) return null;
        List<ResourceKey<Biome>> keys = new ArrayList<>();
        for (Holder<Biome> h : hs) {
            if (h != null) {
                h.unwrapKey().ifPresent(keys::add);
            }
        }
        if (keys.isEmpty()) return null;
        stats.biomeCond++;
        return SurfaceRules.isBiome(keys.toArray(new ResourceKey[0]));
    }

    private static <T> T pickHeaviest(SimpleWeightedRandomList<T> list) {
        if (list == null) return null;
        T best = null;
        int bestW = -1;
        for (WeightedEntry.Wrapper<T> w : list.unwrap()) {
            int weight = w.getWeight().asInt();
            if (weight > bestW) {
                bestW = weight;
                best = w.data();
            }
        }
        return best;
    }
}
