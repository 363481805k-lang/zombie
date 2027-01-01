package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.network.PacketDistributor;

// At 75%, 50% and 25% health, three Heart Blooms are held up by vines and heal the boss until they are broken
class ZombieBossHearts {
    private static final String STAGE = "bloomHeartStage", HEARTS = "bloomHearts";
    private static final String FALLEN = "bloomFallenHearts";
    private static final int HEIGHT = 3; // how high the vine holds a heart
    private static final float[] THRESHOLDS = {0.75F, 0.5F, 0.25F};
    private static final float HEAL = 2; // health per second from each one

    static void register() {
        NeoForge.EVENT_BUS.addListener(ZombieBossHearts::guard);
    }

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

        long[] held = data.getLongArray(HEARTS), dropped = data.getLongArray(FALLEN);
        if (held.length + dropped.length == 0) return;
        List<Long> onVines = new ArrayList<>(), onFloor = new ArrayList<>();
        for (long packed : dropped) onFloor.add(packed);
        int destroyed = 0;

        for (long packed : held) {
            BlockPos pos = BlockPos.of(packed);
            if (!level.hasChunkAt(pos)) {
                onVines.add(packed);
            } else if (!level.getBlockState(pos).is(ZombieBlocks.LANTERN.get())) {
                clearVine(level, pos);
                destroyed++;
            } else if (whole(level, pos)) {
                onVines.add(packed);
                Vec3 middle = Vec3.atCenterOf(pos);
                PacketDistributor.sendToPlayersTrackingEntity(boss, new ZombieBossAttacks.Vine(boss.getId(), -1,
                        ZombieBossAttacks.HEART * 10, middle.x, middle.y, middle.z));
                life(level, boss, pos);
            } else { // the vine was cut: the heart drops
                clearVine(level, pos);
                FallingBlockEntity.fall(level, pos, ZombieBlocks.LANTERN.get().defaultBlockState());
                onFloor.add(pos.below(HEIGHT).asLong());
                sound(level, Vec3.atCenterOf(pos), SoundEvents.ROOTED_DIRT_BREAK, 3.0F, 0.6F);
                tell(level, boss, "The vine is cut! Smash the fallen heart!");
            }
        }
        for (long packed : dropped) {
            BlockPos pos = BlockPos.of(packed);
            if (!level.hasChunkAt(pos)) continue;
            if (level.getBlockState(pos).is(ZombieBlocks.LANTERN.get())) {
                life(level, boss, pos);
            } else if (falling(level, pos).isEmpty()) {
                onFloor.remove(packed);
                destroyed++;
            }
        }
        for (int i = 0; i < destroyed; i++) {
            sound(level, at, SoundEvents.WARDEN_HURT, 2.0F, 1.4F);
            tell(level, boss, onVines.size() + onFloor.size() == 0 ? "The last Heart Bloom is destroyed!"
                    : "A Heart Bloom is destroyed!");
        }
        data.putLongArray(HEARTS, onVines.stream().mapToLong(Long::longValue).toArray());
        data.putLongArray(FALLEN, onFloor.stream().mapToLong(Long::longValue).toArray());

        // once a second; never heals back past the point where they sprouted
        float cap = boss.getMaxHealth() * THRESHOLDS[Math.max(0, data.getInt(STAGE) - 1)];
        if (boss.tickCount % 20 == 0 && boss.getHealth() < cap) {
            int standing = onVines.size() + onFloor.size();
            boss.setHealth(Math.min(cap, boss.getHealth() + HEAL * ZombieBoss.TOUGHNESS * standing));
        }
    }

    // Life flowing from a heart to him
    private static void life(ServerLevel level, Zombie boss, BlockPos pos) {
        Vec3 from = Vec3.atCenterOf(pos), to = boss.position().add(0, 3.5, 0);
        for (double t = (boss.tickCount % 20) / 80.0; t < 1; t += 0.25) {
            Vec3 p = from.lerp(to, t);
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.x, p.y, p.z, 2, 0.1, 0.1, 0.1, 0);
        }
        level.sendParticles(ParticleTypes.HEART, from.x, from.y + 1, from.z, 1, 0.2, 0.2, 0.2, 0);
    }

    private static boolean whole(ServerLevel level, BlockPos heart) {
        for (int y = 1; y <= HEIGHT; y++) {
            if (!level.getBlockState(heart.below(y)).is(ZombieBlocks.ROT_STEM.get())) return false;
        }
        return true;
    }

    private static void clearVine(ServerLevel level, BlockPos heart) {
        for (int y = 1; y <= HEIGHT; y++) {
            if (level.getBlockState(heart.below(y)).is(ZombieBlocks.ROT_STEM.get())) {
                level.removeBlock(heart.below(y), false);
            }
        }
    }

    private static List<FallingBlockEntity> falling(ServerLevel level, BlockPos floor) {
        return level.getEntitiesOfClass(FallingBlockEntity.class,
                new AABB(floor).expandTowards(0, HEIGHT + 1, 0),
                e -> e.getBlockState().is(ZombieBlocks.LANTERN.get()));
    }

    // A heart cannot be broken while the vine still holds it
    private static void guard(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || event.getPlayer().isCreative()
                || !event.getState().is(ZombieBlocks.LANTERN.get())) return;
        long pos = event.getPos().asLong();
        boolean held = !level.getEntitiesOfClass(Zombie.class, new AABB(event.getPos()).inflate(64),
                z -> ZombieBoss.isBoss(z) && Arrays.stream(z.getPersistentData().getLongArray(HEARTS))
                        .anyMatch(h -> h == pos)).isEmpty();
        if (held && whole(level, event.getPos())) {
            event.setCanceled(true);
            event.getPlayer().displayClientMessage(Component.literal("Cut the vine holding it first!"), true);
        }
    }

    private static void sprout(ServerLevel level, Zombie boss) {
        remove(level, boss); // any left over from the last time
        BlockPos arena = level == level.getServer().overworld() ? ZombieBoss.arenaCenter(level) : null;
        Vec3 middle = arena != null && arena.getCenter().distanceTo(boss.position()) < 64
                ? Vec3.atBottomCenterOf(arena) : boss.position();
        List<Long> placed = new ArrayList<>();
        double turn = level.random.nextDouble() * Math.PI * 2;
        for (int tries = 0; tries < 30 && placed.size() < 3; tries++) {
            double a = turn + tries * Math.PI * 2 / 3 + (tries / 3) * 0.4;
            BlockPos pos = ZombieBossAttacks.floor(level,
                    BlockPos.containing(middle.add(Math.cos(a) * 21, 0, Math.sin(a) * 21)));
            if (pos == null || !IntStream.rangeClosed(0, HEIGHT)
                    .allMatch(y -> level.getBlockState(pos.above(y)).canBeReplaced())) continue;
            for (int y = 0; y < HEIGHT; y++) {
                level.setBlock(pos.above(y), ZombieBlocks.ROT_STEM.get().defaultBlockState(), 3);
            }
            BlockPos heart = pos.above(HEIGHT);
            level.setBlock(heart, ZombieBlocks.LANTERN.get().defaultBlockState(), 3);
            level.sendParticles(ParticleTypes.EXPLOSION, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5,
                    5, 0.6, 0.6, 0.6, 0);
            placed.add(heart.asLong());
        }
        if (placed.isEmpty()) return;
        boss.getPersistentData().putLongArray(HEARTS, placed.stream().mapToLong(Long::longValue).toArray());
        sound(level, boss.position(), SoundEvents.WARDEN_ROAR, 4.0F, 0.7F);
        tell(level, boss, "Vines are holding up Heart Blooms that heal The OverGrowth! Cut the vines!");
    }

    static void remove(ServerLevel level, Zombie boss) {
        var data = boss.getPersistentData();
        for (long packed : data.getLongArray(HEARTS)) {
            BlockPos pos = BlockPos.of(packed);
            clearVine(level, pos);
            if (level.getBlockState(pos).is(ZombieBlocks.LANTERN.get())) level.removeBlock(pos, false);
        }
        for (long packed : data.getLongArray(FALLEN)) {
            BlockPos pos = BlockPos.of(packed);
            falling(level, pos).forEach(FallingBlockEntity::discard);
            if (level.getBlockState(pos).is(ZombieBlocks.LANTERN.get())) level.removeBlock(pos, false);
        }
        data.remove(HEARTS);
        data.remove(FALLEN);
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
