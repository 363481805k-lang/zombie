package com.example.zombieevolution.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.example.zombieevolution.ZombieLands;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.RandomState;

// Runs before any chunk is generated
@Mixin(ChunkMap.class)
public class ChunkMapMixin {
    @Shadow @Final ServerLevel level;
    @Shadow @Final private RandomState randomState;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void zombieevolution$lands(CallbackInfo info) {
        ZombieLands.activate(level, randomState);
    }
}
