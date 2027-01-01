package com.example.zombieevolution.mixin;

import java.util.Set;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.example.zombieevolution.ZombieLands;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;

// Without this the new biomes would get no flowers or mushrooms
@Mixin(BiomeSource.class)
public class BiomeSourceMixin {
    @Inject(method = "possibleBiomes", at = @At("RETURN"), cancellable = true)
    private void zombieevolution$possible(CallbackInfoReturnable<Set<Holder<Biome>>> info) {
        info.setReturnValue(ZombieLands.possible(this, info.getReturnValue()));
    }
}
