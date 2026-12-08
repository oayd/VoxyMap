package com.voxymap;

import dev.vox.lss.api.VoxelColumnConsumer;
import dev.vox.lss.api.VoxelColumnData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class VoxyXaeroBridge {
    public static final int MAX_SPANS_PER_COL = 6;
    private static final int MAX_BACKLOG = 4096;

    private static volatile boolean lookupDone = false;
    private static volatile Method mapConsumerMethod;
    private static volatile Method clientTickMethod;
    private static volatile Method renderFrameMethod;
    private static volatile Method diagLineMethod;
    private static volatile boolean sessionUnlocked = false;
    private static final AtomicBoolean loggedFirst = new AtomicBoolean(false);
    private static final AtomicLong lastWarnMs = new AtomicLong(0L);
    private static final AtomicLong liveSubmitted = new AtomicLong(0L);
    private static final AtomicLong cacheSubmitted = new AtomicLong(0L);

    private VoxyXaeroBridge() {}

    public static final class ChunkBuffer {
        public final int[] colLocalX = new int[256];
        public final int[] colLocalZ = new int[256];
        public final int[] colStride = new int[256];
        public final int[] colSpanCount = new int[256];
        public final int[] spanBottom = new int[256 * MAX_SPANS_PER_COL];
        public final int[] spanTop = new int[256 * MAX_SPANS_PER_COL];
        public final BlockState[] spanState = new BlockState[256 * MAX_SPANS_PER_COL];
        @SuppressWarnings("unchecked")
        public final Holder<Biome>[] spanBiome = new Holder[256 * MAX_SPANS_PER_COL];
        public final int[] spanLight = new int[256 * MAX_SPANS_PER_COL];
        public int colCount = 0;

        public void reset() {
            if (colCount > 0) {
                int used = colCount * MAX_SPANS_PER_COL;
                Arrays.fill(spanState, 0, used, null);
                Arrays.fill(spanBiome, 0, used, null);
                colCount = 0;
            }
        }
    }

    private static void ensureReflection() {
        if (lookupDone) return;
        synchronized (VoxyXaeroBridge.class) {
            if (lookupDone) return;
            try {
                Class<?> compat = Class.forName("dev.vox.lss.compat.XaeroMapCompat");
                Method mConsumer = compat.getDeclaredMethod("mapConsumer");
                mConsumer.setAccessible(true);
                mapConsumerMethod = mConsumer;

                Method mTick = compat.getDeclaredMethod("clientTick");
                mTick.setAccessible(true);
                clientTickMethod = mTick;

                Method mFrame = compat.getDeclaredMethod("renderFrame");
                mFrame.setAccessible(true);
                renderFrameMethod = mFrame;

                Method mDiag = compat.getDeclaredMethod("diagLine");
                mDiag.setAccessible(true);
                diagLineMethod = mDiag;
            } catch (Throwable t) {
                VoxyMapMod.LOGGER.warn("[VoxyMap] Could not bind LSS XaeroMapCompat: {}", t.toString());
            } finally {
                lookupDone = true;
            }
        }
    }

    private static void ensureSessionUnlocked() {
        if (sessionUnlocked) return;
        synchronized (VoxyXaeroBridge.class) {
            if (sessionUnlocked) return;
            try {
                Class<?> cSession = Class.forName("dev.vox.lss.compat.XaeroSession");
                java.lang.reflect.Field fInst = cSession.getDeclaredField("instance");
                fInst.setAccessible(true);
                Object inst = fInst.get(null);
                if (inst == null) return;

                String[] allowFields = {"sessionActive", "serverAllowsWrites", "connected", "acquisitionActive"};
                for (String name : allowFields) {
                    java.lang.reflect.Field f = cSession.getDeclaredField(name);
                    f.setAccessible(true);
                    java.util.function.BooleanSupplier orig = (java.util.function.BooleanSupplier) f.get(inst);
                    java.util.function.BooleanSupplier wrapped = () ->
                        (orig != null && orig.getAsBoolean()) || (Minecraft.getInstance() != null && Minecraft.getInstance().level != null);
                    f.set(inst, wrapped);
                }

                java.lang.reflect.Field fSp = cSession.getDeclaredField("singleplayer");
                fSp.setAccessible(true);
                fSp.set(inst, (java.util.function.BooleanSupplier) () -> false);

                // Option 1: Raise LSS XaeroSession runtime budgets & caps for faster backfill draining
                trySetField(cSession, inst, "pumpNanosBudget", 8_000_000L);
                trySetField(cSession, inst, "updateNanosBudget", 8_000_000L);
                trySetField(cSession, inst, "updateBorrowNanos", 8_000_000L);
                trySetField(cSession, inst, "pendingUpdatesSoftCap", 2048);
                trySetField(cSession, inst, "pendingUpdatesHardCap", 8192);
                trySetField(cSession, inst, "frameMaxRebuilds", 64);
                trySetField(cSession, inst, "updateIdlePumps", 4);
                trySetField(cSession, inst, "deferCap", 600);

                sessionUnlocked = true;
                VoxyMapMod.LOGGER.info("[VoxyMap] Unlocked LSS XaeroSession for singleplayer LOD map writes!");
            } catch (Throwable t) {
                VoxyMapMod.LOGGER.warn("[VoxyMap] Could not unlock XaeroSession: {}", t.toString());
                sessionUnlocked = true;
            }
        }
    }

    private static void trySetField(Class<?> cls, Object inst, String name, Object val) {
        try {
            java.lang.reflect.Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            f.set(inst, val);
        } catch (Throwable ignored) {}
    }

    public static VoxelColumnConsumer getConsumer() {
        ensureReflection();
        ensureSessionUnlocked();
        Method m = mapConsumerMethod;
        if (m == null) return null;
        try {
            return (VoxelColumnConsumer) m.invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void recordCacheSubmit() {
        cacheSubmitted.incrementAndGet();
    }

    public static String statusString() {
        VoxelColumnConsumer c = getConsumer();
        int backlog = c != null ? c.pendingIngestBacklog() : -1;
        String diag = "";
        try {
            if (diagLineMethod != null) {
                Object d = diagLineMethod.invoke(null);
                if (d != null) diag = " | " + d;
            }
        } catch (Throwable ignored) {}
        return "[VoxyMap] Live: " + liveSubmitted.get()
            + " | Cached: " + cacheSubmitted.get()
            + " | Queue: " + backlog
            + " | Running: " + VoxyCacheBackfill.isRunning()
            + " (threads=" + BridgeConfig.get().backfillThreads + ")"
            + diag;
    }

    public static void tickPump() {
        VoxyCacheBackfill.tickAutoStart();
        if (liveSubmitted.get() == 0L && cacheSubmitted.get() == 0L) return;
        VoxelColumnConsumer consumer = getConsumer();
        if (consumer == null) return;
        try {
            boolean fastDrain = VoxyCacheBackfill.isRunning() || consumer.pendingIngestBacklog() > 128;
            if (!fastDrain) {
                if (clientTickMethod != null) {
                    clientTickMethod.invoke(null);
                }
                return;
            }
            long deadlineNs = System.nanoTime() + 14_000_000L;
            for (int i = 0; i < 24; i++) {
                int before = consumer.pendingIngestBacklog();
                if (clientTickMethod != null) {
                    clientTickMethod.invoke(null);
                }
                int after = consumer.pendingIngestBacklog();
                if (after <= 0 || after >= before || System.nanoTime() >= deadlineNs) {
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static void renderFramePump() {
        if (liveSubmitted.get() == 0L && cacheSubmitted.get() == 0L) return;
        try {
            if (renderFrameMethod != null) {
                renderFrameMethod.invoke(null);
            }
            if (clientTickMethod == null) return;
            VoxelColumnConsumer consumer = getConsumer();
            if (consumer == null) return;
            if (!VoxyCacheBackfill.isRunning() && consumer.pendingIngestBacklog() <= 128) return;
            Minecraft mc = Minecraft.getInstance();
            boolean mapOpen = mc != null && mc.screen != null && mc.screen.getClass().getName().startsWith("xaero.map.");
            long budgetNs = mapOpen ? 12_000_000L : 6_000_000L;
            int maxIters = mapOpen ? 32 : 16;
            long deadlineNs = System.nanoTime() + budgetNs;
            for (int i = 0; i < maxIters; i++) {
                int before = consumer.pendingIngestBacklog();
                if (before <= 0) break;
                clientTickMethod.invoke(null);
                int after = consumer.pendingIngestBacklog();
                if (after <= 0 || after >= before || System.nanoTime() >= deadlineNs) {
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    public static void submitChunk(int chunkX, int chunkZ, int minY, ChunkBuffer buf) {
        if (buf.colCount == 0 || !BridgeConfig.get().liveForwardEnabled) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return;
            ClientLevel level = mc.level;
            if (level == null) return;

            VoxelColumnConsumer consumer = getConsumer();
            if (consumer == null) return;

            if (consumer.pendingIngestBacklog() > BridgeConfig.get().liveQueueLimit) {
                return;
            }

            int levelMinY = level.getMinBuildHeight();
            int levelMaxY = level.getMaxBuildHeight();
            int minSecY = levelMinY >> 4;
            int maxSecY = (levelMaxY - 1) >> 4;

            int lowSec = Integer.MAX_VALUE;
            int highSec = Integer.MIN_VALUE;
            for (int c = 0; c < buf.colCount; c++) {
                int sc = buf.colSpanCount[c];
                int base = c * MAX_SPANS_PER_COL;
                for (int i = 0; i < sc; i++) {
                    int b = Math.max(levelMinY, buf.spanBottom[base + i]);
                    int t = Math.min(levelMaxY, buf.spanTop[base + i]);
                    if (t <= b) continue;
                    int sLo = b >> 4;
                    int sHi = (t - 1) >> 4;
                    if (sLo < lowSec) lowSec = sLo;
                    if (sHi > highSec) highSec = sHi;
                }
            }
            if (lowSec > highSec) return;
            lowSec = Math.max(minSecY, lowSec);
            highSec = Math.min(maxSecY, highSec);

            int secCount = highSec - lowSec + 1;
            if (secCount <= 0 || secCount > 32) return;

            Registry<Biome> biomeRegistry = level.registryAccess().registryOrThrow(Registries.BIOME);
            LevelChunkSection[] sections = new LevelChunkSection[secCount];
            DataLayer[] skyLayers = new DataLayer[secCount];
            DataLayer[] blockLayers = new DataLayer[secCount];

            for (int c = 0; c < buf.colCount; c++) {
                int sc = buf.colSpanCount[c];
                if (sc <= 0) continue;
                int lx0 = buf.colLocalX[c];
                int lz0 = buf.colLocalZ[c];
                int stride = buf.colStride[c];
                int lxEnd = Math.min(16, lx0 + stride);
                int lzEnd = Math.min(16, lz0 + stride);
                int base = c * MAX_SPANS_PER_COL;

                for (int i = 0; i < sc; i++) {
                    BlockState state = buf.spanState[base + i];
                    if (state == null || state.isAir()) continue;
                    Holder<Biome> biome = buf.spanBiome[base + i];
                    int packedLight = buf.spanLight[base + i];
                    int blockLight = (packedLight >> 4) & 0xF;
                    int skyLight = packedLight & 0xF;

                    int b = Math.max(levelMinY, buf.spanBottom[base + i]);
                    int t = Math.min(levelMaxY, buf.spanTop[base + i]);
                    if (t <= b) continue;

                    for (int y = b; y < t; y++) {
                        int secIdx = (y >> 4) - lowSec;
                        if (secIdx < 0 || secIdx >= secCount) continue;
                        LevelChunkSection sec = sections[secIdx];
                        if (sec == null) {
                            sec = new LevelChunkSection(biomeRegistry);
                            sections[secIdx] = sec;
                            skyLayers[secIdx] = new DataLayer(15);
                            blockLayers[secIdx] = new DataLayer(0);
                        }
                        int ly = y & 15;
                        DataLayer skyLayer = skyLayers[secIdx];
                        DataLayer blkLayer = blockLayers[secIdx];
                        PalettedContainer<Holder<Biome>> biomes =
                            (biome != null && sec.getBiomes() instanceof PalettedContainer<?>)
                                ? (PalettedContainer<Holder<Biome>>) sec.getBiomes()
                                : null;

                        for (int lz = lz0; lz < lzEnd; lz++) {
                            for (int lx = lx0; lx < lxEnd; lx++) {
                                sec.setBlockState(lx, ly, lz, state, false);
                                skyLayer.set(lx, ly, lz, (i == 0 && y == t - 1) ? 15 : Math.max(skyLight, 12));
                                if (blockLight > 0) {
                                    blkLayer.set(lx, ly, lz, blockLight);
                                }
                                if (biomes != null && ((lx & 3) == 0 || lx == lx0) && ((lz & 3) == 0 || lz == lz0) && ((ly & 3) == 0 || y == b)) {
                                    biomes.set(lx >> 2, ly >> 2, lz >> 2, biome);
                                }
                            }
                        }
                    }
                }
            }

            int nonNull = 0;
            for (int i = 0; i < secCount; i++) {
                if (sections[i] != null) nonNull++;
            }
            if (nonNull == 0) return;

            VoxelColumnData.SectionData[] out = new VoxelColumnData.SectionData[nonNull];
            int idx = 0;
            for (int i = 0; i < secCount; i++) {
                if (sections[i] != null) {
                    out[idx++] = new VoxelColumnData.SectionData(
                        lowSec + i,
                        sections[i],
                        blockLayers[i],
                        skyLayers[i]
                    );
                }
            }

            VoxelColumnData data = new VoxelColumnData(out, System.currentTimeMillis());
            consumer.onVoxelColumnReceived(level, level.dimension(), chunkX, chunkZ, data);
            liveSubmitted.incrementAndGet();
            int minStride = 16;
            for (int c = 0; c < buf.colCount; c++) {
                int st = buf.colStride[c];
                if (st > 0 && st < minStride) minStride = st;
            }
            int liveLod = 0;
            while ((1 << liveLod) < minStride && liveLod < 4) liveLod++;
            FilledChunkTracker.markSentLive(mc, level.dimension(), chunkX, chunkZ, liveLod);
            if (loggedFirst.compareAndSet(false, true)) {
                VoxyMapMod.LOGGER.info(
                    "[VoxyMap] Active! First live Voxy SeedGen chunk ({}, {}) forwarded to Xaero's World Map ({} sections)",
                    chunkX, chunkZ, nonNull
                );
            }
        } catch (Throwable t) {
            long now = System.currentTimeMillis();
            long prev = lastWarnMs.get();
            if (now - prev > 10000L && lastWarnMs.compareAndSet(prev, now)) {
                VoxyMapMod.LOGGER.warn("[VoxyMap] Error forwarding chunk ({}, {}): {}", chunkX, chunkZ, t.toString());
            }
        }
    }
}
