package com.unknownmod.state;

import net.minecraft.server.MinecraftServer;

import java.util.UUID;

/** Single read API for the experiment state without changing reveal selection rules. */
public final class PlayerStateService {
    public enum State {
        HIDDEN,
        REVEALED,
        GHOST
    }

    private PlayerStateService() {
    }

    public static State get(MinecraftServer server, UUID uuid) {
        if (server == null || uuid == null) {
            return State.HIDDEN;
        }
        if (GhostStateManager.getServerState(server).isGhost(uuid)) {
            return State.GHOST;
        }
        if (RevelationManager.isRevealed(server, uuid)) {
            return State.REVEALED;
        }
        return State.HIDDEN;
    }
}
