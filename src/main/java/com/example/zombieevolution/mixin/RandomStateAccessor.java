package com.example.zombieevolution.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;

@Mixin(RandomState.class)
public interface RandomStateAccessor {
    @Mutable @Accessor("router")
    void zombieevolution$setRouter(NoiseRouter router);
}
