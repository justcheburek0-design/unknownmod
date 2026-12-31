package com.unknownmod.util;

import com.mojang.datafixers.util.Pair;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

public final class PublicItems {
    private PublicItems() {}

    // Hide guesses as well as hits: selective redaction would confirm a player's name.
    // Never edit the authoritative stack or the owner's inventory packets.
    private static ItemStack withoutName(ItemStack stack) {
        ItemStack copy = stack.copy();
        copy.remove(DataComponents.CUSTOM_NAME);
        return copy;
    }

    public static ClientboundSetEquipmentPacket mask(ClientboundSetEquipmentPacket packet) {
        List<Pair<EquipmentSlot, ItemStack>> slots = null;
        for (int i = 0; i < packet.getSlots().size(); i++) {
            var entry = packet.getSlots().get(i);
            if (!entry.getSecond().has(DataComponents.CUSTOM_NAME)) continue;
            if (slots == null) slots = new ArrayList<>(packet.getSlots());
            slots.set(i, Pair.of(entry.getFirst(), withoutName(entry.getSecond())));
        }
        return slots == null ? packet : new ClientboundSetEquipmentPacket(packet.getEntity(), slots);
    }

    public static ClientboundSetEntityDataPacket mask(ClientboundSetEntityDataPacket packet) {
        List<SynchedEntityData.DataValue<?>> values = null;
        for (int i = 0; i < packet.packedItems().size(); i++) {
            var entry = packet.packedItems().get(i);
            if (entry.serializer() != EntityDataSerializers.ITEM_STACK
                    || !(entry.value() instanceof ItemStack stack) || !stack.has(DataComponents.CUSTOM_NAME)) continue;
            if (values == null) values = new ArrayList<>(packet.packedItems());
            values.set(i, new SynchedEntityData.DataValue<>(entry.id(), EntityDataSerializers.ITEM_STACK, withoutName(stack)));
        }
        return values == null ? packet : new ClientboundSetEntityDataPacket(packet.id(), values);
    }
}
