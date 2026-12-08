package com.voxymap;

import dev.vox.lss.api.VoxelColumnConsumer;
import dev.vox.lss.api.VoxelColumnData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class VoxyCacheBackfill {
    private static volatile Object capturedEngine;
    private static volatile boolean autoTriggeredForWorld = false;
    private static volatile int settleTicks = 0;
    private static final AtomicBoolean running = new AtomicBoolean(false);
    private static volatile boolean cancelRequested = false;
    private static final java.util.concurrent.atomic.AtomicInteger progressDoneGroups = new java.util.concurrent.atomic.AtomicInteger(0);
    private static final java.util.concurrent.atomic.AtomicInteger progressSentChunks = new java.util.concurrent.atomic.AtomicInteger(0);
    private static volatile int progressTotalGroups = 0;
    private static volatile long progressStartMs = 0L;
    private static volatile long progressFinishMs = 0L;
    private static volatile boolean progressWasCancelled = false;

    private static volatile boolean voxyReflectionDone = false;
    private static Method mAcquireIfExists;
    private static Method mGetMapper;
    private static Method mIsLive;
    private static Method mRawData;
    private static Method mRelease;
    private static Method mGetIndex;
    private static Method mIsAir;
    private static Method mGetBlockId;
    private static Method mGetBiomeId;
    private static Method mGetLightId;
    private static Method mGetBlockState;
    private static Method mGetBiomeEntries;
    private static Field fBiomeId;
    private static Field fBiomeName;
    private static Method mVoxyGetInstance;
    private static Field fActiveWorlds;

    private VoxyCacheBackfill() {}

    public static boolean isRunning() {
        return running.get();
    }

    public static int getProgressDoneGroups() {
        return progressDoneGroups.get();
    }

    public static int getProgressTotalGroups() {
        return progressTotalGroups;
    }

    public static int getProgressSentChunks() {
        return progressSentChunks.get();
    }

    public static long getProgressStartMs() {
        return progressStartMs;
    }

    public static long getProgressFinishMs() {
        return progressFinishMs;
    }

    public static boolean wasProgressCancelled() {
        return progressWasCancelled;
    }

    public static void captureEngine(Object engine) {
        if (engine != null) {
            capturedEngine = engine;
        }
    }

    public static void onWorldUnload() {
        cancelRequested = true;
        capturedEngine = null;
        autoTriggeredForWorld = false;
        settleTicks = 0;
        FilledChunkTracker.onWorldUnload();
    }

    public static boolean stopBackfill() {
        if (!running.get()) return false;
        cancelRequested = true;
        return true;
    }

    public static void tickAutoStart() {
        if (autoTriggeredForWorld || running.get()) return;
        BridgeConfig cfg = BridgeConfig.get();
        if (!cfg.autoBackfillOnJoin) {
            autoTriggeredForWorld = true;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) return;
        if (settleTicks < 80) {
            settleTicks++;
            return;
        }
        Object eng = resolveEngine();
        if (eng == null) return;
        autoTriggeredForWorld = true;
        startBackfill(cfg.autoBackfillRadiusChunks, false);
    }

    private static void ensureVoxyReflection() {
        if (voxyReflectionDone) return;
        synchronized (VoxyCacheBackfill.class) {
            if (voxyReflectionDone) return;
            try {
                Class<?> cEngine = Class.forName("me.cortex.voxy.common.world.WorldEngine");
                mAcquireIfExists = cEngine.getMethod("acquireIfExists", int.class, int.class, int.class, int.class);
                mGetMapper = cEngine.getMethod("getMapper");
                mIsLive = cEngine.getMethod("isLive");

                Class<?> cSection = Class.forName("me.cortex.voxy.common.world.WorldSection");
                mRawData = cSection.getMethod("_unsafeGetRawDataArray");
                mRelease = cSection.getMethod("release");
                mGetIndex = cSection.getDeclaredMethod("getIndex", int.class, int.class, int.class);
                mGetIndex.setAccessible(true);

                Class<?> cMapper = Class.forName("me.cortex.voxy.common.world.other.Mapper");
                mIsAir = cMapper.getMethod("isAir", long.class);
                mGetBlockId = cMapper.getMethod("getBlockId", long.class);
                mGetBiomeId = cMapper.getMethod("getBiomeId", long.class);
                mGetLightId = cMapper.getMethod("getLightId", long.class);
                mGetBlockState = cMapper.getMethod("getBlockStateFromBlockId", int.class);
                mGetBiomeEntries = cMapper.getMethod("getBiomeEntries");

                Class<?> cBiomeEntry = Class.forName("me.cortex.voxy.common.world.other.Mapper$BiomeEntry");
                fBiomeId = cBiomeEntry.getField("id");
                fBiomeName = cBiomeEntry.getField("biome");

                Class<?> cCommon = Class.forName("me.cortex.voxy.commonImpl.VoxyCommon");
                mVoxyGetInstance = cCommon.getMethod("getInstance");
                Class<?> cInst = Class.forName("me.cortex.voxy.commonImpl.VoxyInstance");
                fActiveWorlds = cInst.getDeclaredField("activeWorlds");
                fActiveWorlds.setAccessible(true);
            } catch (Throwable t) {
                VoxyMapMod.LOGGER.warn("[VoxyMap] Could not bind Voxy cache APIs: {}", t.toString());
            } finally {
                voxyReflectionDone = true;
            }
        }
    }

    private static Object resolveEngine() {
        ensureVoxyReflection();
        Object eng = capturedEngine;
        if (eng != null) {
            try {
                if ((Boolean) mIsLive.invoke(eng)) return eng;
            } catch (Throwable ignored) {}
        }
        try {
            if (mVoxyGetInstance != null && fActiveWorlds != null) {
                Object inst = mVoxyGetInstance.invoke(null);
                if (inst != null) {
                    @SuppressWarnings("unchecked")
                    Map<?, ?> worlds = (Map<?, ?>) fActiveWorlds.get(inst);
                    if (worlds != null && !worlds.isEmpty()) {
                        for (Object w : worlds.values()) {
                            if (w != null && (Boolean) mIsLive.invoke(w)) {
                                capturedEngine = w;
                                return w;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static int startBackfill(int radiusChunks, boolean announceChat) {
        return startBackfill(radiusChunks, announceChat, false);
    }

    public static int startBackfill(int radiusChunks, boolean announceChat, boolean force) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) return -1;
        Object engine = resolveEngine();
        if (engine == null) return -1;
        VoxelColumnConsumer consumer = VoxyXaeroBridge.getConsumer();
        if (consumer == null) return -1;
        if (!running.compareAndSet(false, true)) return -1;

        cancelRequested = false;
        final ClientLevel level = mc.level;
        final ResourceKey<Level> dim = level.dimension();
        final int centerChunkX = mc.player.chunkPosition().x;
        final int centerChunkZ = mc.player.chunkPosition().z;
        final BridgeConfig cfg = BridgeConfig.get();

        Thread t = new Thread(() -> runBackfill(engine, level, dim, consumer, centerChunkX, centerChunkZ, radiusChunks, announceChat, force, cfg), "VoxyMap-Backfill");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        t.start();
        return 1;
    }

    @SuppressWarnings("unchecked")
    private static void runBackfill(
        Object engine,
        ClientLevel level,
        ResourceKey<Level> dim,
        VoxelColumnConsumer consumer,
        int centerChunkX,
        int centerChunkZ,
        int radiusChunks,
        boolean announceChat,
        boolean force,
        BridgeConfig cfg
    ) {
        final java.util.concurrent.atomic.AtomicInteger sentChunks = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicInteger coarseSent = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicInteger skippedChunks = new java.util.concurrent.atomic.AtomicInteger(0);
        final boolean skipFilled = cfg.skipAlreadyFilled && !force;
        final java.util.concurrent.ConcurrentHashMap<Long, Byte> stagedMarks = new java.util.concurrent.ConcurrentHashMap<>();
        try {
            FilledChunkTracker.ensureLoaded(Minecraft.getInstance(), dim);
            final XaeroMapProbe.Snapshot xaeroProbe = skipFilled ? XaeroMapProbe.capture() : null;
            final Object mapper = mGetMapper.invoke(engine);
            final Registry<Biome> biomeRegistry = level.registryAccess().registryOrThrow(Registries.BIOME);
            final Map<Integer, Holder<Biome>> sharedBiomes = new HashMap<>();
            Object[] entries = (Object[]) mGetBiomeEntries.invoke(mapper);
            if (entries != null) {
                for (Object e : entries) {
                    if (e == null) continue;
                    int bid = fBiomeId.getInt(e);
                    String bname = (String) fBiomeName.get(e);
                    if (bname != null) {
                        ResourceLocation rl = ResourceLocation.tryParse(bname);
                        if (rl != null) {
                            biomeRegistry.getHolder(ResourceKey.create(Registries.BIOME, rl))
                                .ifPresent(h -> sharedBiomes.put(bid, h));
                        }
                    }
                }
            }
            final Map<Integer, Holder<Biome>> biomeCache = java.util.Collections.unmodifiableMap(sharedBiomes);

            final int minY = level.getMinBuildHeight();
            final int maxY = level.getMaxBuildHeight();
            final int minWy = minY >> 5;
            final int maxWy = (maxY - 1) >> 5;

            final int centerWx = centerChunkX >> 1;
            final int centerWz = centerChunkZ >> 1;
            final int rW = Math.max(1, (radiusChunks + 1) >> 1);
            final int numThreads = Math.max(1, Math.min(16, cfg.backfillThreads));
            final int maxCoarse = Math.max(0, Math.min(4, cfg.maxCoarseLodLevel));
            final int queueLimit = Math.max(64, cfg.backfillQueueLimit);

            // Build region-by-region spiral list of (wx0, wz0) 2x2 chunk groups aligned to Xaero's 32x32-chunk regions
            // so workers finish 1-2 Xaero regions at a time instead of thrashing Xaero's 64 open-region window.
            int side = 2 * rW + 1;
            final int[] workWx = new int[side * side];
            final int[] workWz = new int[side * side];
            int minWx = centerWx - rW;
            int maxWx = centerWx + rW;
            int minWz = centerWz - rW;
            int maxWz = centerWz + rW;
            int centerRegX = centerWx >> 4;
            int centerRegZ = centerWz >> 4;
            int minRegX = minWx >> 4;
            int maxRegX = maxWx >> 4;
            int minRegZ = minWz >> 4;
            int maxRegZ = maxWz >> 4;
            int maxRegRing = Math.max(
                Math.max(centerRegX - minRegX, maxRegX - centerRegX),
                Math.max(centerRegZ - minRegZ, maxRegZ - centerRegZ)
            );
            int wi = 0;
            for (int regRing = 0; regRing <= maxRegRing; regRing++) {
                for (int drz = -regRing; drz <= regRing; drz++) {
                    for (int drx = -regRing; drx <= regRing; drx++) {
                        if (Math.max(Math.abs(drx), Math.abs(drz)) != regRing) continue;
                        int rx = centerRegX + drx;
                        int rz = centerRegZ + drz;
                        if (rx < minRegX || rx > maxRegX || rz < minRegZ || rz > maxRegZ) continue;
                        int gx0 = Math.max(minWx, rx << 4);
                        int gx1 = Math.min(maxWx, (rx << 4) + 15);
                        int gz0 = Math.max(minWz, rz << 4);
                        int gz1 = Math.min(maxWz, (rz << 4) + 15);

                        // Whole-region already-mapped fast-skip (in-memory only, instant startup)
                        if (skipFilled && (xaeroProbe == null || !xaeroProbe.isRegionKnownBlankOrLive(rx, rz))) {
                            boolean allMapped = true;
                            int regMaxLod = (regRing >= 2) ? maxCoarse : 0;
                            outerReg:
                            for (int wz = gz0; wz <= gz1; wz++) {
                                int bz = wz << 1;
                                for (int wx = gx0; wx <= gx1; wx++) {
                                    int bx = wx << 1;
                                    if (FilledChunkTracker.getBestLodLevel(bx, bz) > regMaxLod
                                        || FilledChunkTracker.getBestLodLevel(bx + 1, bz) > regMaxLod
                                        || FilledChunkTracker.getBestLodLevel(bx, bz + 1) > regMaxLod
                                        || FilledChunkTracker.getBestLodLevel(bx + 1, bz + 1) > regMaxLod) {
                                        allMapped = false;
                                        break outerReg;
                                    }
                                }
                            }
                            if (allMapped) {
                                skippedChunks.addAndGet((gx1 - gx0 + 1) * (gz1 - gz0 + 1) * 4);
                                continue;
                            }
                        }

                        for (int wz = gz0; wz <= gz1; wz++) {
                            for (int wx = gx0; wx <= gx1; wx++) {
                                workWx[wi] = wx;
                                workWz[wi] = wz;
                                wi++;
                            }
                        }
                    }
                }
            }
            final int totalWork = wi;
            progressDoneGroups.set(0);
            progressSentChunks.set(0);
            progressTotalGroups = totalWork;
            progressStartMs = System.currentTimeMillis();
            progressFinishMs = 0L;
            progressWasCancelled = false;
            final java.util.concurrent.atomic.AtomicInteger nextIdx = new java.util.concurrent.atomic.AtomicInteger(0);

            Runnable worker = () -> {
                Map<Integer, BlockState> blockCache = new HashMap<>();
                int[] cachedWx = new int[5];
                int[] cachedWz = new int[5];
                java.util.Arrays.fill(cachedWx, Integer.MIN_VALUE);
                java.util.Arrays.fill(cachedWz, Integer.MIN_VALUE);
                List<Object>[] cachedSecs = new List[5];
                List<Integer>[] cachedWys = new List[5];

                try {
                    while (!cancelRequested) {
                        int idx = nextIdx.getAndIncrement();
                        if (idx >= totalWork) break;
                        if (!(Boolean) mIsLive.invoke(engine)) return;
                        Minecraft mc = Minecraft.getInstance();
                        if (mc == null || mc.level != level) return;

                        int bl = consumer.pendingIngestBacklog();
                        if (bl < 0) {
                            // -1 = XaeroSession noSignal() (halted/dead/not accepting writes); wait briefly then abort
                            long haltEnd = System.currentTimeMillis() + 3000L;
                            while (!cancelRequested && (bl = consumer.pendingIngestBacklog()) < 0 && System.currentTimeMillis() < haltEnd) {
                                Thread.sleep(50L);
                            }
                            if (bl < 0) {
                                cancelRequested = true;
                                return;
                            }
                        }
                        while (!cancelRequested && (bl = consumer.pendingIngestBacklog()) > queueLimit) {
                            Thread.sleep(5L);
                        }
                        if (cancelRequested || bl < 0) return;

                        int wx0 = workWx[idx];
                        int wz0 = workWz[idx];
                        int baseCx = wx0 << 1;
                        int baseCz = wz0 << 1;
                        int distChunks = Math.max(Math.abs(baseCx - centerChunkX), Math.abs(baseCz - centerChunkZ));

                        int b00 = (skipFilled && (xaeroProbe == null || !xaeroProbe.isKnownBlank(baseCx, baseCz))) ? FilledChunkTracker.getBestLodLevel(baseCx, baseCz) : 127;
                        int b10 = (skipFilled && (xaeroProbe == null || !xaeroProbe.isKnownBlank(baseCx + 1, baseCz))) ? FilledChunkTracker.getBestLodLevel(baseCx + 1, baseCz) : 127;
                        int b01 = (skipFilled && (xaeroProbe == null || !xaeroProbe.isKnownBlank(baseCx, baseCz + 1))) ? FilledChunkTracker.getBestLodLevel(baseCx, baseCz + 1) : 127;
                        int b11 = (skipFilled && (xaeroProbe == null || !xaeroProbe.isKnownBlank(baseCx + 1, baseCz + 1))) ? FilledChunkTracker.getBestLodLevel(baseCx + 1, baseCz + 1) : 127;
                        int maxBest = Math.max(Math.max(b00, b10), Math.max(b01, b11));

                        // Fast path: skip immediately if already at full detail (LOD 0), OR if beyond Voxy's
                        // high-detail radius (48 chunks) and already mapped at any allowed LOD level.
                        if (skipFilled && (maxBest <= 0 || (distChunks > 48 && maxBest <= maxCoarse))) {
                            skippedChunks.addAndGet(4);
                            progressDoneGroups.incrementAndGet();
                            continue;
                        }

                        // Top-down octree pruning beyond 32 chunks: if a coarse parent (4 -> 3 -> 2 -> 1)
                        // doesn't exist in Voxy, no finer child exists inside it either. Avoids thousands of
                        // wasted RocksDB misses in empty or coarse-only distant regions.
                        int finestToUse = 0; // 0 means try level 0; 1..4 means use cached coarse level directly; -1 means empty
                        if (distChunks > 32) {
                            for (int lvl = 4; lvl >= 1; lvl--) {
                                int cwx = baseCx >> (1 + lvl);
                                int cwz = baseCz >> (1 + lvl);
                                if (cachedWx[lvl] != cwx || cachedWz[lvl] != cwz) {
                                    if (cachedSecs[lvl] != null) {
                                        for (Object ws : cachedSecs[lvl]) {
                                            try { mRelease.invoke(ws); } catch (Throwable ignored) {}
                                        }
                                    }
                                    List<Object> cAcq = new ArrayList<>(4);
                                    List<Integer> cWys = new ArrayList<>(4);
                                    int cMinWy = minY >> (5 + lvl);
                                    int cMaxWy = (maxY - 1) >> (5 + lvl);
                                    for (int wy = cMaxWy; wy >= cMinWy; wy--) {
                                        Object ws = mAcquireIfExists.invoke(engine, lvl, cwx, wy, cwz);
                                        if (ws != null) {
                                            cAcq.add(ws);
                                            cWys.add(wy);
                                        }
                                    }
                                    cachedWx[lvl] = cwx;
                                    cachedWz[lvl] = cwz;
                                    cachedSecs[lvl] = cAcq;
                                    cachedWys[lvl] = cWys;
                                }
                                if (cachedSecs[lvl] == null || cachedSecs[lvl].isEmpty()) {
                                    finestToUse = (lvl == 4) ? -1 : (lvl + 1);
                                    break;
                                }
                            }
                            if (finestToUse < 0) {
                                progressDoneGroups.incrementAndGet();
                                continue;
                            }
                        }

                        boolean[] chunkDone = new boolean[4];
                        int[] bestArr = { b00, b10, b01, b11 };
                        int remainingInGroup = 4;

                        if (finestToUse == 0) {
                            List<Object> acquired = new ArrayList<>(4);
                            List<Integer> acquiredWy = new ArrayList<>(4);
                            try {
                                for (int wy = maxWy; wy >= minWy; wy--) {
                                    Object ws = mAcquireIfExists.invoke(engine, 0, wx0, wy, wz0);
                                    if (ws != null) {
                                        acquired.add(ws);
                                        acquiredWy.add(wy);
                                    }
                                }
                                if (!acquired.isEmpty()) {
                                    for (int qz = 0; qz < 2; qz++) {
                                        for (int qx = 0; qx < 2; qx++) {
                                            int q = (qz << 1) | qx;
                                            if (skipFilled && bestArr[q] <= 0) {
                                                chunkDone[q] = true;
                                                remainingInGroup--;
                                                skippedChunks.incrementAndGet();
                                                continue;
                                            }
                                            int cx = baseCx + qx;
                                            int cz = baseCz + qz;
                                            if (extractChunkFromSections(
                                                level, dim, consumer, biomeRegistry, mapper,
                                                blockCache, biomeCache, acquired, acquiredWy,
                                                0, qx << 4, qz << 4, cx, cz
                                            )) {
                                                stagedMarks.put((((long) cx) << 32) | (cz & 0xFFFFFFFFL), (byte) 0);
                                                sentChunks.incrementAndGet();
                                                progressSentChunks.incrementAndGet();
                                                chunkDone[q] = true;
                                                remainingInGroup--;
                                            }
                                        }
                                    }
                                }
                            } finally {
                                for (Object ws : acquired) {
                                    try { mRelease.invoke(ws); } catch (Throwable ignored) {}
                                }
                            }
                        }

                        // Per-chunk coarse fallback: any chunk that was empty at a finer level automatically
                        // falls back to coarser levels (up to maxCoarse) using the already-cached coarse sections.
                        if (remainingInGroup > 0 && maxCoarse > 0) {
                            int startLvl = Math.max(1, finestToUse);
                            for (int lvl = startLvl; lvl <= maxCoarse && remainingInGroup > 0; lvl++) {
                                boolean anyNeedsThisLvl = false;
                                for (int q = 0; q < 4; q++) {
                                    if (!chunkDone[q]) {
                                        if (skipFilled && bestArr[q] <= lvl) {
                                            chunkDone[q] = true;
                                            remainingInGroup--;
                                            skippedChunks.incrementAndGet();
                                        } else {
                                            anyNeedsThisLvl = true;
                                        }
                                    }
                                }
                                if (!anyNeedsThisLvl) continue;

                                int cwx = baseCx >> (1 + lvl);
                                int cwz = baseCz >> (1 + lvl);
                                if (cachedWx[lvl] != cwx || cachedWz[lvl] != cwz) {
                                    if (cachedSecs[lvl] != null) {
                                        for (Object ws : cachedSecs[lvl]) {
                                            try { mRelease.invoke(ws); } catch (Throwable ignored) {}
                                        }
                                    }
                                    List<Object> cAcq = new ArrayList<>(4);
                                    List<Integer> cWys = new ArrayList<>(4);
                                    int cMinWy = minY >> (5 + lvl);
                                    int cMaxWy = (maxY - 1) >> (5 + lvl);
                                    for (int wy = cMaxWy; wy >= cMinWy; wy--) {
                                        Object ws = mAcquireIfExists.invoke(engine, lvl, cwx, wy, cwz);
                                        if (ws != null) {
                                            cAcq.add(ws);
                                            cWys.add(wy);
                                        }
                                    }
                                    cachedWx[lvl] = cwx;
                                    cachedWz[lvl] = cwz;
                                    cachedSecs[lvl] = cAcq;
                                    cachedWys[lvl] = cWys;
                                }
                                if (cachedSecs[lvl] != null && !cachedSecs[lvl].isEmpty()) {
                                    for (int qz = 0; qz < 2; qz++) {
                                        for (int qx = 0; qx < 2; qx++) {
                                            int q = (qz << 1) | qx;
                                            if (chunkDone[q]) continue;
                                            int cx = baseCx + qx;
                                            int cz = baseCz + qz;
                                            int vxOff = ((cx << 4) >> lvl) & 31;
                                            int vzOff = ((cz << 4) >> lvl) & 31;
                                            if (extractChunkFromSections(
                                                level, dim, consumer, biomeRegistry, mapper,
                                                blockCache, biomeCache, cachedSecs[lvl], cachedWys[lvl],
                                                lvl, vxOff, vzOff, cx, cz
                                            )) {
                                                stagedMarks.put((((long) cx) << 32) | (cz & 0xFFFFFFFFL), (byte) lvl);
                                                sentChunks.incrementAndGet();
                                                progressSentChunks.incrementAndGet();
                                                coarseSent.incrementAndGet();
                                                chunkDone[q] = true;
                                                remainingInGroup--;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        progressDoneGroups.incrementAndGet();
                    }
                } catch (Throwable t) {
                    VoxyMapMod.LOGGER.warn("[VoxyMap] Backfill worker stopped: {}", t.toString());
                } finally {
                    for (int lvl = 1; lvl <= 4; lvl++) {
                        if (cachedSecs[lvl] != null) {
                            for (Object ws : cachedSecs[lvl]) {
                                try { mRelease.invoke(ws); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
            };

            if (numThreads == 1) {
                worker.run();
            } else {
                Thread[] pool = new Thread[numThreads];
                for (int i = 0; i < numThreads; i++) {
                    pool[i] = new Thread(worker, "VoxyMap-Backfill-" + (i + 1));
                    pool[i].setDaemon(true);
                    pool[i].setPriority(Thread.MIN_PRIORITY + 1);
                    pool[i].start();
                }
                for (Thread wt : pool) {
                    wt.join();
                }
            }

            VoxyMapMod.LOGGER.info(
                "[VoxyMap] Cached Voxy LOD backfill complete: {} chunks sent ({} coarse, {} skipped already mapped) within {} chunks using {} thread(s)",
                sentChunks.get(), coarseSent.get(), skippedChunks.get(), radiusChunks, numThreads
            );
            if (announceChat) {
                final int total = sentChunks.get();
                final int skipped = skippedChunks.get();
                final boolean cancelled = cancelRequested;
                final String skipNote = skipped > 0 ? " (skipped " + skipped + " already mapped)" : "";
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.player != null) {
                    mc.execute(() -> {
                        if (mc.player != null) {
                            mc.player.displayClientMessage(
                                Component.literal(cancelled
                                    ? "[VoxyMap] Backfill stopped after sending " + total + " cached Voxy LOD chunks" + skipNote + "."
                                    : "[VoxyMap] Backfill done! Sent " + total + " cached Voxy LOD chunks to Xaero's World Map" + skipNote + "."),
                                false
                            );
                        }
                    });
                }
            }
        } catch (Throwable t) {
            VoxyMapMod.LOGGER.warn("[VoxyMap] Backfill stopped: {}", t.toString());
        } finally {
            // Only commit staged chunks to FilledChunkTracker if the queue actually drained cleanly,
            // so a crash or early stop can NEVER mark unwritten/queued chunks as "already mapped".
            if (!stagedMarks.isEmpty()) {
                long waitEnd = System.currentTimeMillis() + (cancelRequested ? 1500L : 10000L);
                while (consumer.pendingIngestBacklog() > 0 && System.currentTimeMillis() < waitEnd) {
                    try { Thread.sleep(50L); } catch (InterruptedException ignored) { break; }
                }
                if (!cancelRequested && consumer.pendingIngestBacklog() == 0) {
                    for (Map.Entry<Long, Byte> e : stagedMarks.entrySet()) {
                        long k = e.getKey();
                        FilledChunkTracker.markSent((int) (k >> 32), (int) k, e.getValue() & 0xFF);
                    }
                    FilledChunkTracker.saveIfDirty();
                } else {
                    VoxyMapMod.LOGGER.info(
                        "[VoxyMap] Skipped saving {} staged tracker entries because {} chunks were still pending in queue",
                        stagedMarks.size(), consumer.pendingIngestBacklog()
                    );
                }
            }
            progressWasCancelled = cancelRequested;
            if (!announceChat && sentChunks.get() == 0 && !cancelRequested) {
                progressTotalGroups = 0;
                progressFinishMs = 0L;
            } else {
                progressFinishMs = System.currentTimeMillis();
            }
            running.set(false);
        }
    }

    private static final DataLayer SHARED_FULL_SKY = new DataLayer(15);
    private static final DataLayer SHARED_ZERO_BLK = new DataLayer(0);

    @SuppressWarnings("unchecked")
    private static boolean extractChunkFromSections(
        ClientLevel level,
        ResourceKey<Level> dim,
        VoxelColumnConsumer consumer,
        Registry<Biome> biomeRegistry,
        Object mapper,
        Map<Integer, BlockState> blockCache,
        Map<Integer, Holder<Biome>> biomeCache,
        List<Object> acquired,
        List<Integer> acquiredWy,
        int lodLevel,
        int xOff,
        int zOff,
        int chunkX,
        int chunkZ
    ) throws Throwable {
        int scale = 1 << lodLevel;
        int vCount = 16 >> lodLevel;
        int totalVCols = vCount * vCount;
        int maxTransparentSteps = lodLevel == 0 ? 256 : 64;
        int minBuildY = level.getMinBuildHeight();
        int maxBuildY = level.getMaxBuildHeight();
        int minSecY = minBuildY >> 4;
        int totalSecs = ((maxBuildY - 1) >> 4) - minSecY + 1;
        if (totalSecs <= 0 || totalSecs > 64) return false;

        LevelChunkSection[] secs = null;
        DataLayer[] skyLayers = null;
        DataLayer[] blkLayers = null;
        int usedSecs = 0;
        boolean[] hitSolid = new boolean[totalVCols];
        int[] transparentSeen = new int[totalVCols];
        int remainingCols = totalVCols;

        for (int sIdx = 0; sIdx < acquired.size() && remainingCols > 0; sIdx++) {
            Object ws = acquired.get(sIdx);
            int wy = acquiredWy.get(sIdx);
            long[] raw = (long[]) mRawData.invoke(ws);
            if (raw == null || raw.length < 32768) continue;

            for (int ly32 = 31; ly32 >= 0 && remainingCols > 0; ly32--) {
                int worldY = (((wy << 5) + ly32) << lodLevel) + (scale - 1);
                if (worldY >= maxBuildY) worldY = maxBuildY - 1;
                if (worldY < minBuildY) continue;
                int yBase = ly32 << 10;

                for (int vz = 0; vz < vCount; vz++) {
                    int colRow = vz * vCount;
                    int zBase = yBase | ((zOff + vz) << 5);
                    for (int vx = 0; vx < vCount; vx++) {
                        int colIdx = colRow + vx;
                        if (hitSolid[colIdx]) continue;

                        long voxel = raw[zBase | (xOff + vx)];
                        if ((voxel & 140737354137600L) == 0L) continue;

                        int blockId = (int) ((voxel >>> 27) & 0xFFFFFL);
                        BlockState state = blockCache.get(blockId);
                        if (state == null && !blockCache.containsKey(blockId)) {
                            state = (BlockState) mGetBlockState.invoke(mapper, blockId);
                            blockCache.put(blockId, state);
                        }
                        if (state == null || state.isAir()) continue;

                        int packedLight = (int) ((voxel >>> 56) & 0xFFL);
                        int blkL = (packedLight >> 4) & 0xF;
                        int skyL = packedLight & 0xF;
                        int biomeId = (int) ((voxel >>> 47) & 0x1FFL);
                        Holder<Biome> biome = biomeCache.get(biomeId);

                        boolean isFirstInCol = transparentSeen[colIdx] == 0;
                        int outSkyL = isFirstInCol ? 15 : Math.max(skyL, 12);
                        boolean isFluid = !state.getFluidState().isEmpty();

                        // Snap coarse water top from Y=63 -> Y=62 (seaLevel-1) to eliminate 1-block shadow seams against level-0 water
                        int yHi = worldY;
                        if (lodLevel > 0 && isFluid && isFirstInCol) {
                            int seaTop = level.getSeaLevel() - 1;
                            if (yHi == seaTop + 1) {
                                yHi = seaTop;
                            }
                        }
                        // For coarse levels (1..4), fill full vertical voxel thickness for fluids so there are no air gaps in oceans/rivers
                        int yLo = (lodLevel > 0 && isFluid) ? Math.max(minBuildY, ((wy << 5) + ly32) << lodLevel) : yHi;

                        if (secs == null) {
                            secs = new LevelChunkSection[totalSecs];
                            skyLayers = new DataLayer[totalSecs];
                            blkLayers = new DataLayer[totalSecs];
                        }

                        int lxStart = vx << lodLevel;
                        int lzStart = vz << lodLevel;
                        for (int yFill = yHi; yFill >= yLo; yFill--) {
                            int fIdx = (yFill >> 4) - minSecY;
                            if (fIdx < 0 || fIdx >= totalSecs) continue;
                            int fLy16 = yFill & 15;
                            LevelChunkSection fSec = secs[fIdx];
                            if (fSec == null) {
                                fSec = new LevelChunkSection(biomeRegistry);
                                secs[fIdx] = fSec;
                                usedSecs++;
                            }
                            int fillSky = (yFill == yHi) ? outSkyL : 12;
                            DataLayer fSky = null;
                            if (fillSky != 15) {
                                fSky = skyLayers[fIdx];
                                if (fSky == null) {
                                    fSky = new DataLayer(15);
                                    skyLayers[fIdx] = fSky;
                                }
                            }
                            DataLayer fBlk = null;
                            if (blkL > 0) {
                                fBlk = blkLayers[fIdx];
                                if (fBlk == null) {
                                    fBlk = new DataLayer(0);
                                    blkLayers[fIdx] = fBlk;
                                }
                            }
                            PalettedContainer<Holder<Biome>> fBiomes =
                                (biome != null && fSec.getBiomes() instanceof PalettedContainer<?>)
                                    ? (PalettedContainer<Holder<Biome>>) fSec.getBiomes()
                                    : null;
                            for (int dz = 0; dz < scale; dz++) {
                                int lz = lzStart + dz;
                                for (int dx = 0; dx < scale; dx++) {
                                    int lx = lxStart + dx;
                                    fSec.setBlockState(lx, fLy16, lz, state, false);
                                    if (fSky != null) fSky.set(lx, fLy16, lz, fillSky);
                                    if (fBlk != null) fBlk.set(lx, fLy16, lz, blkL);
                                    if (fBiomes != null && ((lx & 3) == 0 || dx == 0) && ((lz & 3) == 0 || dz == 0) && ((fLy16 & 3) == 0 || yFill == yHi)) {
                                        fBiomes.set(lx >> 2, fLy16 >> 2, lz >> 2, biome);
                                    }
                                }
                            }
                        }

                        boolean isOpaqueGround = state.canOcclude() && !isFluid;
                        if (isOpaqueGround || ++transparentSeen[colIdx] >= maxTransparentSteps) {
                            hitSolid[colIdx] = true;
                            remainingCols--;
                        }
                    }
                }
            }
        }

        if (usedSecs == 0) return false;

        VoxelColumnData.SectionData[] out = new VoxelColumnData.SectionData[usedSecs];
        int i = 0;
        for (int idx = 0; idx < totalSecs; idx++) {
            LevelChunkSection sec = secs[idx];
            if (sec != null) {
                DataLayer sky = skyLayers[idx] != null ? skyLayers[idx] : SHARED_FULL_SKY;
                DataLayer blk = blkLayers[idx] != null ? blkLayers[idx] : SHARED_ZERO_BLK;
                out[i++] = new VoxelColumnData.SectionData(minSecY + idx, sec, blk, sky);
            }
        }

        consumer.onVoxelColumnReceived(level, dim, chunkX, chunkZ, new VoxelColumnData(out, System.currentTimeMillis()));
        VoxyXaeroBridge.recordCacheSubmit();
        return true;
    }
}
