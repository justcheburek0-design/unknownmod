package com.unknownmod.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.unknownmod.config.ConfigManager;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayer.class)
public abstract class DeathMessageMixin {
    // Vanilla embeds the custom weapon name and hover data in both the death screen and chat.
    @ModifyExpressionValue(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/damagesource/CombatTracker;getDeathMessage()Lnet/minecraft/network/chat/Component;"))
    private Component unknownmod$hideWeaponName(Component original, DamageSource source) {
        if (!(source.getEntity() instanceof ServerPlayer)) return original;
        ItemStack weapon = source.getWeaponItem();
        if (weapon == null || !weapon.has(DataComponents.CUSTOM_NAME)) return original;
        Component anonymous = Component.literal(ConfigManager.getConfig().anonymous.name);
        return Component.translatable("death.attack.player", anonymous, anonymous);
    }
}
