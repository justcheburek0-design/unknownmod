package com.unknownmod.mixin;

import com.unknownmod.config.ConfigManager;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.network.ServerStatusPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.List;
import java.util.Optional;

/**
 * Hides the player list from the server ping response.
 * Intercepts the packet constructor to clear the player sample.
 */
@Mixin(ServerStatusPacketListenerImpl.class)
public class MinecraftServerMixin {

    @ModifyArg(
            method = "handleStatusRequest",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/status/ClientboundStatusResponsePacket;<init>(Lnet/minecraft/network/protocol/status/ServerStatus;)V"),
            index = 0
    )
    private ServerStatus clearPlayerSampleInPing(ServerStatus original) {
        if (original == null) {
            return null;
        }
        ServerStatus.Players oldPlayers = original.players().orElse(null);
        var ping = ConfigManager.getConfig().ping;
        ServerStatus.Players newPlayers = oldPlayers != null
                ? new ServerStatus.Players(
                        Math.max(0, ping.displayedMax),
                        Math.max(0, Math.min(ping.displayedOnline, ping.displayedMax)),
                        ping.hideSample ? List.of() : oldPlayers.sample()
                ) : null;
        return new ServerStatus(
                original.description(),
                Optional.ofNullable(newPlayers),
                original.version(),
                original.favicon(),
                original.enforcesSecureChat()
        );
    }
}
