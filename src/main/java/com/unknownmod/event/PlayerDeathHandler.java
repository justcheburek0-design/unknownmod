package com.unknownmod.event;

import com.unknownmod.state.GhostStateManager;
import com.unknownmod.state.IdentityStore;
import com.unknownmod.state.RevelationManager;
import com.unknownmod.state.RevelationStateManager;
import com.unknownmod.config.ConfigManager;
import net.minecraft.network.chat.Component;
import com.unknownmod.state.ServerContextHolder;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PlayerDeathHandler {
    private static final long PLAYER_PARTICIPATION_WINDOW_MS = 15_000L;

    private static final Set<UUID> processedDeaths = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, PlayerParticipation> recentPlayerParticipation = new ConcurrentHashMap<>();

    public static void register() {
        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register(PlayerDeathHandler::handleDirectKill);
        ServerLivingEntityEvents.AFTER_DAMAGE.register(PlayerDeathHandler::trackDamage);
        ServerLivingEntityEvents.AFTER_DEATH.register(PlayerDeathHandler::handleDeath);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            processedDeaths.clear();
            pruneParticipation(System.currentTimeMillis());
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            processedDeaths.clear();
            recentPlayerParticipation.clear();
        });
    }

    private static void handleDirectKill(ServerLevel world, Entity entity, LivingEntity killedEntity, DamageSource damageSource) {
        if (!(entity instanceof ServerPlayer killer) || !(killedEntity instanceof ServerPlayer victim)) {
            return;
        }

        MinecraftServer server = world.getServer();
        if (server == null) {
            return;
        }

        processDeath(server, victim, killer, damageSource);
    }

    private static void trackDamage(LivingEntity entity, DamageSource damageSource, float dealtDamage, float takenDamage, boolean blocked) {
        if (!(entity instanceof ServerPlayer victim)) {
            return;
        }

        ServerPlayer player = resolvePlayerParticipant(damageSource);
        if (player == null || blocked || takenDamage <= 0 || player.getUUID().equals(victim.getUUID())) {
            return;
        }

        recentPlayerParticipation.put(victim.getUUID(), new PlayerParticipation(
                player.getUUID(),
                isRenamedWeaponKill(damageSource, victim),
                System.currentTimeMillis()
        ));
    }

    private static void handleDeath(LivingEntity entity, DamageSource damageSource) {
        if (!(entity instanceof ServerPlayer victim)) {
            return;
        }

        MinecraftServer server = ServerContextHolder.getServer();
        if (server == null) {
            return;
        }

        processDeath(server, victim, resolvePlayerParticipant(damageSource), damageSource);
    }

    private static void processDeath(MinecraftServer server, ServerPlayer victim, ServerPlayer directParticipant, DamageSource damageSource) {
        UUID victimUuid = victim.getUUID();
        if (!processedDeaths.add(victimUuid)) {
            return;
        }

        long now = System.currentTimeMillis();
        PlayerParticipation last = recentPlayerParticipation.remove(victimUuid);
        if (GhostStateManager.getServerState(server).isGhost(victimUuid)) return;
        var reveal = RevelationStateManager.getServerState(server).getActiveReveal(victimUuid);
        boolean exposed = reveal.filter(entry -> !entry.isPaused() && entry.getRemainingMillis(now) > 0).isPresent();
        boolean direct = directParticipant != null;
        boolean recent = last != null && now - last.timestamp() <= PLAYER_PARTICIPATION_WINDOW_MS;
        boolean named = direct ? isRenamedWeaponKill(damageSource, victim) : recent && last.named();
        UUID attacker = direct ? directParticipant.getUUID() : recent ? last.playerUuid() : null;
        if (!EliminationRules.eliminated(victimUuid, attacker, exposed, named)) return;

        if (exposed) {
            RevelationManager.eliminateReveal(server, victim, ConfigManager.getConfig().anonymous.name);
        } else {
            RevelationManager.clearRevealIfMatches(server, victimUuid);
        }
        GhostStateManager.makeGhost(server, victim);
        summonCosmeticLightning(victim);
        victim.sendSystemMessage(Component.literal(exposed
                ? "Охота окончена. Ты выбыл из эксперимента и теперь можешь только наблюдать."
                : "Твоё имя угадали. Ты выбыл из эксперимента и теперь можешь только наблюдать."));
    }

    private static ServerPlayer resolvePlayerParticipant(DamageSource damageSource) {
        return damageSource.getEntity() instanceof ServerPlayer player ? player : null;
    }

    private static boolean isRenamedWeaponKill(DamageSource damageSource, ServerPlayer victim) {
        ItemStack weapon = damageSource.getWeaponItem();
        if (weapon == null || weapon.isEmpty() || !weapon.has(DataComponents.CUSTOM_NAME)) {
            return false;
        }

        return IdentityStore.getOriginalName(victim.getUUID())
                .map(name -> EliminationRules.matches(weapon.getHoverName().getString(), name))
                .orElse(false);
    }

    private static void summonCosmeticLightning(ServerPlayer victim) {
        ServerLevel world = (ServerLevel) victim.level();
        if (world == null) {
            return;
        }

        LightningBolt lightning = new LightningBolt(EntityType.LIGHTNING_BOLT, world);
        lightning.setVisualOnly(true);
        lightning.setPos(victim.getX(), victim.getY(), victim.getZ());
        world.addFreshEntity(lightning);
    }

    private static void pruneParticipation(long now) {
        recentPlayerParticipation.entrySet().removeIf(entry -> (now - entry.getValue().timestamp()) > PLAYER_PARTICIPATION_WINDOW_MS);
    }

    private record PlayerParticipation(UUID playerUuid, boolean named, long timestamp) {
    }
}