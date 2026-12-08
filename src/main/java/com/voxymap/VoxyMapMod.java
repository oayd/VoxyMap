package com.voxymap;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = VoxyMapMod.MOD_ID, dist = Dist.CLIENT)
public class VoxyMapMod {
    public static final String MOD_ID = "voxymap";
    public static final Logger LOGGER = LoggerFactory.getLogger("VoxyMap");

    public VoxyMapMod(ModContainer modContainer) {
        BridgeConfig.load();
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, (container, parent) -> new BridgeConfigScreen(parent));
        NeoForge.EVENT_BUS.register(this);
        LOGGER.info("[VoxyMap] Loaded VoxyMap (v1.0.0) [backfillThreads={}, skipAlreadyFilled={}]", BridgeConfig.get().backfillThreads, BridgeConfig.get().skipAlreadyFilled);
    }

    @SubscribeEvent
    public void onClientTick(ClientTickEvent.Post event) {
        VoxyXaeroBridge.tickPump();
    }

    @SubscribeEvent
    public void onRenderFrame(RenderFrameEvent.Post event) {
        VoxyXaeroBridge.renderFramePump();
    }

    @SubscribeEvent
    public void onRenderGui(RenderGuiEvent.Post event) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null || mc.screen != null) return;
        ProgressBarOverlay.render(event.getGuiGraphics(), mc.getWindow().getGuiScaledWidth(), false);
    }

    @SubscribeEvent
    public void onRenderScreen(ScreenEvent.Render.Post event) {
        if (event.getScreen() == null) return;
        String cls = event.getScreen().getClass().getName();
        if (!cls.startsWith("xaero.map.")) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null) return;
        ProgressBarOverlay.render(event.getGuiGraphics(), mc.getWindow().getGuiScaledWidth(), true);
    }

    @SubscribeEvent
    public void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        VoxyCacheBackfill.onWorldUnload();
    }

    @SubscribeEvent
    public void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
            Commands.literal("voxymap")
                .then(Commands.literal("fill")
                    .executes(ctx -> {
                        int r = BridgeConfig.get().defaultFillRadiusChunks;
                        return runFillCommand(ctx.getSource(), r, false);
                    })
                    .then(Commands.literal("force")
                        .executes(ctx -> {
                            int r = BridgeConfig.get().defaultFillRadiusChunks;
                            return runFillCommand(ctx.getSource(), r, true);
                        })
                    )
                    .then(Commands.argument("radiusChunks", IntegerArgumentType.integer(4, 512))
                        .executes(ctx -> {
                            int r = IntegerArgumentType.getInteger(ctx, "radiusChunks");
                            return runFillCommand(ctx.getSource(), r, false);
                        })
                        .then(Commands.literal("force")
                            .executes(ctx -> {
                                int r = IntegerArgumentType.getInteger(ctx, "radiusChunks");
                                return runFillCommand(ctx.getSource(), r, true);
                            })
                        )
                    )
                )
                .then(Commands.literal("stop")
                    .executes(ctx -> {
                        if (VoxyCacheBackfill.stopBackfill()) {
                            ctx.getSource().sendSuccess(() -> Component.literal("[VoxyMap] Stopping active backfill..."), false);
                            return 1;
                        }
                        ctx.getSource().sendFailure(Component.literal("[VoxyMap] No backfill is currently running."));
                        return 0;
                    })
                )
                .then(Commands.literal("reload")
                    .executes(ctx -> {
                        BridgeConfig cfg = BridgeConfig.load();
                        ctx.getSource().sendSuccess(() -> Component.literal("[VoxyMap] Reloaded config/voxymap.json (backfillThreads=" + cfg.backfillThreads + ", maxCoarseLodLevel=" + cfg.maxCoarseLodLevel + ", queueLimit=" + cfg.backfillQueueLimit + ")"), false);
                        return 1;
                    })
                )
                .then(Commands.literal("status")
                    .executes(ctx -> {
                        ctx.getSource().sendSuccess(() -> Component.literal(VoxyXaeroBridge.statusString()), false);
                        return 1;
                    })
                )
        );
    }

    private static int runFillCommand(net.minecraft.commands.CommandSourceStack src, int r, boolean force) {
        int started = VoxyCacheBackfill.startBackfill(r, true, force);
        if (started < 0) {
            src.sendFailure(Component.literal("[VoxyMap] A backfill is already running or Voxy world is not ready yet."));
            return 0;
        }
        String mode = force ? " (forced full rescan)" : (BridgeConfig.get().skipAlreadyFilled ? " (skipping already mapped chunks)" : "");
        src.sendSuccess(() -> Component.literal("[VoxyMap] Backfilling cached Voxy LODs within " + r + " chunks (" + (r * 16) + " blocks) using " + BridgeConfig.get().backfillThreads + " thread(s)" + mode + "..."), false);
        return 1;
    }
}
