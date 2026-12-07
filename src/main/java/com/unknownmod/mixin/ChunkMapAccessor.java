package com.unknownmod.mixin;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
    @Invoker("removeEntity")
    void unknownmod$removeEntity(Entity entity);

    @Invoker("addEntity")
    void unknownmod$addEntity(Entity entity);
}
