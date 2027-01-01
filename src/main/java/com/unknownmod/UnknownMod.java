package com.unknownmod;

import com.unknownmod.command.UnknownCommand;
import com.unknownmod.command.PlayersCommand;
import com.unknownmod.config.ConfigManager;
import com.unknownmod.event.PlayerDeathHandler;
import com.unknownmod.state.ServerContextHolder;
import com.unknownmod.state.RevelationManager;
import com.unknownmod.state.IdentityStore;
import com.unknownmod.util.AppearanceSyncManager;
import com.unknownmod.util.ProfileApplier;
import com.unknownmod.worldgen.ChunkOverrideGenerator;
import com.unknownmod.worldgen.ChunkWorldgenManager;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.FriendlyByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerLoginConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerLoginNetworking;
import net.minecraft.network.chat.Component;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import com.unknownmod.state.GhostStateManager;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class UnknownMod implements ModInitializer {
    public static final String MOD_ID = "unknownmod";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static final String VERSION = FabricLoader.getInstance()
            .getModContainer(MOD_ID)
            .map(container -> container.getMetadata().getVersion().getFriendlyString())
            .orElse("unknown");
    public static final Identifier HANDSHAKE_CHANNEL = Identifier.parse("unknownmod:handshake");
    public static final int PROTOCOL_VERSION = 1;

    @Override
    public void onInitialize() {
        LOGGER.info("Unknown Mod is initializing!");
        ConfigManager.load();
        IdentityStore.load();
        ChunkWorldgenManager.load();
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, player, type) -> {
            player.sendSystemMessage(Component.literal("В NO NAME общаются голосом. Используй Voice Chat."), true);
            return false;
        });
        ServerMessageEvents.ALLOW_COMMAND_MESSAGE.register((message, source, type) -> {
            if (!(source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) return true;
            player.sendSystemMessage(Component.literal("Личные сообщения отключены. Используй Voice Chat."), true);
            return false;
        });
        PlayerDeathHandler.register();
        RevelationManager.register();
        AppearanceSyncManager.register();
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            var server = ServerContextHolder.getServer();
            if (server == null) {
                return;
            }

            if (GhostStateManager.getServerState(server).isGhost(newPlayer.getUUID())) {
                GhostStateManager.makeGhost(server, newPlayer);
            } else {
                ProfileApplier.refreshPlayer(server, newPlayer);
            }
        });
        ChunkOverrideGenerator.register();
        ServerLifecycleEvents.SERVER_STARTED.register(GhostStateManager::loadVoiceGhosts);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> GhostStateManager.clearVoiceGhosts());

        // Clean up ServerContextHolder when server stops to prevent stale references on reload
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            IdentityStore.save();
            ServerContextHolder.clearServer();
        });

        // Require mod on client — login handshake
        ServerLoginConnectionEvents.QUERY_START.register((handler, server, sender, synchronizer) -> {
            if (ConfigManager.getConfig().client.required) {
                var payload = FriendlyByteBufs.create();
                payload.writeVarInt(PROTOCOL_VERSION);
                sender.sendPacket(HANDSHAKE_CHANNEL, payload);
            }
        });

        ServerLoginNetworking.registerGlobalReceiver(HANDSHAKE_CHANNEL, (server, handler, understood, buf, synchronizer, responder) -> {
            String username = handler.getUserName();
            boolean bypassed = ConfigManager.isBypassed(username);

            if (ConfigManager.getConfig().client.required && !understood && !bypassed) {
                handler.disconnect(Component.literal("§cThis server requires Unknown Mod to play.\n§7Download: github.com/justcheburek0-design/unknownmod"));
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            UnknownCommand.register(dispatcher);
            PlayersCommand.register(dispatcher);
        });
    }
}
