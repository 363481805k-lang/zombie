package com.example.zombieevolution;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.server.level.*;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

// Melee, ground vines and zombie variants
final class ZombieExtras {
    private static final String SWING = "bloomSwing", PART = "bloomSweepPart";

    static void register() {
        NeoForge.EVENT_BUS.addListener(ZombieExtras::tick);
        NeoForge.EVENT_BUS.addListener(ZombieExtras::join);
    }

    private static void join(EntityJoinLevelEvent event) {
        if (event.getEntity().getTags().contains(PART) && event.loadedFromDisk()) event.setCanceled(true);
        if (event.loadedFromDisk() || !(event.getEntity() instanceof Zombie z) || event.getLevel().isClientSide
                || z.getType() != EntityType.ZOMBIE || ZombieBoss.isBoss(z)) return;
        int roll = z.getRandom().nextInt(10);
        if (roll == 0) variant(z, 1.35, 40, 0.19);       // brute
        else if (roll == 1) variant(z, 0.85, 14, 0.31);  // runner
        else if (roll == 2) variant(z, 1.12, 24, 0.25);  // lanky
    }

    private static void variant(Zombie z, double scale, double health, double speed) {
        z.getAttribute(Attributes.SCALE).setBaseValue(scale);
        z.getAttribute(Attributes.MAX_HEALTH).setBaseValue(health);
        z.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(speed);
        z.setHealth((float) health);
    }

    private static void tick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie boss) || !(boss.level() instanceof ServerLevel level)
                || !ZombieBoss.isBoss(boss) || !boss.isAlive()) return;
        var data = boss.getPersistentData();
        if (!data.getBoolean("bloomPurged")) { // his arrival kills every other zombie, once
            data.putBoolean("bloomPurged", true);
            level.getEntities(EntityType.ZOMBIE, z -> z != boss && z.isAlive() && !ZombieBoss.isBoss(z))
                    .forEach(LivingEntity::kill);
        }
        long now = level.getGameTime();
        if (data.contains("bloomBurrow")) { // saved while burrowed by an older version: bring him back up
            data.remove("bloomBurrow");
            boss.setInvisible(false);
            boss.setNoAi(false);
            boss.setInvulnerable(false);
        }
        if (boss.isNoAi()) return;
        List<ServerPlayer> players = level.players().stream()
                .filter(p -> ZombieBossAttacks.fair(p) && p.distanceTo(boss) < 32).toList();
        if (players.isEmpty()) return;
        if (boss.tickCount % 20 == 0) grow(level, boss);
        // Melee: a short wind-up, then a wide claw swipe
        long swing = data.getLong(SWING);
        if (now >= swing + 30 && players.stream().anyMatch(p -> p.distanceTo(boss) < 4.5)) {
            data.putLong(SWING, now);
            boss.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
            play(level, boss.position(), SoundEvents.RAVAGER_ATTACK, 0.6F);
        } else if (swing > 0 && now == swing + 10) {
            Vec3 look = Vec3.directionFromRotation(0, boss.yBodyRot);
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, boss.getX() + look.x * 3, boss.getY() + 1.5,
                    boss.getZ() + look.z * 3, 12, 1.5, 0.5, 1.5, 0);
            for (ServerPlayer p : players) {
                Vec3 to = p.position().subtract(boss.position()).multiply(1, 0, 1);
                if (to.length() < 5.5 && to.normalize().dot(look) > 0.2
                        && p.hurt(level.damageSources().mobAttack(boss), 11 * ZombiePhase.damage(boss))) {
                    p.knockback(1.6, -to.x, -to.z);
                    p.hurtMarked = true;
                }
            }
        }
    }

    // More damage, more vines; green, then withered, then charred
    private static void grow(ServerLevel level, Zombie boss) {
        float lost = 1 - boss.getHealth() / boss.getMaxHealth();
        int stage = ZombiePhase.burnt(boss) ? 2 : lost > 0.3F ? 1 : 0;
        int count = 0;
        for (BlockPos pos : BlockPos.betweenClosed(boss.blockPosition().offset(-18, -3, -18),
                boss.blockPosition().offset(18, 3, 18))) {
            var block = level.getBlockState(pos).getBlock();
            for (int i = 0; i < 3; i++) if (block == ZombieBlocks.GROUND_VINES.get(i).get()) {
                count++;
                if (i < stage) level.setBlockAndUpdate(pos, ZombieBlocks.GROUND_VINES.get(stage).get().defaultBlockState());
            }
        }
        for (int tries = 0, wanted = Math.min(6, (int) (lost * 160) - count); wanted > 0 && tries < 40; tries++) {
            BlockPos pos = ZombieBossAttacks.floor(level, boss.blockPosition().offset(
                    level.random.nextInt(33) - 16, 0, level.random.nextInt(33) - 16));
            if (pos == null || !level.getBlockState(pos).isAir()) continue;
            level.setBlockAndUpdate(pos, ZombieBlocks.GROUND_VINES.get(stage).get().defaultBlockState());
            wanted--;
        }
    }

    static void clean(ServerLevel level, Zombie boss) {
        for (BlockPos pos : BlockPos.betweenClosed(boss.blockPosition().offset(-58, -6, -58),
                boss.blockPosition().offset(58, 6, 58))) {
            var block = level.getBlockState(pos).getBlock();
            if (ZombieBlocks.GROUND_VINES.stream().anyMatch(v -> v.get() == block)) level.removeBlock(pos, false);
        }
    }

    private static void play(ServerLevel level, Vec3 at, SoundEvent sound, float pitch) {
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.HOSTILE, 3, pitch);
    }
}
