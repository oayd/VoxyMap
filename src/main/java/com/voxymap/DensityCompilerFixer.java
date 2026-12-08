package com.voxymap;

import net.minecraft.world.level.levelgen.DensityFunction;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DensityCompilerFixer {
    public static final class Pair {
        public final DensityFunction orig;
        public final DensityFunction rebuilt;

        public Pair(DensityFunction orig, DensityFunction rebuilt) {
            this.orig = orig;
            this.rebuilt = rebuilt;
        }
    }

    private static final Set<String> SKIP_COMPILED_CLASSES = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<List<Pair>> TRACE = new ThreadLocal<>();
    private static final ThreadLocal<Integer> RETRY_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final Pattern MISMATCH_AT = Pattern.compile("at\\s+(-?\\d+),\\s*(-?\\d+),\\s*(-?\\d+)");

    private DensityCompilerFixer() {}

    public static void beginCheck() {
        TRACE.set(new ArrayList<>(256));
    }

    public static void endCheck() {
        TRACE.remove();
    }

    public static int getRetryDepth() {
        return RETRY_DEPTH.get();
    }

    public static void setRetryDepth(int d) {
        RETRY_DEPTH.set(d);
    }

    public static boolean shouldSkip(DensityFunction rebuilt) {
        if (rebuilt == null || SKIP_COMPILED_CLASSES.isEmpty()) return false;
        return SKIP_COMPILED_CLASSES.contains(rebuilt.getClass().getName());
    }

    public static void recordPair(DensityFunction orig, DensityFunction rebuilt) {
        List<Pair> list = TRACE.get();
        if (list != null && orig != null && rebuilt != null && orig != rebuilt) {
            list.add(new Pair(orig, rebuilt));
        }
    }

    public static boolean diagnoseAndSkipFromMismatch(String mismatch) {
        if (mismatch == null) return false;
        List<Pair> list = TRACE.get();
        if (list == null || list.isEmpty()) return false;

        Matcher m = MISMATCH_AT.matcher(mismatch);
        if (!m.find()) return false;
        int x = Integer.parseInt(m.group(1));
        int y = Integer.parseInt(m.group(2));
        int z = Integer.parseInt(m.group(3));

        DensityFunction.SinglePointContext ctx = new DensityFunction.SinglePointContext(x, y, z);
        // Post-order scan: first node whose compiled output disagrees with original is the root-cause leaf
        for (Pair p : list) {
            try {
                double a = p.orig.compute(ctx);
                double b = p.rebuilt.compute(ctx);
                if (Double.isNaN(a) != Double.isNaN(b) || Math.abs(a - b) > 1.0e-6) {
                    String origCls = p.orig.getClass().getName();
                    String compCls = p.rebuilt.getClass().getName();
                    boolean added = SKIP_COMPILED_CLASSES.add(compCls);
                    VoxyMapMod.LOGGER.info(
                        "[VoxyMap] DensityCompiler pinpoint at ({}, {}, {}): {} ({}) != {} ({}) -> bypassing {} for exact compiled terrain",
                        x, y, z, origCls, a, compCls, b, compCls
                    );
                    return added;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }
}
