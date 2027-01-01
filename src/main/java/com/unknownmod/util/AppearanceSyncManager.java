package com.unknownmod.util;

import com.unknownmod.mixin.ChunkMapAccessor;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

public final class AppearanceSyncManager {
    private static final ConcurrentLinkedQueue<UUID> PENDING_PLAYER_INFO_SYNC = new ConcurrentLinkedQueue<>();

    private AppearanceSyncManager() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(AppearanceSyncManager::onServerTick);
    }

    public static void syncAllOnline(MinecraftServer server) {
        if (server == null) {
            return;
        }

        RevealGlowManager.syncPlayerVisibility(server);
        refreshPlayerInfo(server, server.getPlayerList().getPlayers());
    }

    public static void syncPlayer(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) {
            return;
        }

        RevealGlowManager.syncPlayerVisibility(server);
        refreshPlayerInfo(server, List.of(player));
    }

    public static void queuePlayerInfoSync(ServerPlayer player) {
        if (player != null) {
            PENDING_PLAYER_INFO_SYNC.add(player.getUUID());
        }
    }

    private static void refreshPlayerInfo(MinecraftServer server, Collection<ServerPlayer> players) {
        if (players == null || players.isEmpty()) {
            return;
        }

        List<UUID> uuids = players.stream()
                .map(ServerPlayer::getUUID)
                .toList();

        // Vanilla caches PlayerInfo inside an already-created player entity. Re-track
        // changed entities around the profile replacement so name and skin are rebuilt.
        for (ServerPlayer player : players) {
            ChunkMapAccessor chunkMap = (ChunkMapAccessor) player.level().getChunkSource().chunkMap;
            chunkMap.unknownmod$removeEntity(player);
        }
        server.getPlayerList().broadcastAll(new ClientboundPlayerInfoRemovePacket(uuids));
        server.getPlayerList().broadcastAll(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(players));
        for (ServerPlayer player : players) {
            ChunkMapAccessor chunkMap = (ChunkMapAccessor) player.level().getChunkSource().chunkMap;
            chunkMap.unknownmod$addEntity(player);
        }
    }

    private static void onServerTick(MinecraftServer server) {
        UUID uuid;
        List<UUID> drainedPlayers = new ArrayList<>();
        while ((uuid = PENDING_PLAYER_INFO_SYNC.poll()) != null) {
            drainedPlayers.add(uuid);
        }

        for (UUID pendingUuid : drainedPlayers) {
            ServerPlayer player = server.getPlayerList().getPlayer(pendingUuid);
            if (player != null) {
                syncPlayer(server, player);
            }
        }
    }
}