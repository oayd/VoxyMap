package com.voxymap;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.loading.FMLPaths;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FilledChunkTracker {
    private static final int MAGIC = 0x56584231; // "VXB1"
    private static final ConcurrentHashMap<Long, Byte> SENT_LOD = new ConcurrentHashMap<>();
    private static final AtomicBoolean DIRTY = new AtomicBoolean(false);
    private static volatile String activeKey = null;
    private static volatile Path activeFile = null;

    private FilledChunkTracker() {}

    private static long pack(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    private static String sanitize(String s) {
        if (s == null || s.isEmpty()) return "default";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.toString();
    }

    private static String resolveWorldId(Minecraft mc) {
        try {
            if (mc != null && mc.getSingleplayerServer() != null) {
                Path root = mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT);
                if (root != null) {
                    Path norm = root.toAbsolutePath().normalize();
                    Path name = norm.getFileName();
                    if (name != null) return sanitize(name.toString());
                }
            }
            if (mc != null && mc.getCurrentServer() != null && mc.getCurrentServer().ip != null) {
                return "mp_" + sanitize(mc.getCurrentServer().ip);
            }
        } catch (Throwable ignored) {}
        return "default";
    }

    public static void ensureLoaded(Minecraft mc, ResourceKey<Level> dim) {
        if (dim == null) return;
        String worldId = resolveWorldId(mc);
        String dimId = sanitize(dim.location().toString());
        String key = worldId + "__" + dimId;
        if (key.equals(activeKey)) return;

        synchronized (FilledChunkTracker.class) {
            if (key.equals(activeKey)) return;
            saveIfDirty();
            SENT_LOD.clear();
            DIRTY.set(false);
            activeKey = key;
            Path dir = FMLPaths.GAMEDIR.get().resolve("xaero").resolve("world-map").resolve(".voxymap-cache");
            Path file = dir.resolve(key + ".bin");
            Path legacyFile = FMLPaths.GAMEDIR.get().resolve("xaero").resolve("world-map").resolve(".voxy-bridge-cache").resolve(key + ".bin");
            if (!Files.isRegularFile(file) && Files.isRegularFile(legacyFile)) {
                try {
                    Files.createDirectories(dir);
                    Files.copy(legacyFile, file);
                    VoxyMapMod.LOGGER.info("[VoxyMap] Migrated tracked map cache for {}", key);
                } catch (Throwable ignored) {}
            }
            activeFile = file;
            if (Files.isRegularFile(file)) {
                try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 65536))) {
                    int magic = in.readInt();
                    if (magic == MAGIC) {
                        int count = in.readInt();
                        if (count > 0 && count < 50_000_000) {
                            for (int i = 0; i < count; i++) {
                                long k = in.readLong();
                                byte lod = in.readByte();
                                SENT_LOD.put(k, lod);
                            }
                            VoxyMapMod.LOGGER.info("[VoxyMap] Loaded {} tracked mapped chunks for {}", count, key);
                        }
                    }
                } catch (Throwable t) {
                    VoxyMapMod.LOGGER.warn("[VoxyMap] Could not read tracked chunk cache {}: {}", file, t.toString());
                }
            }
        }
    }

    public static int getBestLodLevel(int cx, int cz) {
        Byte b = SENT_LOD.get(pack(cx, cz));
        return b != null ? (b & 0xFF) : 127;
    }

    public static void markSent(int cx, int cz, int lodLevel) {
        byte lvl = (byte) Math.max(0, Math.min(4, lodLevel));
        long k = pack(cx, cz);
        Byte prev = SENT_LOD.get(k);
        if (prev != null && prev <= lvl) return;
        SENT_LOD.merge(k, lvl, (a, b) -> a <= b ? a : b);
        DIRTY.set(true);
    }

    public static void markSentLive(Minecraft mc, ResourceKey<Level> dim, int cx, int cz, int lodLevel) {
        if (activeKey == null) {
            ensureLoaded(mc, dim);
        }
        markSent(cx, cz, lodLevel);
    }

    public static synchronized void saveIfDirty() {
        Path file = activeFile;
        if (file == null || !DIRTY.getAndSet(false)) return;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
            java.util.List<Map.Entry<Long, Byte>> snapshot = new java.util.ArrayList<>(SENT_LOD.entrySet());
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp), 65536))) {
                out.writeInt(MAGIC);
                out.writeInt(snapshot.size());
                for (Map.Entry<Long, Byte> e : snapshot) {
                    out.writeLong(e.getKey());
                    out.writeByte(e.getValue());
                }
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable t) {
            VoxyMapMod.LOGGER.warn("[VoxyMap] Failed to save tracked chunk cache {}: {}", file, t.toString());
        }
    }

    public static synchronized void onWorldUnload() {
        saveIfDirty();
        SENT_LOD.clear();
        activeKey = null;
        activeFile = null;
        DIRTY.set(false);
    }
}
