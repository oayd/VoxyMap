package com.voxymap;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class ClearMapCacheScreen extends Screen {
    private static final int PAGE_SIZE = 7;

    private final Screen parent;
    private final List<Path> worldFolders = new ArrayList<>();
    private int page = 0;
    private String confirmWorldName = null;
    private boolean confirmAll = false;
    private String statusMessage = null;

    public ClearMapCacheScreen(Screen parent) {
        super(Component.literal("Clear World Map Cache"));
        this.parent = parent;
    }

    private void scanWorlds() {
        worldFolders.clear();
        Path mapRoot = FMLPaths.GAMEDIR.get().resolve("xaero").resolve("world-map");
        if (Files.isDirectory(mapRoot)) {
            try (var stream = Files.list(mapRoot)) {
                for (Path child : stream.toList()) {
                    if (!Files.isDirectory(child)) continue;
                    String name = child.getFileName().toString();
                    if (name.equals(".voxymap-cache") || name.equals(".voxy-bridge-cache")) continue;
                    worldFolders.add(child);
                }
            } catch (Throwable ignored) {}
        }
        worldFolders.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase()));
        int maxPage = Math.max(0, (worldFolders.size() - 1) / PAGE_SIZE);
        if (page > maxPage) page = maxPage;
    }

    @Override
    protected void init() {
        clearWidgets();
        scanWorlds();

        boolean inWorld = this.minecraft != null && this.minecraft.level != null;
        int centerX = this.width / 2;
        int listWidth = Math.min(340, this.width - 40);
        int leftX = centerX - listWidth / 2;
        int clearBtnW = 104;
        int nameW = listWidth - clearBtnW - 6;
        int y = 44;
        int rowH = 24;

        int start = page * PAGE_SIZE;
        int end = Math.min(worldFolders.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            Path folder = worldFolders.get(i);
            String worldName = folder.getFileName().toString();
            boolean isConfirming = worldName.equals(confirmWorldName);

            Button nameBtn = Button.builder(Component.literal(worldName), b -> {})
                .bounds(leftX, y, nameW, 20)
                .build();
            nameBtn.active = false;
            addRenderableWidget(nameBtn);

            String btnLabel = isConfirming ? "Confirm Clear?" : "Clear World";
            Button clearBtn = Button.builder(
                Component.literal(btnLabel),
                b -> handleClearSingleWorld(folder, worldName)
            ).bounds(leftX + nameW + 6, y, clearBtnW, 20)
             .tooltip(Tooltip.create(Component.literal("Deletes only '" + worldName + "' Xaero World Map tiles and tracked map-fill history. Waypoints and Voxy terrain are NOT touched.")))
             .build();
            clearBtn.active = !inWorld;
            addRenderableWidget(clearBtn);

            y += rowH;
        }

        int totalPages = Math.max(1, (worldFolders.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (totalPages > 1) {
            int navY = this.height - 56;
            Button prev = Button.builder(Component.literal("< Previous"), b -> {
                if (page > 0) { page--; confirmWorldName = null; confirmAll = false; init(); }
            }).bounds(centerX - 110, navY, 80, 20).build();
            prev.active = page > 0;
            addRenderableWidget(prev);

            Button next = Button.builder(Component.literal("Next >"), b -> {
                if (page < totalPages - 1) { page++; confirmWorldName = null; confirmAll = false; init(); }
            }).bounds(centerX + 30, navY, 80, 20).build();
            next.active = page < totalPages - 1;
            addRenderableWidget(next);
        }

        int bottomY = this.height - 30;
        String allLabel = confirmAll ? "Confirm Clear All?" : "Clear All Worlds";
        Button clearAllBtn = Button.builder(
            Component.literal(allLabel),
            b -> handleClearAllWorlds()
        ).bounds(centerX - 134, bottomY, 130, 20)
         .tooltip(Tooltip.create(Component.literal("Deletes Xaero's World Map cache folders and tracked map-fill history for every world.")))
         .build();
        clearAllBtn.active = !inWorld && !worldFolders.isEmpty();
        addRenderableWidget(clearAllBtn);

        addRenderableWidget(Button.builder(
            Component.literal("Back"),
            b -> onClose()
        ).bounds(centerX + 4, bottomY, 130, 20).build());
    }

    private void handleClearSingleWorld(Path folder, String worldName) {
        if (this.minecraft != null && this.minecraft.level != null) {
            statusMessage = "Exit to Title Screen first before clearing map caches.";
            confirmWorldName = null;
            confirmAll = false;
            init();
            return;
        }
        if (!worldName.equals(confirmWorldName)) {
            confirmWorldName = worldName;
            confirmAll = false;
            statusMessage = "Click 'Confirm Clear?' to delete map cache for '" + worldName + "'.";
            init();
            return;
        }
        confirmWorldName = null;
        confirmAll = false;
        try {
            deleteRecursively(folder);
            int trackerDeleted = deleteTrackerFilesForWorld(worldName);
            statusMessage = "Cleared map cache for '" + worldName + "'!";
            VoxyMapMod.LOGGER.info(
                "[VoxyMap] Cleared Xaero World Map cache for world '{}' ({} tracker file(s) removed)",
                worldName, trackerDeleted
            );
        } catch (Throwable t) {
            statusMessage = "Could not clear '" + worldName + "' (files in use).";
            VoxyMapMod.LOGGER.warn("[VoxyMap] Failed to clear map cache for '{}': {}", worldName, t.toString());
        }
        init();
    }

    private void handleClearAllWorlds() {
        if (this.minecraft != null && this.minecraft.level != null) {
            statusMessage = "Exit to Title Screen first before clearing map caches.";
            confirmAll = false;
            confirmWorldName = null;
            init();
            return;
        }
        if (!confirmAll) {
            confirmAll = true;
            confirmWorldName = null;
            statusMessage = "Click 'Confirm Clear All?' to delete map caches for ALL worlds.";
            init();
            return;
        }
        confirmAll = false;
        confirmWorldName = null;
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
            statusMessage = deletedDirs > 0 ? "Cleared all " + deletedDirs + " map cache folder(s)!" : "Map cache is already empty.";
            VoxyMapMod.LOGGER.info("[VoxyMap] Cleared all {} Xaero World Map cache folder(s) under {}", deletedDirs, mapRoot);
        } catch (Throwable t) {
            statusMessage = "Could not clear all folders (files in use).";
            VoxyMapMod.LOGGER.warn("[VoxyMap] Failed to clear all map caches: {}", t.toString());
        }
        init();
    }

    private static int deleteTrackerFilesForWorld(String worldFolderName) {
        int removed = 0;
        String san = sanitize(worldFolderName);
        String prefixSp = san + "__";
        String prefixMp = "mp_" + san + "__";
        String prefixMpTrim = worldFolderName.startsWith("Multiplayer_")
            ? "mp_" + sanitize(worldFolderName.substring("Multiplayer_".length())) + "__"
            : null;
        Path[] trackerDirs = new Path[] {
            FMLPaths.GAMEDIR.get().resolve("xaero").resolve("world-map").resolve(".voxymap-cache"),
            FMLPaths.GAMEDIR.get().resolve("xaero").resolve("world-map").resolve(".voxy-bridge-cache")
        };
        for (Path trackerDir : trackerDirs) {
            if (!Files.isDirectory(trackerDir)) continue;
            try (var stream = Files.list(trackerDir)) {
                for (Path p : stream.toList()) {
                    if (!Files.isRegularFile(p)) continue;
                    String fname = p.getFileName().toString();
                    if (fname.startsWith(prefixSp) || fname.startsWith(prefixMp)
                        || (prefixMpTrim != null && fname.startsWith(prefixMpTrim))) {
                        if (Files.deleteIfExists(p)) removed++;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return removed;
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
        int centerX = this.width / 2;
        g.drawCenteredString(this.font, this.title, centerX, 12, 0xFFFFFF);

        boolean inWorld = this.minecraft != null && this.minecraft.level != null;
        if (inWorld) {
            g.drawCenteredString(this.font, Component.literal("Exit to the Title Screen before clearing a world's map cache."), centerX, 26, 0xFFAA55);
        } else if (statusMessage != null) {
            g.drawCenteredString(this.font, Component.literal(statusMessage), centerX, 26, 0x55FF55);
        } else if (worldFolders.isEmpty()) {
            g.drawCenteredString(this.font, Component.literal("No saved Xaero's World Map caches found."), centerX, 60, 0xA0A0A0);
        } else {
            g.drawCenteredString(this.font, Component.literal("Select a world to reset its saved Xaero's World Map cache:"), centerX, 26, 0xA0A0A0);
        }

        int totalPages = Math.max(1, (worldFolders.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (totalPages > 1) {
            g.drawCenteredString(this.font, Component.literal("Page " + (page + 1) + " / " + totalPages), centerX, this.height - 50, 0xA0A0A0);
        }
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }
}
