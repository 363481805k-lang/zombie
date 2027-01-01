package com.example.zombieevolution;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ThrownPotion;
import net.minecraft.world.item.alchemy.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

// The land rots further every stage. Light holds it back; fire and water bottles clear it
final class ZombieInfection {
    private static final String HOP = "fireHop"; // how many zombies the flames have jumped through
    private static final int LAST_HOP = 3;

    static void register() {
        ZombiePlaced.register();
        NeoForge.EVENT_BUS.addListener(ZombieInfection::tick);
        NeoForge.EVENT_BUS.addListener(ZombieInfection::splash);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGH, ZombieInfection::kindle);
        NeoForge.EVENT_BUS.addListener(ZombieInfection::scorch);
        NeoForge.EVENT_BUS.addListener(ZombieInfection::coat);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, ZombieInfection::blazeHit);
    }

    private static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % 20 != 0) return;
        int stage = ZombieStages.stage(server);
        ServerLevel level = server.overworld();
        if (stage <= 0 || ZombieBoss.defeated(level)) return; // his death ends the infection for good
        for (var player : level.players()) {
            if (player.isSpectator()) continue;
            var under = level.getBlockState(player.getOnPos());
            if (stage >= 3 && !player.isCreative() && under.is(ZombieBlocks.ROT_MOSS.get())) {
                player.addEffect(new MobEffectInstance(MobEffects.HUNGER, 100));
                if (stage >= 7) player.addEffect(new MobEffectInstance(MobEffects.POISON, 60));
            }
            var random = level.random;
            int attempts = Math.min(stage, 10) * 40;
            if (ZombieBoss.alive()) attempts = attempts * 135 / 100; // 35% faster while the Titan lives
            for (int i = 0; i < attempts; i++) {
                int x = player.getBlockX() + random.nextInt(97) - 48;
                int z = player.getBlockZ() + random.nextInt(97) - 48;
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                BlockPos pos = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1, z);
                BlockState ground = level.getBlockState(pos);
                if (!(ground.is(BlockTags.DIRT) || ground.is(BlockTags.SAND)) || ground.is(ZombieBlocks.ROT_MOSS.get())) continue;
                if (ZombiePlaced.is(level, pos)) continue; // player builds stay clean
                if (level.getBrightness(LightLayer.BLOCK, pos.above()) >= 10) continue; // light keeps it out
                boolean touching = BlockPos.betweenClosedStream(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))
                        .anyMatch(p -> level.getBlockState(p).is(ZombieBlocks.ROT_MOSS.get()));
                if (!touching && random.nextInt(4000) >= stage) continue; // now and then a new outbreak
                level.setBlockAndUpdate(pos, ZombieBlocks.ROT_MOSS.get().defaultBlockState());
                if (stage >= 4 && level.getBlockState(pos.above()).isAir() && random.nextInt(14) == 0) {
                    var plant = (stage >= 7 && random.nextBoolean() ? ZombieBlocks.BLOOM.get() : ZombieBlocks.LITTER.get())
                            .defaultBlockState();
                    if (plant.canSurvive(level, pos.above())) level.setBlockAndUpdate(pos.above(), plant);
                }
            }
        }
    }

    // Marks real fire so daylight doesn't put it out, and lets it jump through a crowd
    private static void kindle(net.neoforged.neoforge.event.tick.EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie) || !(zombie.level() instanceof ServerLevel level)
                || ZombieBoss.isBoss(zombie)) return;
        var data = zombie.getPersistentData();
        boolean inFire = level.getBlockStatesIfLoaded(zombie.getBoundingBox()).anyMatch(s -> s.is(BlockTags.FIRE));
        if (inFire || zombie.isInLava() || zombie.isOnFire() && zombie.getLastHurtByMob() instanceof Player) {
            data.putBoolean("realFire", true);
            // touching flames is full strength again; fire caught from another zombie stays weak
            if (inFire || zombie.isInLava()) data.putInt(HOP, 0);
            if (inFire) zombie.igniteForSeconds(12);
        } else if (!zombie.isOnFire()) {
            data.remove("realFire");
            data.remove(HOP);
            data.remove(BLAZE);
        }
        if (data.getBoolean("realFire") && zombie.isOnFire() && zombie.tickCount % 10 == 0 && data.getInt(HOP) < LAST_HOP) {
            int hop = data.getInt(HOP) + 1;
            for (Zombie other : level.getEntitiesOfClass(Zombie.class, zombie.getBoundingBox().inflate(1.5))) {
                if (other == zombie || other.isOnFire() || ZombieBoss.isBoss(other)) continue;
                other.getPersistentData().putBoolean("realFire", true);
                other.getPersistentData().putInt(HOP, hop);
                other.igniteForSeconds(8 - 2 * hop); // 6, 4, then 2 seconds
            }
        }
    }

    private static void scorch(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof Zombie zombie && !ZombieBoss.isBoss(zombie)
                && event.getSource().is(net.minecraft.tags.DamageTypeTags.IS_FIRE)) {
            // 2x from the source, then 1.5x, 1x and 0.5x with each jump
            event.setAmount(event.getAmount() * (2 - 0.5F * zombie.getPersistentData().getInt(HOP))
                    * blazeBonus(zombie));
        }
    }

    // ---- Blaze powder coating: combine a weapon with blaze powder on an anvil, up to three times ----

    static final String BLAZE = "bloomBlaze";
    private static final int MAX_COATS = 3;

    static int coats(net.minecraft.world.item.ItemStack weapon) {
        if (weapon == null) return 0;
        return weapon.getOrDefault(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY)
                .copyTag().getInt(BLAZE);
    }

    // Fire does 25% more damage for each coat on the weapon that lit it
    static float blazeBonus(Zombie zombie) {
        return 1 + 0.25F * zombie.getPersistentData().getInt(BLAZE);
    }

    private static void coat(net.neoforged.neoforge.event.AnvilUpdateEvent event) {
        var weapon = event.getLeft();
        var item = weapon.getItem();
        if (!event.getRight().is(net.minecraft.world.item.Items.BLAZE_POWDER)
                || !(item instanceof net.minecraft.world.item.SwordItem || item instanceof net.minecraft.world.item.AxeItem
                || item instanceof net.minecraft.world.item.BowItem || item instanceof net.minecraft.world.item.CrossbowItem)
                || coats(weapon) >= MAX_COATS) return;
        int next = coats(weapon) + 1;
        var coated = weapon.copy();
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA, coated,
                tag -> tag.putInt(BLAZE, next));
        coated.set(DataComponents.LORE, new net.minecraft.world.item.component.ItemLore(java.util.List.of(
                net.minecraft.network.chat.Component.literal("Blaze coated " + "I".repeat(next))
                        .withStyle(net.minecraft.ChatFormatting.GOLD))));
        event.setOutput(coated);
        event.setMaterialCost(1);
        event.setCost(2);
    }

    // A coated weapon sets zombies alight by itself, for longer with each coat
    private static void blazeHit(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof Zombie zombie) || zombie.level().isClientSide()
                || ZombieBoss.isBoss(zombie)) return; // the Titan still needs Fire Aspect or Flame
        var direct = event.getSource().getDirectEntity();
        int coats = 0;
        if (direct instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow) {
            coats = coats(arrow.getWeaponItem());
        } else if (direct instanceof net.minecraft.world.entity.LivingEntity attacker
                && direct == event.getSource().getEntity() && attacker instanceof Player) {
            coats = coats(attacker.getMainHandItem());
        }
        if (coats == 0) return;
        var data = zombie.getPersistentData();
        data.putInt(BLAZE, coats);
        data.putInt(HOP, 0);
        data.putBoolean("realFire", true);
        zombie.igniteForSeconds(8 + 3 * coats);
    }

    private static void splash(ProjectileImpactEvent event) {
        if (event.getProjectile() instanceof ThrownPotion potion && potion.level() instanceof ServerLevel level
                && potion.getItem().getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.WATER)) {
            cleanse(level, BlockPos.containing(event.getRayTraceResult().getLocation()), 3);
        }
    }

    // Burnt rot turns to dirt, and the flames jump to nearby rot
    static void burn(ServerLevel level, BlockPos pos) {
        level.setBlockAndUpdate(pos, Blocks.DIRT.defaultBlockState());
        for (BlockPos next : BlockPos.betweenClosed(pos.offset(-2, -1, -2), pos.offset(2, 1, 2))) {
            if (!level.getBlockState(next).is(ZombieBlocks.ROT_MOSS.get()) || level.random.nextFloat() > 0.6F) continue;
            var above = level.getBlockState(next.above());
            if (above.isAir() || above.is(ZombieBlocks.BLOOM.get()) || above.is(ZombieBlocks.LITTER.get())) {
                level.setBlockAndUpdate(next.above(), Blocks.FIRE.defaultBlockState());
            }
        }
    }

    static void cleanse(ServerLevel level, BlockPos center, int radius) {
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -3, -radius), center.offset(radius, 3, radius))) {
            var state = level.getBlockState(pos);
            if (state.is(ZombieBlocks.ROT_MOSS.get())) level.setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState());
            else if (state.is(ZombieBlocks.BLOOM.get()) || state.is(ZombieBlocks.LITTER.get())
                    || state.is(ZombieBlocks.VINE.get())) level.removeBlock(pos, false);
        }
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, center.getX() + 0.5, center.getY() + 1.2, center.getZ() + 0.5,
                60, radius / 2.0, 0.5, radius / 2.0, 0);
        level.playSound(null, center, SoundEvents.BREWING_STAND_BREW, SoundSource.BLOCKS, 1, 1.4F);
    }
}
