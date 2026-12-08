package com.voxymap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class BridgeConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile BridgeConfig INSTANCE = new BridgeConfig();

    public int backfillThreads = 2;
    public boolean autoBackfillOnJoin = true;
    public int autoBackfillRadiusChunks = 48;
    public int defaultFillRadiusChunks = 64;
    public int maxCoarseLodLevel = 4;
    public int backfillQueueLimit = 512;
    public boolean liveForwardEnabled = true;
    public int liveQueueLimit = 4096;
    public boolean normalizeSurfaceRules = true;
    public boolean fixCompiledDensity = true;
    public boolean persistSingleplayerMap = true;
    public boolean showProgressBar = true;
    public boolean skipAlreadyFilled = true;

    public static BridgeConfig get() {
        return INSTANCE;
    }

    public static Path configPath() {
        return FMLPaths.CONFIGDIR.get().resolve("voxymap.json");
    }

    public static synchronized BridgeConfig load() {
        Path path = configPath();
        Path legacyPath = FMLPaths.CONFIGDIR.get().resolve("voxy-xaero-bridge.json");
        BridgeConfig cfg = new BridgeConfig();
        try {
            if (!Files.exists(path) && Files.exists(legacyPath)) {
                Files.createDirectories(path.getParent());
                Files.copy(legacyPath, path);
                VoxyMapMod.LOGGER.info("[VoxyMap] Migrated legacy config/voxy-xaero-bridge.json -> config/voxymap.json");
            }
            if (Files.exists(path)) {
                String json = Files.readString(path, StandardCharsets.UTF_8);
                BridgeConfig parsed = GSON.fromJson(json, BridgeConfig.class);
                if (parsed != null) cfg = parsed;
            }
            cfg.clamp();
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(cfg) + "\n", StandardCharsets.UTF_8);
        } catch (Throwable t) {
            VoxyMapMod.LOGGER.warn("[VoxyMap] Failed to load/save config {}: {}", path, t.toString());
            cfg.clamp();
        }
        INSTANCE = cfg;
        return cfg;
    }

    public static synchronized void save(BridgeConfig cfg) {
        if (cfg == null) cfg = new BridgeConfig();
        cfg.clamp();
        Path path = configPath();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(cfg) + "\n", StandardCharsets.UTF_8);
        } catch (Throwable t) {
            VoxyMapMod.LOGGER.warn("[VoxyMap] Failed to save config {}: {}", path, t.toString());
        }
        INSTANCE = cfg;
    }

    public BridgeConfig copy() {
        BridgeConfig c = new BridgeConfig();
        c.backfillThreads = this.backfillThreads;
        c.autoBackfillOnJoin = this.autoBackfillOnJoin;
        c.autoBackfillRadiusChunks = this.autoBackfillRadiusChunks;
        c.defaultFillRadiusChunks = this.defaultFillRadiusChunks;
        c.maxCoarseLodLevel = this.maxCoarseLodLevel;
        c.backfillQueueLimit = this.backfillQueueLimit;
        c.liveForwardEnabled = this.liveForwardEnabled;
        c.liveQueueLimit = this.liveQueueLimit;
        c.normalizeSurfaceRules = this.normalizeSurfaceRules;
        c.fixCompiledDensity = this.fixCompiledDensity;
        c.persistSingleplayerMap = this.persistSingleplayerMap;
        c.showProgressBar = this.showProgressBar;
        c.skipAlreadyFilled = this.skipAlreadyFilled;
        return c;
    }

    private void clamp() {
        backfillThreads = Math.max(1, Math.min(16, backfillThreads));
        autoBackfillRadiusChunks = Math.max(4, Math.min(512, autoBackfillRadiusChunks));
        defaultFillRadiusChunks = Math.max(4, Math.min(512, defaultFillRadiusChunks));
        maxCoarseLodLevel = Math.max(0, Math.min(4, maxCoarseLodLevel));
        backfillQueueLimit = Math.max(64, Math.min(4096, backfillQueueLimit));
        liveQueueLimit = Math.max(256, Math.min(8192, liveQueueLimit));
    }
}
