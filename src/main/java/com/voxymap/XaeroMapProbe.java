package com.voxymap;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

public final class XaeroMapProbe {
    private static volatile boolean reflectionDone = false;
    private static Method mGetCurrentSession;
    private static Method mGetMapProcessor;
    private static Method mGetMapWorld;
    private static Method mGetMapSaveLoad;
    private static Method mGetCurrentWorldId;
    private static Method mGetCurrentDimId;
    private static Method mGetCurrentMWId;
    private static Method mGetCurrentDimension;
    private static Method mGetLayeredMapRegions;
    private static Method mGetMWSubFolder;
    private static Method mGetLeaf;
    private static Method mGetLoadState;
    private static Method mGetChunk;
    private static Method mGetTile;
    private static Method mIsLoaded;

    private XaeroMapProbe() {}

    private static void ensureReflection() {
        if (reflectionDone) return;
        synchronized (XaeroMapProbe.class) {
            if (reflectionDone) return;
            try {
                Class<?> cSession = Class.forName("xaero.map.WorldMapSession");
                mGetCurrentSession = cSession.getMethod("getCurrentSession");
                mGetMapProcessor = cSession.getMethod("getMapProcessor");

                Class<?> cProc = Class.forName("xaero.map.MapProcessor");
                mGetMapWorld = cProc.getMethod("getMapWorld");
                mGetMapSaveLoad = cProc.getMethod("getMapSaveLoad");
                mGetCurrentWorldId = cProc.getMethod("getCurrentWorldId");
                mGetCurrentDimId = cProc.getMethod("getCurrentDimId");
                mGetCurrentMWId = cProc.getMethod("getCurrentMWId");

                Class<?> cWorld = Class.forName("xaero.map.world.MapWorld");
                mGetCurrentDimension = cWorld.getMethod("getCurrentDimension");

                Class<?> cDim = Class.forName("xaero.map.world.MapDimension");
                mGetLayeredMapRegions = cDim.getMethod("getLayeredMapRegions");

                Class<?> cSave = Class.forName("xaero.map.file.MapSaveLoad");
                mGetMWSubFolder = cSave.getMethod("getMWSubFolder", String.class, String.class, String.class);

                Class<?> cLayered = Class.forName("xaero.map.region.LayeredRegionManager");
                mGetLeaf = cLayered.getMethod("getLeaf", int.class, int.class, int.class);

                Class<?> cRegion = Class.forName("xaero.map.region.MapRegion");
                mGetLoadState = cRegion.getMethod("getLoadState");
                mGetChunk = cRegion.getMethod("getChunk", int.class, int.class);

                Class<?> cTileChunk = Class.forName("xaero.map.region.MapTileChunk");
                mGetTile = cTileChunk.getMethod("getTile", int.class, int.class);

                Class<?> cTile = Class.forName("xaero.map.region.MapTile");
                mIsLoaded = cTile.getMethod("isLoaded");
            } catch (Throwable t) {
                VoxyMapMod.LOGGER.warn("[VoxyMap] Could not bind XaeroMapProbe: {}", t.toString());
            } finally {
                reflectionDone = true;
            }
        }
    }

    private static long pack(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFFFFFFL);
    }

    public static final class Snapshot {
        private final Object layeredRegions;
        private final Set<Long> savedRegionZips;
        private final boolean hasDiskIndex;

        Snapshot(Object layeredRegions, Set<Long> savedRegionZips, boolean hasDiskIndex) {
            this.layeredRegions = layeredRegions;
            this.savedRegionZips = savedRegionZips;
            this.hasDiskIndex = hasDiskIndex;
        }

        public boolean isRegionKnownBlankOrLive(int regX, int regZ) {
            if (layeredRegions != null && mGetLeaf != null) {
                try {
                    Object region = mGetLeaf.invoke(layeredRegions, Integer.MAX_VALUE, regX, regZ);
                    if (region != null) {
                        byte state = (Byte) mGetLoadState.invoke(region);
                        if (state >= 2) return true;
                    }
                } catch (Throwable ignored) {}
            }
            if (hasDiskIndex) {
                return !savedRegionZips.contains(pack(regX, regZ));
            }
            return false;
        }

        public boolean isKnownBlank(int cx, int cz) {
            int regX = cx >> 5;
            int regZ = cz >> 5;
            if (layeredRegions != null && mGetLeaf != null) {
                try {
                    Object region = mGetLeaf.invoke(layeredRegions, Integer.MAX_VALUE, regX, regZ);
                    if (region != null) {
                        byte state = (Byte) mGetLoadState.invoke(region);
                        if (state >= 2) {
                            Object tc = mGetChunk.invoke(region, (cx >> 2) & 7, (cz >> 2) & 7);
                            if (tc == null) return true;
                            Object tile = mGetTile.invoke(tc, cx & 3, cz & 3);
                            if (tile == null) return true;
                            return !((Boolean) mIsLoaded.invoke(tile));
                        }
                    }
                } catch (Throwable ignored) {}
            }
            if (hasDiskIndex) {
                return !savedRegionZips.contains(pack(regX, regZ));
            }
            return false;
        }
    }

    public static Snapshot capture() {
        ensureReflection();
        Object layered = null;
        Set<Long> zips = new HashSet<>();
        boolean hasDisk = false;
        try {
            if (mGetCurrentSession == null) return new Snapshot(null, zips, false);
            Object session = mGetCurrentSession.invoke(null);
            if (session == null) return new Snapshot(null, zips, false);
            Object proc = mGetMapProcessor.invoke(session);
            if (proc == null) return new Snapshot(null, zips, false);

            Object world = mGetMapWorld.invoke(proc);
            if (world != null) {
                Object dim = mGetCurrentDimension.invoke(world);
                if (dim != null) {
                    layered = mGetLayeredMapRegions.invoke(dim);
                }
            }

            Object saveLoad = mGetMapSaveLoad.invoke(proc);
            String worldId = (String) mGetCurrentWorldId.invoke(proc);
            String dimId = (String) mGetCurrentDimId.invoke(proc);
            String mwId = (String) mGetCurrentMWId.invoke(proc);
            if (saveLoad != null && worldId != null && dimId != null) {
                Path folder = (Path) mGetMWSubFolder.invoke(saveLoad, worldId, dimId, mwId);
                if (folder != null && Files.isDirectory(folder)) {
                    hasDisk = true;
                    try (var stream = Files.list(folder)) {
                        for (Path p : stream.toList()) {
                            String name = p.getFileName().toString();
                            if (!name.endsWith(".zip")) continue;
                            try {
                                // Tiny zips (< 4 KB) are barely-started/partial regions from an interrupted run;
                                // omit them from savedRegionZips so XaeroMapProbe automatically fills their blanks.
                                if (Files.size(p) < 4096L) continue;
                            } catch (Throwable ignored) {}
                            String stem = name.substring(0, name.length() - 4);
                            int us = stem.indexOf('_');
                            if (us <= 0 || us >= stem.length() - 1) continue;
                            try {
                                int rx = Integer.parseInt(stem.substring(0, us));
                                int rz = Integer.parseInt(stem.substring(us + 1));
                                zips.add(pack(rx, rz));
                            } catch (NumberFormatException ignored) {}
                        }
                    }
                }
            }
            VoxyMapMod.LOGGER.info(
                "[VoxyMap] XaeroMapProbe indexed {} saved region zips (liveRegionCheck={})",
                zips.size(), layered != null
            );
        } catch (Throwable t) {
            VoxyMapMod.LOGGER.warn("[VoxyMap] XaeroMapProbe capture failed: {}", t.toString());
        }
        return new Snapshot(layered, zips, hasDisk);
    }
}
