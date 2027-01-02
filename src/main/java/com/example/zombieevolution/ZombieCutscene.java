package com.example.zombieevolution;

import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.monster.Zombie;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

// Server side of the Titan's entrance. All times are in ticks (20 = 1 second)
public class ZombieCutscene {
    static final int OVERVIEW = 80;  // walking in before this
    static final int WIDE = 120;     // player close-ups before this
    static final int DIG = 150;      // outside view before this
    static final int RISEN = 260;    // Titan is fully out
    static final int END = 285;      // control returns
    // Where the beat drop is in your song, in seconds. Change this to match your file
    static final double DROP_SECONDS = 14.88;
    private static final int DROP = (int) Math.round(DROP_SECONDS * 20);
    static final int LUNGE = Math.max(DROP, END + 10); // the Titan leaps here
    static final int MUSIC_START = LUNGE - DROP;       // above 0 only for an early drop
    static final double DEPTH = 8.5; // how far down the Titan starts, raised claws included
    static final int BACK = 10;      // the Titan comes up this far beyond the middle
    private static final String RISING = "bloomRising";

    public record Start(BlockPos center, int bossId, java.util.List<Integer> players) implements CustomPacketPayload {
        static final Type<Start> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "cutscene"));
        static final StreamCodec<RegistryFriendlyByteBuf, Start> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, Start::center,
                net.minecraft.network.codec.ByteBufCodecs.VAR_INT, Start::bossId,
                net.minecraft.network.codec.ByteBufCodecs.VAR_INT.apply(
                        net.minecraft.network.codec.ByteBufCodecs.list()), Start::players,
                Start::new);

        @Override
        public Type<Start> type() {
            return TYPE;
        }
    }

    private static Zombie boss;
    private static final java.util.Set<UUID> viewers = new java.util.LinkedHashSet<>(); // whoever triggered it is first
    private static final double JOIN_RANGE = 48; // players this close are pulled into the cutscene
    private static long started;
    private static BlockPos center;
    private static int time;

    static void register(IEventBus modBus) {
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("1").playToClient(
                Start.TYPE, Start.CODEC, (payload, context) -> ZombieCutsceneClient.start(payload)));
        NeoForge.EVENT_BUS.addListener(ZombieCutscene::tick);
        NeoForge.EVENT_BUS.addListener(ZombieCutscene::protect);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> {
            boss = null;
            viewers.clear();
        });
    }

    static boolean busy() {
        return boss != null;
    }

    static boolean running(Zombie zombie) {
        return boss == zombie;
    }

    static boolean interrupted(Zombie zombie) {
        return zombie.getPersistentData().getBoolean(RISING) && !running(zombie);
    }

    static void start(ServerLevel level, BlockPos arena, Zombie titan, ServerPlayer player) {
        center = arena;
        boss = titan;
        time = 0;
        started = System.nanoTime();
        viewers.clear();
        viewers.add(player.getUUID());
        for (ServerPlayer other : level.players()) {
            if (!other.isSpectator() && other.isAlive()
                    && other.distanceToSqr(arena.getCenter()) <= JOIN_RANGE * JOIN_RANGE) {
                viewers.add(other.getUUID());
            }
        }
        titan.getPersistentData().putBoolean(RISING, true);
        titan.getPersistentData().putInt("bloomFloor", arena.getY());
        titan.setNoAi(true);
        titan.setInvulnerable(true);
        // Face the doorway, where the player comes from
        titan.moveTo(arena.getX() + 0.5 - BACK, arena.getY() - DEPTH, arena.getZ() + 0.5, -90, 0);
        titan.setYHeadRot(-90);
        titan.setYBodyRot(-90);
        level.addFreshEntity(titan);

        // Everyone lines up in the entrance tunnel, facing the middle: five to a row
        int[] across = {0, -1, 1, -2, 2};
        int place = 0;
        java.util.List<Integer> ids = viewers.stream()
                .map(id -> level.getServer().getPlayerList().getPlayer(id))
                .filter(java.util.Objects::nonNull).map(ServerPlayer::getId).toList();
        for (UUID id : viewers) {
            ServerPlayer viewer = level.getServer().getPlayerList().getPlayer(id);
            if (viewer == null) continue;
            viewer.stopRiding();
            viewer.teleportTo(level, arena.getX() + 32.5 - 1.2 * (place / across.length), arena.getY(),
                    arena.getZ() + 0.5 + across[place % across.length], 90, 0);
            PacketDistributor.sendToPlayer(viewer, new Start(arena, titan.getId(), ids));
            place++;
        }
    }

    // The first viewer who is still there, starting with whoever triggered it
    private static ServerPlayer victim(ServerLevel level) {
        for (UUID id : viewers) {
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(id);
            if (player != null && player.isAlive() && player.level() == level) return player;
        }
        return null;
    }

    static void finish(Zombie titan) {
        int floor = titan.getPersistentData().getInt("bloomFloor");
        titan.teleportTo(titan.getX(), floor, titan.getZ());
        titan.setNoAi(false);
        titan.setInvulnerable(false);
        titan.getPersistentData().remove(RISING);
    }

    private static void tick(ServerTickEvent.Post event) {
        if (boss == null) return;
        if (boss.isRemoved() || !(boss.level() instanceof ServerLevel level)) {
            boss = null; // unloaded: ZombieBoss finishes it when it loads again
            viewers.clear();
            return;
        }
        time++;
        double x = center.getX() + 0.5 - BACK, y = center.getY(), z = center.getZ() + 0.5;
        if (time >= DIG && time <= RISEN) {
            double progress = (time - DIG) / (double) (RISEN - DIG);
            double depth = depth(progress);
            boss.setPos(x, y - depth, z);
            boolean heaving = depth(progress + 0.01) < depth;
            var dirt = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.ROOTED_DIRT.defaultBlockState());
            // A ring of churning earth that bursts outward on every heave
            for (int i = 0; i < 16; i++) {
                double angle = i * Math.PI / 8 + time * 0.2;
                double ring = 1 + 2.5 * progress;
                level.sendParticles(dirt, x + Math.cos(angle) * ring, y + 0.1, z + Math.sin(angle) * ring,
                        heaving ? 6 : 1, 0.2, heaving ? 0.6 : 0.05, 0.2, 0.2);
            }
            if (heaving && time % 5 == 0) sound(level, SoundEvents.ROOTED_DIRT_BREAK, 4.0F, 0.5F);
            if (progress < 0.15 && time % 6 == 0) sound(level, SoundEvents.WARDEN_HEARTBEAT, 4.0F, 0.7F);
            for (double burst : new double[] {0.15, 0.3, 0.45, 0.7}) { // each hand, then each big shove
                if (time == DIG + (int) ((RISEN - DIG) * burst)) {
                    level.sendParticles(dirt, x, y + 0.3, z, 200, 1.5, 0.4, 1.5, 0.5);
                    sound(level, SoundEvents.WARDEN_DIG, 4.0F, 1.2F);
                }
            }
            if (time % 30 == 0) sound(level, SoundEvents.ZOMBIE_AMBIENT, 3.0F, 0.5F);
        }
        if (time == RISEN - 20) sound(level, SoundEvents.WARDEN_HEARTBEAT, 4.0F, 0.5F); // the hush first
        if (time == RISEN + 6) {
            sound(level, SoundEvents.RAVAGER_ROAR, 4.0F, 0.6F);
            sound(level, SoundEvents.WARDEN_ROAR, 4.0F, 0.8F);
        }
        if (time >= RISEN + 6 && time < RISEN + 20) { // a shockwave of earth rolls outward
            var dirt = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.ROOTED_DIRT.defaultBlockState());
            double ring = (time - RISEN - 5) * 1.1;
            for (int i = 0; i < 40; i++) {
                double angle = i * Math.PI / 20;
                level.sendParticles(dirt, x + Math.cos(angle) * ring, y + 0.2, z + Math.sin(angle) * ring,
                        3, 0.2, 0.3, 0.2, 0.1);
            }
        }
        if (time <= RISEN) return;

        // Stare the player down until the drop, then leap
        ServerPlayer player = victim(level);
        boolean here = player != null;
        if (here) {
            float yaw = (float) Math.toDegrees(Math.atan2(x - player.getX(), player.getZ() - z));
            boss.setYRot(yaw);
            boss.setYHeadRot(yaw);
            boss.setYBodyRot(yaw);
        }
        // A lagging server ticks slowly but the music does not, so servers go by the clock
        boolean drop = level.getServer().isDedicatedServer()
                ? System.nanoTime() - started >= LUNGE * 50_000_000L : time >= LUNGE;
        if (drop) {
            finish(boss);
            if (boss.getPersistentData().getBoolean(CutscenePreview.TAG)) boss.discard();
            else if (here) lunge(level, player);
            boss = null;
            viewers.clear();
        }
    }

    private static void lunge(ServerLevel level, ServerPlayer player) {
        double x = player.getX() - boss.getX(), z = player.getZ() - boss.getZ();
        double distance = Math.sqrt(x * x + z * z);
        if (distance > 0.1) {
            double speed = Math.min(3.5, distance / 8.6); // lands about where you stand
            boss.setDeltaMovement(x / distance * speed, 0.7, z / distance * speed);
            boss.hurtMarked = true; // sends the new speed to players
        }
        if (!player.isCreative()) boss.setTarget(player);
        sound(level, SoundEvents.RAVAGER_ROAR, 4.0F, 0.8F);
    }

    // Blocks below the floor over time: it rises in shoves with pauses between
    private static double depth(double progress) {
        double[][] keys = {{0, DEPTH}, {0.15, DEPTH}, {0.3, 5.9}, {0.45, 5.4}, {0.6, 3.2}, {0.7, 2.9}, {0.9, 0}};
        for (int i = 1; i < keys.length; i++) {
            if (progress <= keys[i][0]) {
                double t = Math.max(0, (progress - keys[i - 1][0]) / (keys[i][0] - keys[i - 1][0]));
                return keys[i - 1][1] + (keys[i][1] - keys[i - 1][1]) * t;
            }
        }
        return 0;
    }

    private static void sound(ServerLevel level, SoundEvent sound, float volume, float pitch) {
        level.playSound(null, center, sound, SoundSource.HOSTILE, volume, pitch);
    }

    // Viewers cannot be hurt while they have no control
    private static void protect(LivingIncomingDamageEvent event) {
        if (boss != null && time < END && viewers.contains(event.getEntity().getUUID())) event.setCanceled(true);
    }
}
