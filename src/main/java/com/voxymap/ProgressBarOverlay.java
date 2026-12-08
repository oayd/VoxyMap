package com.voxymap;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

public final class ProgressBarOverlay {
    private static final int BAR_WIDTH = 182;
    private static final int BAR_HEIGHT = 5;

    private static final ResourceLocation GREEN_BG = ResourceLocation.withDefaultNamespace("boss_bar/green_background");
    private static final ResourceLocation GREEN_PROG = ResourceLocation.withDefaultNamespace("boss_bar/green_progress");
    private static final ResourceLocation YELLOW_BG = ResourceLocation.withDefaultNamespace("boss_bar/yellow_background");
    private static final ResourceLocation YELLOW_PROG = ResourceLocation.withDefaultNamespace("boss_bar/yellow_progress");

    private ProgressBarOverlay() {}

    public static void render(GuiGraphics g, int screenWidth, boolean onMapScreen) {
        if (!BridgeConfig.get().showProgressBar) return;
        int total = VoxyCacheBackfill.getProgressTotalGroups();
        if (total <= 0) return;

        boolean running = VoxyCacheBackfill.isRunning();
        long finishMs = VoxyCacheBackfill.getProgressFinishMs();
        long now = System.currentTimeMillis();
        if (!running && (finishMs <= 0L || now - finishMs > 4000L)) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) return;
        Font font = mc.font;

        int done = Math.min(total, VoxyCacheBackfill.getProgressDoneGroups());
        int sent = VoxyCacheBackfill.getProgressSentChunks();
        double frac = running ? Math.min(1.0, (double) done / (double) total) : (VoxyCacheBackfill.wasProgressCancelled() ? Math.min(1.0, (double) done / (double) total) : 1.0);
        double pct = frac * 100.0;

        String label;
        ResourceLocation bgSprite;
        ResourceLocation progSprite;
        if (running) {
            long elapsedMs = Math.max(1L, now - VoxyCacheBackfill.getProgressStartMs());
            double rateGroups = (done * 1000.0) / elapsedMs;
            double rateChunks = (sent * 1000.0) / elapsedMs;
            String eta = "";
            if (rateGroups > 0.5 && done > 8) {
                long remSec = (long) Math.ceil((total - done) / rateGroups);
                eta = " | ETA " + formatDuration(remSec);
            }
            label = String.format("Map Fill: %.1f%% (%,d chunks | %,d/s)%s", pct, sent, Math.round(rateChunks), eta);
            bgSprite = GREEN_BG;
            progSprite = GREEN_PROG;
        } else if (VoxyCacheBackfill.wasProgressCancelled()) {
            label = String.format("Map Fill Stopped: %.1f%% (%,d chunks)", pct, sent);
            bgSprite = YELLOW_BG;
            progSprite = YELLOW_PROG;
        } else {
            label = String.format("Map Fill Complete: 100%% (%,d chunks)", sent);
            bgSprite = GREEN_BG;
            progSprite = GREEN_PROG;
        }

        int barX = (screenWidth - BAR_WIDTH) / 2;
        int barY = onMapScreen ? 38 : 18;
        int fillW = Math.max(0, Math.min(BAR_WIDTH, (int) Math.round(BAR_WIDTH * frac)));

        // Vanilla BossBar styling (same as Chunky): crisp boss_bar sprite + centered shadowed white text above
        RenderSystem.enableBlend();
        g.blitSprite(bgSprite, BAR_WIDTH, BAR_HEIGHT, 0, 0, barX, barY, BAR_WIDTH, BAR_HEIGHT);
        if (fillW > 0) {
            g.blitSprite(progSprite, BAR_WIDTH, BAR_HEIGHT, 0, 0, barX, barY, fillW, BAR_HEIGHT);
        }
        g.drawCenteredString(font, label, screenWidth / 2, barY - 9, 0xFFFFFF);
    }

    private static String formatDuration(long sec) {
        if (sec < 60L) return sec + "s";
        long m = sec / 60L;
        long s = sec % 60L;
        if (m < 60L) return m + "m " + s + "s";
        long h = m / 60L;
        m = m % 60L;
        return h + "h " + m + "m";
    }
}
