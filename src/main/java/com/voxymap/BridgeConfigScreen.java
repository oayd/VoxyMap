package com.voxymap;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

public final class BridgeConfigScreen extends Screen {
    private final Screen parent;
    private BridgeConfig draft;
    private boolean confirmClearCache = false;
    private String clearStatus = null;

    public BridgeConfigScreen(Screen parent) {
        super(Component.literal("Voxy to Xaero's World Map Bridge Settings"));
        this.parent = parent;
        this.draft = BridgeConfig.get().copy();
    }

    private static final class IntSlider extends AbstractSliderButton {
        private final int min;
        private final int max;
        private final int step;
        private final IntFunction<String> formatter;
        private final IntConsumer onChange;

        IntSlider(int x, int y, int w, int h, int min, int max, int step, int initial, IntFunction<String> formatter, IntConsumer onChange, String tooltipText) {
            super(x, y, w, h, Component.literal(formatter.apply(initial)), (double) (initial - min) / (double) Math.max(1, max - min));
            this.min = min;
            this.max = max;
            this.step = Math.max(1, step);
            this.formatter = formatter;
            this.onChange = onChange;
            if (tooltipText != null && !tooltipText.isEmpty()) {
                this.setTooltip(Tooltip.create(Component.literal(tooltipText)));
            }
        }

        private int currentValue() {
            int raw = min + (int) Math.round(this.value * (max - min));
            int snapped = min + ((raw - min + step / 2) / step) * step;
            return Math.max(min, Math.min(max, snapped));
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.literal(formatter.apply(currentValue())));
        }

        @Override
        protected void applyValue() {
            int v = currentValue();
            onChange.accept(v);
        }
    }

    @Override
    protected void init() {
        this.clearWidgets();
        int colW = Math.min(215, (this.width - 36) / 2);
        int gap = 10;
        int leftX = this.width / 2 - colW - gap / 2;
        int rightX = this.width / 2 + gap / 2;
        int y = 34;
        int rowH = 24;

        // Row 1: Threads slider | Auto Fill on World Join toggle
        addRenderableWidget(new IntSlider(
            leftX, y, colW, 20, 1, 16, 1, draft.backfillThreads,
            v -> "Map Fill Threads: " + v,
            v -> draft.backfillThreads = v,
            "How many background CPU threads /voxymap fill uses to paint the map. Recommended: 2 to 4 while playing, 8 to 10+ while standing still."
        ));

        addRenderableWidget(Button.builder(
            Component.literal("Auto Fill on World Join: " + onOff(draft.autoBackfillOnJoin)),
            b -> { draft.autoBackfillOnJoin = !draft.autoBackfillOnJoin; init(); }
        ).bounds(rightX, y, colW, 20)
         .tooltip(Tooltip.create(Component.literal("Automatically fills Xaero's World Map around you from Voxy's saved terrain a few seconds after joining a world.")))
         .build());
        y += rowH;

        // Row 2: Join Fill Radius slider | Default Fill Radius slider
        addRenderableWidget(new IntSlider(
            leftX, y, colW, 20, 4, 512, 4, draft.autoBackfillRadiusChunks,
            v -> "Join Fill Radius: " + v + " chunks",
            v -> draft.autoBackfillRadiusChunks = v,
            "How many chunks around you are automatically filled when joining a world (1 chunk = 16 blocks)."
        ));

        addRenderableWidget(new IntSlider(
            rightX, y, colW, 20, 4, 512, 4, draft.defaultFillRadiusChunks,
            v -> "Default Fill Radius: " + v + " chunks",
            v -> draft.defaultFillRadiusChunks = v,
            "Default radius in chunks used when running /voxymap fill without typing a number."
        ));
        y += rowH;

        // Row 3: Distant Map Fill slider | Map Fill Queue Limit slider
        addRenderableWidget(new IntSlider(
            leftX, y, colW, 20, 0, 4, 1, draft.maxCoarseLodLevel,
            v -> "Distant Map Fill: " + detailLabel(v),
            v -> draft.maxCoarseLodLevel = v,
            "Controls how far out /voxymap fill reads Voxy's terrain. Close Only (1x1) = highest detail near you only; Full Horizon (16x16) = fills the entire map using coarser distant terrain where needed."
        ));

        addRenderableWidget(new IntSlider(
            rightX, y, colW, 20, 64, 4096, 64, draft.backfillQueueLimit,
            v -> "Map Fill Queue Limit: " + v,
            v -> draft.backfillQueueLimit = v,
            "How many chunks can wait in Xaero's queue before map fill pauses. Higher = faster fill, lower = smoother frame rate."
        ));
        y += rowH;

        // Row 4: Live Map Updates toggle | Live Update Queue Limit slider
        addRenderableWidget(Button.builder(
            Component.literal("Live Map Updates: " + onOff(draft.liveForwardEnabled)),
            b -> { draft.liveForwardEnabled = !draft.liveForwardEnabled; init(); }
        ).bounds(leftX, y, colW, 20)
         .tooltip(Tooltip.create(Component.literal("Automatically sends newly generated Voxy SeedGen terrain to Xaero's World Map in real time.")))
         .build());

        addRenderableWidget(new IntSlider(
            rightX, y, colW, 20, 256, 8192, 256, draft.liveQueueLimit,
            v -> "Live Update Queue Limit: " + v,
            v -> draft.liveQueueLimit = v,
            "Maximum queued chunks before live map updates pause to protect frame rate and memory."
        ));
        y += rowH;

        // Row 5: Fix Modded Biome Colors | Fix Fast Terrain Compiler
        addRenderableWidget(Button.builder(
            Component.literal("Fix Modded Biome Colors: " + onOff(draft.normalizeSurfaceRules)),
            b -> { draft.normalizeSurfaceRules = !draft.normalizeSurfaceRules; init(); }
        ).bounds(leftX, y, colW, 20)
         .tooltip(Tooltip.create(Component.literal("Translates modded surface rules (Terralith, Regions Unexplored, Biomes We've Gone, Lithostitched) so Voxy SeedGen renders all biomes in their true colors.")))
         .build());

        addRenderableWidget(Button.builder(
            Component.literal("Fix Fast Terrain Compiler: " + onOff(draft.fixCompiledDensity)),
            b -> { draft.fixCompiledDensity = !draft.fixCompiledDensity; init(); }
        ).bounds(rightX, y, colW, 20)
         .tooltip(Tooltip.create(Component.literal("Automatically bypasses drifting noise nodes so Voxy SeedGen can use its faster compiled terrain generator.")))
         .build());
        y += rowH;

        // Row 6: Save Map Across Rejoins | Show Progress Bar
        addRenderableWidget(Button.builder(
            Component.literal("Save Map Across Rejoins: " + onOff(draft.persistSingleplayerMap)),
            b -> { draft.persistSingleplayerMap = !draft.persistSingleplayerMap; init(); }
        ).bounds(leftX, y, colW, 20)
         .tooltip(Tooltip.create(Component.literal("Saves Xaero's World Map regions as persistent zip files in singleplayer so Voxy map tiles stay saved after leaving and rejoining the world.")))
         .build());

        addRenderableWidget(Button.builder(
            Component.literal("Show Progress Bar: " + onOff(draft.showProgressBar)),
            b -> { draft.showProgressBar = !draft.showProgressBar; init(); }
        ).bounds(rightX, y, colW, 20)
         .tooltip(Tooltip.create(Component.literal("Shows a completion percentage progress bar at the top of the screen (and on Xaero's World Map) while /voxymap fill is running.")))
         .build());
        y += rowH;

        // Row 7: Skip Already Mapped Chunks | Clear Saved Map Cache
        addRenderableWidget(Button.builder(
            Component.literal("Skip Already Mapped Chunks: " + onOff(draft.skipAlreadyFilled)),
            b -> { draft.skipAlreadyFilled = !draft.skipAlreadyFilled; init(); }
        ).bounds(leftX, y, colW, 20)
         .tooltip(Tooltip.create(Component.literal("Remembers chunks already sent to Xaero's World Map so rejoining or running /voxymap fill skips them instead of redoing them. Still automatically upgrades coarse distant tiles when sharper Voxy detail becomes available.")))
         .build());

        addRenderableWidget(Button.builder(
            Component.literal("Clear World Map Cache..."),
            b -> {
                if (this.minecraft != null) {
                    this.minecraft.setScreen(new ClearMapCacheScreen(this));
                }
            }
        ).bounds(rightX, y, colW, 20)
         .tooltip(Tooltip.create(Component.literal("Choose a specific world (or all worlds) to clear saved Xaero's World Map cache and tracked map-fill history. Waypoints and Voxy terrain are NOT touched.")))
         .build());

        // Bottom bar
        int bottomY = this.height - 30;
        addRenderableWidget(Button.builder(
            Component.literal("Reset to Defaults"),
            b -> { this.draft = new BridgeConfig(); this.confirmClearCache = false; this.clearStatus = null; init(); }
        ).bounds(this.width / 2 - 164, bottomY, 108, 20).build());

        addRenderableWidget(Button.builder(
            CommonComponents.GUI_CANCEL,
            b -> onClose()
        ).bounds(this.width / 2 - 52, bottomY, 104, 20).build());

        addRenderableWidget(Button.builder(
            Component.literal("Save and Done"),
            b -> { BridgeConfig.save(draft); onClose(); }
        ).bounds(this.width / 2 + 56, bottomY, 108, 20).build());
    }

    private void handleClearMapCache() {
        if (this.minecraft != null && this.minecraft.level != null) {
            this.clearStatus = "Exit to Title Screen First!";
            this.confirmClearCache = false;
            init();
            return;
        }
        if (!confirmClearCache) {
            this.confirmClearCache = true;
            this.clearStatus = null;
            init();
            return;
        }
        this.confirmClearCache = false;
        Path mapRoot = FMLPaths.GAMEDIR.get().resolve("xaero").resolve("world-map");
        int deletedDirs = 0;
        try {
            if (Files.isDirectory(mapRoot)) {
                try (var stream = Files.list(mapRoot)) {
                    for (Path child : stream.toList()) {
                        if (Files.isDirectory(child)) {
                            deleteRecursively(child);
                            deletedDirs++;
                        }
                    }
                }
            }
            this.clearStatus = deletedDirs > 0 ? "Cleared " + deletedDirs + " Map Folder(s)!" : "Map Cache Already Empty";
            VoxyMapMod.LOGGER.info("[VoxyMap] Cleared {} Xaero World Map cache folder(s) under {}", deletedDirs, mapRoot);
        } catch (Throwable t) {
            this.clearStatus = "Could Not Clear (In Use)";
            VoxyMapMod.LOGGER.warn("[VoxyMap] Failed to clear map cache: {}", t.toString());
        }
        init();
    }

    private static void deleteRecursively(Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(this.font, this.title, this.width / 2, 12, 0xFFFFFF);
        g.drawCenteredString(
            this.font,
            Component.literal("Hover any option for details  |  Commands: /voxymap fill, stop, reload, status"),
            this.width / 2,
            this.height - 46,
            0xA0A0A0
        );
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    private static String onOff(boolean v) {
        return v ? "ON" : "OFF";
    }

    private static String detailLabel(int level) {
        return switch (level) {
            case 0 -> "Close Only (1x1)";
            case 1 -> "Near (2x2)";
            case 2 -> "Medium (4x4)";
            case 3 -> "Far (8x8)";
            default -> "Full Horizon (16x16)";
        };
    }
}
