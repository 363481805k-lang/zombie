package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.Vec3;

// At 75%, 50% and 25% health, three Heart Blooms sprout and heal the boss until they are broken
class ZombieBossHearts {
    private static final String STAGE = "bloomHeartStage", HEARTS = "bloomHearts";
    private static final float[] THRESHOLDS = {0.75F, 0.5F, 0.25F};
    private static final float HEAL = 2; // health per second from each one

    // Called every tick while the boss is fighting
    static void tick(ServerLevel level, Zombie boss) {
        if (boss.tickCount % 5 != 0) return;
        Vec3 at = boss.position();
        var data = boss.getPersistentData();
        int stage = data.getInt(STAGE);
        if (stage < THRESHOLDS.length && ZombiePhase.health(boss) <= THRESHOLDS[stage]) {
            data.putInt(STAGE, stage + 1);
            sprout(level, boss);
        }

        long[] saved = data.getLongArray(HEARTS);
        if (saved.length == 0) return;
        List<Long> standing = new ArrayList<>();
        for (long packed : saved) {
            BlockPos pos = BlockPos.of(packed);
            if (!level.hasChunkAt(pos) || level.getBlockState(pos).is(ZombieBlocks.LANTERN.get())) {
                standing.add(packed);
                Vec3 from = Vec3.atCenterOf(pos), to = at.add(0, 3.5, 0);
                for (double t = (boss.tickCount % 20) / 80.0; t < 1; t += 0.25) { // life flowing to him
                    Vec3 p = from.lerp(to, t);
                    level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.x, p.y, p.z, 2, 0.1, 0.1, 0.1, 0);
                }
                level.sendParticles(ParticleTypes.HEART, from.x, from.y + 1, from.z, 1, 0.2, 0.2, 0.2, 0);
            } else {
                sound(level, Vec3.atCenterOf(pos), SoundEvents.WARDEN_HURT, 2.0F, 1.4F);
                tell(level, boss, saved.length == 1 ? "The last Heart Bloom is destroyed!" : "A Heart Bloom is destroyed!");
            }
        }
        if (standing.size() != saved.length) data.putLongArray(HEARTS, standing.stream().mapToLong(Long::longValue).toArray());

        // once a second; never heals back past the point where they sprouted
        float cap = boss.getMaxHealth() * THRESHOLDS[Math.max(0, data.getInt(STAGE) - 1)];
        if (boss.tickCount % 20 == 0 && boss.getHealth() < cap) {
            boss.setHealth(Math.min(cap, boss.getHealth() + HEAL * ZombieBoss.TOUGHNESS * standing.size()));
        }
    }

    private static void sprout(ServerLevel level, Zombie boss) {
        remove(level, boss); // any left over from the last time
        BlockPos arena = level == level.getServer().overworld() ? ZombieBoss.arenaCenter(level) : null;
        Vec3 middle = arena != null && arena.getCenter().distanceTo(boss.position()) < 40
                ? Vec3.atBottomCenterOf(arena) : boss.position();
        List<Long> placed = new ArrayList<>();
        double turn = level.random.nextDouble() * Math.PI * 2;
        for (int tries = 0; tries < 30 && placed.size() < 3; tries++) {
            double a = turn + tries * Math.PI * 2 / 3 + (tries / 3) * 0.4;
            BlockPos pos = ZombieBossAttacks.floor(level,
                    BlockPos.containing(middle.add(Math.cos(a) * 14, 0, Math.sin(a) * 14)));
            if (pos == null || !level.getBlockState(pos).canBeReplaced()) continue;
            level.setBlock(pos, ZombieBlocks.LANTERN.get().defaultBlockState(), 3);
            level.sendParticles(ParticleTypes.EXPLOSION, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5,
                    5, 0.6, 0.6, 0.6, 0);
            placed.add(pos.asLong());
        }
        if (placed.isEmpty()) return;
        boss.getPersistentData().putLongArray(HEARTS, placed.stream().mapToLong(Long::longValue).toArray());
        sound(level, boss.position(), SoundEvents.WARDEN_ROAR, 4.0F, 0.7F);
        tell(level, boss, "Heart Blooms are healing The OverGrowth! Break the glowing lanterns!");
    }

    static void remove(ServerLevel level, Zombie boss) {
        for (long packed : boss.getPersistentData().getLongArray(HEARTS)) {
            BlockPos pos = BlockPos.of(packed);
            if (level.getBlockState(pos).is(ZombieBlocks.LANTERN.get())) level.removeBlock(pos, false);
        }
        boss.getPersistentData().remove(HEARTS);
    }

    private static void tell(ServerLevel level, Zombie boss, String text) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceTo(boss) < 64) player.displayClientMessage(Component.literal(text), false);
        }
    }

    private static void sound(ServerLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.HOSTILE, volume, pitch);
    }
}
