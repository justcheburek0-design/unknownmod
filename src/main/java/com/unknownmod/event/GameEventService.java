package com.unknownmod.event;

import com.unknownmod.config.ConfigManager;
import com.unknownmod.config.UnknownConfig;
import com.unknownmod.state.IdentityStore;
import com.unknownmod.state.ServerContextHolder;
import com.unknownmod.util.MessageFormatter;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Centralized notifications and audit history for player-facing game events. */
public final class GameEventService {
    private static final GameEventLog LOG = new GameEventLog(256);

    private GameEventService() {}

    public static void register() {
        ServerPlayerEvents.JOIN.register(GameEventService::onJoin);
        ServerPlayerEvents.LEAVE.register(GameEventService::onLeave);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> LOG.clear());
    }

    public static GameEventLog log() { return LOG; }

    public static void revealStarted(MinecraftServer server, String player) {
        announce(server, "reveal_start", player, ConfigManager.getConfig().messages.revealStarted);
    }

    public static void revealEnded(MinecraftServer server, String player) {
        announce(server, "reveal_end", player, ConfigManager.getConfig().messages.revealEnded);
    }

    public static void death(MinecraftServer server, String player, String killer) {
        announce(server, "death", player, ConfigManager.getConfig().messages.death, "killer", killer);
    }

    public static void ghost(MinecraftServer server, String player) {
        announce(server, "ghost", player, ConfigManager.getConfig().messages.ghost);
    }

    private static void onJoin(ServerPlayer player) {
        announce(ServerContextHolder.getServer(), "join", displayName(player), ConfigManager.getConfig().messages.joined);
    }

    private static void onLeave(ServerPlayer player) {
        announce(ServerContextHolder.getServer(), "leave", displayName(player), ConfigManager.getConfig().messages.left);
    }

    private static String displayName(ServerPlayer player) {
        return IdentityStore.getOriginalName(player.getUUID()).orElse(player.getName().getString());
    }

    private static void announce(MinecraftServer server, String type, String subject, String template, Object... extra) {
        if (server == null || template == null || template.isBlank()) return;
        Object[] args = new Object[2 + extra.length];
        args[0] = "player";
        args[1] = subject;
        System.arraycopy(extra, 0, args, 2, extra.length);
        Component message = MessageFormatter.format(template, args);
        server.getPlayerList().broadcastSystemMessage(message, false);
        LOG.append(System.currentTimeMillis(), type, subject, message.getString());
    }
}
