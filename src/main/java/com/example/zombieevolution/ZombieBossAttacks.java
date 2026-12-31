package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

// The Titan's two attacks: trapping vines, and zombies that dig up out of the ground (20 ticks = 1 second)
public class ZombieBossAttacks {
    static final int LAUNCH = 0, TRAP = 1, RELEASE = 2;
    static final int WINDUP = 24;            // time to step out of the marked circle
    static final int HOLD = 80;              // how long the vines hold you
    private static final int VINE_EVERY = 180;
    private static final float VINE_DAMAGE = 2; // once a second while trapped
    private static final int ESCAPE_TAPS = 6;   // sneak presses to tear free early
    private static final double VINE_RANGE = 28;

    private static final int SUMMON_EVERY = 400;
    private static final int SUMMON_COUNT = 4;
    private static final int MAX_MINIONS = 8;
    private static final int RISE = 60;
    private static final double DEPTH = 2.1;
    private static final String MINION = "bloomMinion", RISING = "bloomMinionFloor";

    public record Vine(int boss, int player, int state, double x, double y, double z) implements CustomPacketPayload {
        static final Type<Vine> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "vine"));
        static final StreamCodec<RegistryFriendlyByteBuf, Vine> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Vine::boss, ByteBufCodecs.VAR_INT, Vine::player,
                ByteBufCodecs.VAR_INT, Vine::state, ByteBufCodecs.DOUBLE, Vine::x,
                ByteBufCodecs.DOUBLE, Vine::y, ByteBufCodecs.DOUBLE, Vine::z, Vine::new);

        @Override
        public Type<Vine> type() {
            return TYPE;
        }
    }

    private static final class Lash {
        Zombie boss;
        ServerPlayer player;
        Vec3 spot;
        int age, taps;
        boolean trapped, sneaking;
    }

    private static final List<Lash> lashes = new ArrayList<>();
    private static final List<Zombie> rising = new ArrayList<>();

    static void register(IEventBus modBus) {
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("1").playToClient(
                Vine.TYPE, Vine.CODEC, (payload, context) -> ZombieVineRenderer.receive(payload)));
        NeoForge.EVENT_BUS.addListener(ZombieBossAttacks::bossTick);
        NeoForge.EVENT_BUS.addListener(ZombieBossAttacks::serverTick);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> {
            lashes.clear();
            rising.clear();
        });
    }

    private static void bossTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie) || !(zombie.level() instanceof ServerLevel level)) return;
        // A minion that was still digging when the game closed pops straight up
        if (zombie.getPersistentData().contains(RISING) && !rising.contains(zombie)) surface(zombie);
        // NoAi means the cutscene is still playing
        if (!ZombieBoss.isBoss(zombie) || !zombie.isAlive() || zombie.isNoAi() || zombie.tickCount % 20 != 0) return;

        List<ServerPlayer> targets = level.players().stream()
                .filter(p -> fair(p) && p.distanceTo(zombie) < VINE_RANGE).toList();
        if (targets.isEmpty()) return;
        long now = level.getGameTime();
        var data = zombie.getPersistentData();
        if (!data.contains("bloomNextVine")) {
            data.putLong("bloomNextVine", now + 80);
            data.putLong("bloomNextSummon", now + 200);
        }
        if (now >= data.getLong("bloomNextVine")) {
            data.putLong("bloomNextVine", now + VINE_EVERY);
            for (ServerPlayer player : targets.stream().limit(3).toList()) launch(level, zombie, player);
        }
        if (now >= data.getLong("bloomNextSummon")) {
            data.putLong("bloomNextSummon", now + SUMMON_EVERY);
            summon(level, zombie, targets);
        }
    }

    private static boolean fair(ServerPlayer player) {
        return player.isAlive() && !player.isCreative() && !player.isSpectator();
    }

    private static void launch(ServerLevel level, Zombie boss, ServerPlayer player) {
        Lash lash = new Lash();
        lash.boss = boss;
        lash.player = player;
        lash.spot = player.position();
        lashes.add(lash);
        send(lash, LAUNCH);
        sound(level, boss.position(), SoundEvents.EVOKER_PREPARE_ATTACK, 2.0F, 0.6F);
    }

    private static void send(Lash lash, int state) {
        Vine packet = new Vine(lash.boss.getId(), lash.player.getId(), state,
                lash.spot.x, lash.spot.y, lash.spot.z);
        PacketDistributor.sendToPlayersTrackingEntity(lash.boss, packet);
    }

    private static void serverTick(ServerTickEvent.Post event) {
        for (var it = lashes.iterator(); it.hasNext();) {
            Lash lash = it.next();
            if (!tickLash(lash)) {
                send(lash, RELEASE);
                it.remove();
            }
        }
        for (var it = rising.iterator(); it.hasNext();) {
            Zombie zombie = it.next();
            if (zombie.isRemoved() || !zombie.isAlive() || !(zombie.level() instanceof ServerLevel level)) {
                it.remove();
            } else if (dig(level, zombie)) {
                it.remove();
            }
        }
    }

    // False once the vine is finished
    private static boolean tickLash(Lash lash) {
        ServerPlayer player = lash.player;
        if (!lash.boss.isAlive() || lash.boss.isRemoved() || !fair(player) || player.hasDisconnected()
                || player.level() != lash.boss.level()) return false;
        ServerLevel level = player.serverLevel();
        lash.age++;
        Vec3 spot = lash.spot;

        if (!lash.trapped) {
            if (lash.age % 4 == 0) { // warning ring
                for (int i = 0; i < 14; i++) {
                    double a = i * Math.PI / 7;
                    level.sendParticles(ParticleTypes.HAPPY_VILLAGER, spot.x + Math.cos(a) * 1.4, spot.y + 0.15,
                            spot.z + Math.sin(a) * 1.4, 1, 0, 0, 0, 0);
                }
            }
            if (lash.age < WINDUP) return true;
            sound(level, spot, SoundEvents.ROOTED_DIRT_BREAK, 2.0F, 0.6F);
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.ROOTED_DIRT.defaultBlockState()),
                    spot.x, spot.y + 0.2, spot.z, 60, 0.7, 0.3, 0.7, 0.2);
            double dx = player.getX() - spot.x, dz = player.getZ() - spot.z;
            if (dx * dx + dz * dz > 1.5 * 1.5 || Math.abs(player.getY() - spot.y) > 2.5) return false; // dodged
            player.stopRiding();
            lash.trapped = true;
            lash.spot = player.position();
            lash.age = 0;
            lash.sneaking = player.isShiftKeyDown();
            send(lash, TRAP);
            return true;
        }

        // Held in place: falling is allowed, moving sideways is not
        double dx = player.getX() - spot.x, dz = player.getZ() - spot.z;
        if (dx * dx + dz * dz > 0.36) player.teleportTo(spot.x, player.getY(), spot.z);
        if (player.isShiftKeyDown() && !lash.sneaking) lash.taps++;
        lash.sneaking = player.isShiftKeyDown();
        player.displayClientMessage(Component.literal(
                "Vines! Tap sneak to tear free (" + Math.min(lash.taps, ESCAPE_TAPS) + "/" + ESCAPE_TAPS + ")"), true);
        if (lash.age % 20 == 1) {
            player.hurt(level.damageSources().indirectMagic(lash.boss, lash.boss), VINE_DAMAGE);
            sound(level, spot, SoundEvents.SWEET_BERRY_BUSH_BREAK, 1.5F, 0.6F);
        }
        return lash.age < HOLD && lash.taps < ESCAPE_TAPS;
    }

    private static void summon(ServerLevel level, Zombie boss, List<ServerPlayer> targets) {
        int alive = level.getEntitiesOfClass(Zombie.class, boss.getBoundingBox().inflate(40),
                z -> z.isAlive() && z.getPersistentData().getBoolean(MINION)).size();
        int wanted = Math.min(SUMMON_COUNT, MAX_MINIONS - alive);
        for (int tries = 0; wanted > 0 && tries < 40; tries++) {
            ServerPlayer near = targets.get(level.random.nextInt(targets.size()));
            double angle = level.random.nextDouble() * Math.PI * 2;
            double distance = 3 + level.random.nextDouble() * 3;
            BlockPos floor = floor(level, BlockPos.containing(near.getX() + Math.cos(angle) * distance,
                    near.getY(), near.getZ() + Math.sin(angle) * distance));
            if (floor == null) continue;
            Zombie zombie = EntityType.ZOMBIE.create(level);
            if (zombie == null) return;
            zombie.moveTo(floor.getX() + 0.5, floor.getY() - DEPTH, floor.getZ() + 0.5,
                    level.random.nextFloat() * 360, -40);
            zombie.getPersistentData().putBoolean(MINION, true);
            zombie.getPersistentData().putDouble(RISING, floor.getY());
            zombie.getPersistentData().putInt("bloomDug", 0);
            zombie.setNoAi(true);
            zombie.setInvulnerable(true);
            rising.add(zombie);
            level.addFreshEntity(zombie);
            sound(level, Vec3.atBottomCenterOf(floor), SoundEvents.WARDEN_EMERGE, 1.0F, 1.5F);
            wanted--;
        }
    }

    // Solid ground with room to stand, close to the given height
    private static BlockPos floor(ServerLevel level, BlockPos near) {
        for (int y = 3; y >= -4; y--) {
            BlockPos pos = near.above(y);
            if (!level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty()
                    && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                    && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()
                    && level.getFluidState(pos).isEmpty()) return pos;
        }
        return null;
    }

    // Claws its way up in heaves; true once it is out
    private static boolean dig(ServerLevel level, Zombie zombie) {
        var data = zombie.getPersistentData();
        int time = data.getInt("bloomDug") + 1;
        data.putInt("bloomDug", time);
        double floor = data.getDouble(RISING);
        double t = Math.min(1, time / (double) RISE);
        double heave = t + Math.sin(t * Math.PI * 6) * 0.04; // shove, pause, shove
        zombie.setPos(zombie.getX(), floor - DEPTH * (1 - Math.min(1, heave)), zombie.getZ());
        float yaw = zombie.getYRot() + (float) Math.sin(time * 0.8) * 9; // wriggling out
        zombie.setYRot(yaw);
        zombie.setYBodyRot(yaw);
        zombie.setYHeadRot(yaw);
        if (time % 3 == 0) {
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,
                    level.getBlockState(BlockPos.containing(zombie.getX(), floor - 1, zombie.getZ()))),
                    zombie.getX(), floor + 0.1, zombie.getZ(), 14, 0.45, 0.15, 0.45, 0.1);
        }
        if (time % 12 == 1) sound(level, zombie.position(), SoundEvents.WARDEN_DIG, 0.8F, 1.4F);
        if (time < RISE) return false;
        surface(zombie);
        return true;
    }

    private static void surface(Entity entity) {
        Zombie zombie = (Zombie) entity;
        zombie.teleportTo(zombie.getX(), zombie.getPersistentData().getDouble(RISING), zombie.getZ());
        zombie.setXRot(0);
        zombie.setNoAi(false);
        zombie.setInvulnerable(false);
        zombie.getPersistentData().remove(RISING);
    }

    private static void sound(ServerLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.HOSTILE, volume, pitch);
    }
}
