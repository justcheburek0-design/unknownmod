package com.unknownmod.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientLoginNetworking;
import net.fabricmc.fabric.api.networking.v1.FriendlyByteBufs;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;

public class UnknownModClient implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("unknownmod");

    @Override
    public void onInitializeClient() {
        LOGGER.info("Unknown Mod client initialized.");

        // Respond to server handshake — required mod enforcement
        Identifier channel = Identifier.parse("unknownmod:handshake");
        ClientLoginNetworking.registerGlobalReceiver(channel, (client, handler, buf, responder) ->
            CompletableFuture.completedFuture(FriendlyByteBufs.empty())
        );
    }
}
