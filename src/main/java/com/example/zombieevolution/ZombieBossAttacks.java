package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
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
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

// The Titan's attacks and how they change as he gets hurt (20 ticks = 1 second)
public class ZombieBossAttacks {
    // Kinds of vine attack
    static final int SNARE = 0, WALL = 1, HANDS = 2, TENDRIL = 3, SUMMON = 4;
    static final int POSE = 5; // a body animation for one of the ZombieBossMoves
    static final int THORNS = 6; // thorns to draw; see ZombieThorns
    static final int GRAB = 7; // lifted and slammed; see ZombieBossMoves
    static final int SWIPE = 8, CANNON = 9, HEART = 10, ARENA = 11;
    // The sweep: hauled to the middle, the arm reaches out, then one full turn
    static final int SWIPE_HAUL = 20, SWIPE_START = 40, SWIPE_TIME = 50;
    static final int GUN_END = 80;
    static final int LIFT = 20, HANG = 10, SLAM = 6, HEIGHT = 8;
    // Stages of one attack
    static final int WARN = 0, DRAG = 1, HOLD = 2, RELEASE = 3;

    static final int DRAG_TICKS = 10;        // wall: how fast you hit it
    static final int HANDS_DRAG = 24;        // hands: time spent being hauled to the thorns
    private static final int ATTACK_EVERY = 80;
    private static final int SNARE_HOLD = 80, WALL_HOLD = 100, THORN_HOLD = 70;
    private static final int SNEAK_TAPS = 6, JUMP_TAPS = 5;
    private static final double RANGE = 48;

    private static final int SUMMON_EVERY = 900; // 45 seconds, whatever his health
    private static final int MAX_MINIONS = 6;
    private static final int RISE = 60;
    private static final double DEPTH = 2.1;
    static final String MINION = "bloomMinion", RISING = "bloomMinionFloor";

    public record Vine(int boss, int player, int code, double x, double y, double z) implements CustomPacketPayload {
        static final Type<Vine> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "vine"));
        static final StreamCodec<RegistryFriendlyByteBuf, Vine> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Vine::boss, ByteBufCodecs.VAR_INT, Vine::player,
                ByteBufCodecs.VAR_INT, Vine::code, ByteBufCodecs.DOUBLE, Vine::x,
                ByteBufCodecs.DOUBLE, Vine::y, ByteBufCodecs.DOUBLE, Vine::z, Vine::new);

        int kind() {
            return code / 10;
        }

        int stage() {
            return code % 10;
        }

        @Override
        public Type<Vine> type() {
            return TYPE;
        }
    }

    // Sent by the player's game each time they press jump while caught
    public record Struggle() implements CustomPacketPayload {
        static final Type<Struggle> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "struggle"));
        static final StreamCodec<RegistryFriendlyByteBuf, Struggle> CODEC = StreamCodec.unit(new Struggle());

        @Override
        public Type<Struggle> type() {
            return TYPE;
        }
    }

    private static final class Lash {
        Zombie boss;
        ServerPlayer player;
        int kind, stage, age, taps, windup;
        Vec3 spot; // where it strikes, or where it takes you
        boolean sneaking;
    }

    private static final List<Lash> lashes = new ArrayList<>(); // at most one per player
    private static final List<Zombie> rising = new ArrayList<>();

    static void register(IEventBus modBus) {
        ZombieExtras.register();
        ZombieBossHearts.register();
        modBus.addListener((RegisterPayloadHandlersEvent event) -> {
            var registrar = event.registrar("8");
            registrar.playToClient(Vine.TYPE, Vine.CODEC,
                    (payload, context) -> ZombieVineRenderer.receive(payload));
            registrar.playToServer(Struggle.TYPE, Struggle.CODEC, (payload, context) -> {
                for (Lash lash : lashes) {
                    if (lash.player == context.player() && lash.stage != WARN
                            && (lash.kind == WALL || lash.kind == HANDS)) lash.taps++;
                }
            });
        });
        NeoForge.EVENT_BUS.addListener(ZombieBossAttacks::bossTick);
        NeoForge.EVENT_BUS.addListener(ZombieBossAttacks::serverTick);
        NeoForge.EVENT_BUS.addListener(ZombieBossAttacks::clawed);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> {
            lashes.clear();
            ZombieBossMoves.clear();
            rising.clear();
        });
    }

    // Thorns bursting out of the ground: height under 10 blocks, times in ticks
    static void spikes(Zombie boss, Vec3 at, float height, int delay, int life) {
        thornPacket(boss, 0, delay * 100000 + life * 100 + Math.round(height * 10), at);
    }

    static void ring(Zombie boss, Vec3 middle, int radius, float height) {
        thornPacket(boss, 1, radius * 100 + Math.round(height * 10), middle);
    }

    static void dart(Zombie boss, Vec3 from, ServerPlayer target, int shot) {
        thornPacket(boss, 2 + shot, target.getId(), from);
    }

    private static void thornPacket(Zombie boss, int style, int data, Vec3 at) {
        PacketDistributor.sendToPlayersTrackingEntity(boss,
                new Vine(boss.getId(), data, THORNS * 10 + style, at.x, at.y, at.z));
    }

    // Where each thorn patch comes up: scattered over the arena floor, the same on server and client
    static Vec3 floorSpot(Vec3 middle, int i) {
        double a = i * 2.39996, r = 4 + i * 7 % 23;
        return middle.add(Math.cos(a) * r, 0, Math.sin(a) * r);
    }

    // More of the floor turns to thorns the more he is hurt. Stepping in them stings; jump over them
    private static void floorThorns(ServerLevel level, Zombie boss) {
        BlockPos arena = level == level.getServer().overworld() ? ZombieBoss.arenaCenter(level) : null;
        int count = Math.min(48, (int) ((1 - ZombiePhase.health(boss)) * 55));
        if (arena == null || count <= 0) return;
        Vec3 middle = Vec3.atBottomCenterOf(arena);
        thornPacket(boss, 5, count, middle);
        for (ServerPlayer player : level.players()) {
            if (!fair(player)) continue;
            for (int i = 0; i < count; i++) {
                Vec3 spot = floorSpot(middle, i);
                if (Math.hypot(player.getX() - spot.x, player.getZ() - spot.z) < 0.8
                        && Math.abs(player.getY() - spot.y) < 0.6) {
                    player.hurt(level.damageSources().sweetBerryBush(), 2);
                    break;
                }
            }
        }
    }

    // His ordinary swipe tears thorns up under you too
    private static void clawed(net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getSource().getEntity() instanceof Zombie boss
                && ZombieBoss.isBoss(boss) && event.getSource().getDirectEntity() == boss
                && event.getSource().is(net.minecraft.world.damagesource.DamageTypes.MOB_ATTACK)) {
            spikes(boss, player.position(), 1.8F, 0, 12);
        }
    }

    // How far round the arm has gone, in radians
    static double swept(double since) {
        return Math.PI * 2 * Math.max(0, Math.min(1, since / SWIPE_TIME));
    }

    static Vec3 muzzle(Vec3 boss, Vec3 ahead) {
        return boss.add(ahead.scale(2.2)).add(0, 5.6, 0);
    }

    // How high the grabbing vine holds you, so many ticks after it takes hold
    static double grabHeight(int age) {
        if (age < LIFT) {
            double t = age / (double) LIFT;
            return HEIGHT * t * (2 - t);
        }
        if (age < LIFT + HANG) return HEIGHT;
        return HEIGHT * Math.max(0, 1 - (age - LIFT - HANG) / (double) SLAM);
    }

    // Drops any other vine on this player
    static void free(ServerPlayer player) {
        lashes.removeIf(lash -> {
            if (lash.player != player) return false;
            lash.stage = RELEASE;
            send(lash);
            return true;
        });
    }

    // Lets go of everyone and sends the summoned zombies away
    static void stop(ServerLevel level, Zombie boss) {
        for (Lash lash : lashes) {
            lash.stage = RELEASE;
            send(lash);
        }
        lashes.clear();
        ZombieExtras.clean(level, boss);
        ZombieBossMoves.clear();
        level.getEntitiesOfClass(Zombie.class, boss.getBoundingBox().inflate(64),
                z -> z.getPersistentData().getBoolean(MINION)).forEach(Zombie::discard);
    }

    private static void bossTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie) || !(zombie.level() instanceof ServerLevel level)) return;
        // A minion that was still digging when the game closed pops straight up
        if (zombie.getPersistentData().contains(RISING) && !rising.contains(zombie)) surface(zombie);
        if (ZombieBoss.isBoss(zombie) && zombie.isAlive() && zombie.tickCount % 10 == 0
                && !zombie.getPersistentData().contains(ZombieDeath.DYING)) floorThorns(level, zombie);
        // hearts carry on even while a move has his AI switched off, so their vines never blink out
        if (ZombieBoss.isBoss(zombie) && zombie.isAlive()
                && !zombie.getPersistentData().contains(ZombieDeath.DYING)) ZombieBossHearts.tick(level, zombie);
        // NoAi means the cutscene is still playing
        if (!ZombieBoss.isBoss(zombie) || !zombie.isAlive() || zombie.isNoAi()) return;

        temper(level, zombie);
        if (zombie.tickCount % 2 != 0) return;
        List<ServerPlayer> targets = level.players().stream()
                .filter(p -> fair(p) && p.distanceTo(zombie) < RANGE).toList();
        if (targets.isEmpty()) return;

        long now = level.getGameTime();
        var data = zombie.getPersistentData();
        if (!data.contains("bloomNextAttack")) {
            data.putLong("bloomNextAttack", now + 40);
            data.putLong("bloomNextSummon", now + 200);
        }
        float delay = ZombiePhase.delay(zombie);
        if (now >= data.getLong("bloomNextAttack")) {
            data.putLong("bloomNextAttack", now + Math.max(30, Math.round(ATTACK_EVERY * delay)));
            // Sometimes a vine attack, otherwise one of the six others, never the same twice running
            if (!ZombieBossMoves.busy()) {
                int last = data.getInt("bloomLastMove") - 1;
                int pick = level.random.nextInt(ZombieBossMoves.COUNT + 4);
                if (pick == last) pick = (pick + 1) % (ZombieBossMoves.COUNT + 4);
                data.putInt("bloomLastMove", pick + 1);
                if (pick == ZombieBossMoves.QUAKE) pick = ZombieBossMoves.ERUPTION;
                if (pick < ZombieBossMoves.COUNT) ZombieBossMoves.start(level, zombie, targets, pick);
                else attack(level, zombie, targets);
            }
        }
        if (now >= data.getLong("bloomNextSummon") && !ZombiePhase.exhausted(zombie)) {
            data.putLong("bloomNextSummon", now + SUMMON_EVERY);
            summon(level, zombie, targets);
        }
    }

    // Speed, strength, roars and embers for the current health
    private static void temper(ServerLevel level, Zombie boss) {
        var data = boss.getPersistentData();
        if (boss.tickCount % 10 == 0) {
            boss.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(ZombiePhase.speed(boss));
            boss.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(14 * ZombiePhase.damage(boss));

            // Each threshold is announced once
            int mood = ZombiePhase.exhausted(boss) ? 13 : ZombiePhase.frenzied(boss) ? 12
                    : ZombiePhase.burnt(boss) ? 11 : ZombiePhase.anger(boss);
            int before = data.getInt("bloomMood");
            if (mood > before) { // health only goes down, so this only counts up
                data.putInt("bloomMood", mood);
                String text = mood == 13 ? "The OverGrowth is crumbling! Finish him!"
                        : mood == 12 ? "THE BLOOM TITAN IS IN A FRENZY!"
                        : mood == 11 ? "The OverGrowth's body splits and burns!"
                        : "The OverGrowth grows angrier...";
                for (ServerPlayer player : level.players()) {
                    if (player.distanceTo(boss) < 64) player.displayClientMessage(Component.literal(text), false);
                }
                sound(level, boss.position(), mood == 13 ? SoundEvents.RAVAGER_DEATH : SoundEvents.RAVAGER_ROAR,
                        4.0F, mood >= 11 ? 0.5F : 0.8F);
                burst(level, mood == 13 ? ParticleTypes.LARGE_SMOKE : ParticleTypes.FLAME,
                        boss.position().add(0, 3, 0), 80, 1.2);
            }
        }
        if (boss.tickCount % 4 != 0) return;
        Vec3 chest = boss.position().add(0, 3.5, 0);
        if (boss.isOnFire()) { // small flames around him, so you can still see him
            burst(level, ParticleTypes.FLAME, chest, 10, 1.0);
            burst(level, ParticleTypes.SMOKE, chest, 3, 1.0);
        }
        if (ZombiePhase.exhausted(boss)) {
            burst(level, ParticleTypes.LARGE_SMOKE, chest, 3, 1.0);
        } else if (ZombiePhase.burnt(boss)) {
            burst(level, ParticleTypes.FLAME, chest, ZombiePhase.frenzied(boss) ? 8 : 3, 1.0);
            burst(level, ParticleTypes.SMOKE, chest, 4, 1.3);
        }
    }

    private static void burst(ServerLevel level, ParticleOptions type, Vec3 at, int count, double spread) {
        level.sendParticles(type, at.x, at.y, at.z, count, spread, spread * 1.5, spread, 0.02);
    }

    static boolean fair(ServerPlayer player) {
        return player.isAlive() && !player.isCreative() && !player.isSpectator();
    }

    // Picks an attack, never the same one twice in a row, for up to three players who are free
    private static void attack(ServerLevel level, Zombie boss, List<ServerPlayer> targets) {
        var data = boss.getPersistentData();
        int started = 0;
        int kind = (data.getInt("bloomLastKind") + 1 + level.random.nextInt(3)) % 4;
        for (ServerPlayer player : targets) {
            if (started >= 3) break;
            if (lashes.stream().anyMatch(l -> l.player == player)) continue;
            Lash lash = new Lash();
            lash.boss = boss;
            lash.player = player;
            lash.kind = kind;
            lash.spot = player.position();
            if (kind == WALL) {
                lash.spot = wall(level, player);
                if (lash.spot == null) { // nothing to slam into out here
                    lash.kind = SNARE;
                    lash.spot = player.position();
                }
            }
            lash.windup = ZombiePhase.windup(boss, lash.kind == TENDRIL ? 20 : 24);
            lashes.add(lash);
            boss.getLookControl().setLookAt(player, 90, 90);
            if (started == 0) { // turn the whole body to whoever he is going for
                float yaw = (float) Math.toDegrees(Math.atan2(boss.getX() - player.getX(), player.getZ() - boss.getZ()));
                boss.setYRot(yaw);
                boss.setYBodyRot(yaw);
                boss.setYHeadRot(yaw);
            }
            send(lash);
            started++;
        }
        if (started > 0) {
            data.putInt("bloomLastKind", kind);
            sound(level, boss.position(), SoundEvents.EVOKER_PREPARE_ATTACK, 2.0F, 0.6F);
        }
    }

    // The closest wall around a player: where they would be pinned against it
    private static Vec3 wall(ServerLevel level, ServerPlayer player) {
        Vec3 best = null;
        double nearest = 27;
        for (int i = 0; i < 16; i++) {
            double angle = i * Math.PI / 8;
            double dx = Math.cos(angle), dz = Math.sin(angle);
            for (double d = 1; d < nearest; d += 0.25) {
                BlockPos low = BlockPos.containing(player.getX() + dx * d, player.getY() + 0.5,
                        player.getZ() + dz * d);
                if (!solid(level, low)) continue;
                if (solid(level, low.above())) { // tall enough to count as a wall
                    nearest = d;
                    double stop = Math.max(0, d - 0.45);
                    best = player.position().add(dx * stop, 0, dz * stop);
                }
                break;
            }
        }
        return best;
    }

    private static boolean solid(ServerLevel level, BlockPos pos) {
        return !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    // Somewhere open, a few blocks away, for the thorn patch
    private static Vec3 thorns(ServerLevel level, ServerPlayer player) {
        for (int tries = 0; tries < 20; tries++) {
            double angle = level.random.nextDouble() * Math.PI * 2;
            Vec3 end = player.position().add(Math.cos(angle) * 6, 0, Math.sin(angle) * 6);
            boolean clear = true;
            for (int step = 1; step <= 6 && clear; step++) {
                BlockPos pos = BlockPos.containing(player.position().lerp(end, step / 6.0).add(0, 0.5, 0));
                clear = !solid(level, pos) && !solid(level, pos.above()) && solid(level, pos.below());
            }
            if (clear) return end;
        }
        return player.position(); // boxed in: the thorns grow right here
    }

    private static void send(Lash lash) {
        Vine packet = new Vine(lash.boss.getId(), lash.player.getId(), lash.kind * 10 + lash.stage,
                lash.spot.x, lash.spot.y, lash.spot.z);
        PacketDistributor.sendToPlayersTrackingEntity(lash.boss, packet);
    }

    private static void serverTick(ServerTickEvent.Post event) {
        ZombieBossMoves.tick();
        for (var it = lashes.iterator(); it.hasNext();) {
            Lash lash = it.next();
            if (!tickLash(lash)) {
                lash.stage = RELEASE;
                send(lash);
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

    private static void next(Lash lash, int stage) {
        lash.stage = stage;
        lash.age = 0;
        send(lash);
    }

    // A solid blow from a vine or the ground: armour softens it. With no direct attacker, shields cannot block it
    static net.minecraft.world.damagesource.DamageSource physical(ServerLevel level, Zombie boss) {
        return new net.minecraft.world.damagesource.DamageSource(level.registryAccess()
                .registryOrThrow(net.minecraft.core.registries.Registries.DAMAGE_TYPE)
                .getHolderOrThrow(net.minecraft.world.damagesource.DamageTypes.MOB_ATTACK), null, boss);
    }

    private static void hurt(ServerLevel level, Lash lash, float amount) {
        lash.player.hurt(physical(level, lash.boss),
                amount * ZombiePhase.damage(lash.boss));
    }

    // False once the attack is finished
    private static boolean tickLash(Lash lash) {
        ServerPlayer player = lash.player;
        if (!lash.boss.isAlive() || lash.boss.isRemoved() || !fair(player) || player.hasDisconnected()
                || player.level() != lash.boss.level()) return false;
        ServerLevel level = player.serverLevel();
        lash.age++;
        // He plants his feet while his claws are in the ground
        if (lash.stage == WARN && lash.kind == HANDS) lash.boss.getNavigation().stop();
        if (lash.stage == WARN) return warn(level, lash);

        if (lash.stage == DRAG) {
            int length = lash.kind == WALL ? DRAG_TICKS : HANDS_DRAG;
            if (lash.age % 4 == 0) sound(level, player.position(), SoundEvents.ROOTED_DIRT_BREAK, 1.0F, 1.2F);
            if (lash.age >= length) {
                if (player.position().distanceToSqr(lash.spot) > 1) {
                    player.teleportTo(lash.spot.x, lash.spot.y, lash.spot.z);
                }
                if (lash.kind == WALL) { // slam
                    hurt(level, lash, 6);
                    sound(level, lash.spot, SoundEvents.IRON_GOLEM_ATTACK, 3.0F, 0.6F);
                    burst(level, ParticleTypes.CRIT, lash.spot.add(0, 1, 0), 40, 0.4);
                }
                next(lash, HOLD);
            }
        } else {
            double dx = player.getX() - lash.spot.x, dz = player.getZ() - lash.spot.z;
            if (dx * dx + dz * dz > 0.36) player.teleportTo(lash.spot.x, player.getY(), lash.spot.z);
        }

        if (lash.kind == SNARE) {
            if (player.isShiftKeyDown() && !lash.sneaking) lash.taps++;
            lash.sneaking = player.isShiftKeyDown();
        }
        int needed = lash.kind == SNARE ? SNEAK_TAPS : JUMP_TAPS;
        String key = lash.kind == SNARE ? "Tap SNEAK" : "Spam SPACE";
        player.displayClientMessage(Component.literal(
                key + " to break free! (" + Math.min(lash.taps, needed) + "/" + needed + ")"), true);
        if (lash.taps >= needed) return false;
        if (lash.stage != HOLD) return true;

        if (lash.kind == HANDS) { // the thorns are the deadly part
            if (lash.age % 10 == 1) {
                hurt(level, lash, 3);
                sound(level, lash.spot, SoundEvents.THORNS_HIT, 1.5F, 0.7F);
            }
            return lash.age < THORN_HOLD;
        }
        if (lash.age % 20 == 10) {
            hurt(level, lash, 2);
            sound(level, lash.spot, SoundEvents.SWEET_BERRY_BUSH_BREAK, 1.5F, 0.6F);
        }
        return lash.age < (lash.kind == WALL ? WALL_HOLD : SNARE_HOLD);
    }

    // The warning: step away before it lands
    private static boolean warn(ServerLevel level, Lash lash) {
        ServerPlayer player = lash.player;
        // The wall vine reaches for wherever you were when it started moving in
        Vec3 aim = lash.spot;
        if (lash.kind == WALL) {
            var data = player.getPersistentData();
            if (lash.age == lash.windup / 2) {
                data.putDouble("bloomAimX", player.getX());
                data.putDouble("bloomAimZ", player.getZ());
            }
            aim = lash.age < lash.windup / 2 ? player.position()
                    : new Vec3(data.getDouble("bloomAimX"), player.getY(), data.getDouble("bloomAimZ"));
        }
        if (lash.kind == TENDRIL) aim = lash.spot = player.position(); // they follow you: no escape
        if (lash.age % 3 == 0) {
            ParticleOptions mark = lash.kind == TENDRIL ? ParticleTypes.FLAME : ParticleTypes.HAPPY_VILLAGER;
            for (int i = 0; i < 28; i++) {
                double a = i * Math.PI / 14;
                level.sendParticles(mark, aim.x + Math.cos(a) * 2.4, aim.y + 0.15, aim.z + Math.sin(a) * 2.4,
                        1, 0, 0, 0, 0);
            }
        }
        if (lash.age < lash.windup) return true;

        sound(level, aim, SoundEvents.EVOKER_FANGS_ATTACK, 2.0F, 0.6F);
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.ROOTED_DIRT.defaultBlockState()),
                aim.x, aim.y + 0.2, aim.z, 200, 1.5, 0.8, 1.5, 0.3);
        spikes(lash.boss, aim, lash.kind == TENDRIL ? 3.8F : 2.8F, 0, 16);
        double dx = player.getX() - aim.x, dz = player.getZ() - aim.z;
        if (lash.kind != TENDRIL && (dx * dx + dz * dz > 2.4 * 2.4 || Math.abs(player.getY() - aim.y) > 2.5)) return false; // dodged

        if (lash.kind == TENDRIL) { // one heavy stab that throws you back
            player.invulnerableTime = 0;
            hurt(level, lash, 7);
            Vec3 away = player.position().subtract(lash.boss.position()).multiply(1, 0, 1).normalize();
            player.push(away.x * 1.3, 0.55, away.z * 1.3);
            player.hurtMarked = true;
            return false;
        }
        if (lash.kind == WALL) { // measure again from where you were caught
            Vec3 end = wall(level, player);
            if (end == null) return false; // keep the old spot: letting go still sends it
            lash.spot = end;
        }
        player.stopRiding();
        lash.sneaking = player.isShiftKeyDown();
        if (lash.kind == SNARE) {
            lash.spot = player.position();
            next(lash, HOLD);
        } else {
            if (lash.kind == HANDS) lash.spot = thorns(level, player);
            next(lash, DRAG);
        }
        return true;
    }

    private static void summon(ServerLevel level, Zombie boss, List<ServerPlayer> targets) {
        int alive = level.getEntitiesOfClass(Zombie.class, boss.getBoundingBox().inflate(64),
                z -> z.isAlive() && z.getPersistentData().getBoolean(MINION)).size();
        int wanted = MAX_MINIONS - alive;
        if (wanted > 0) { // raises his arms to call them
            PacketDistributor.sendToPlayersTrackingEntity(boss, new Vine(boss.getId(), -1, SUMMON * 10, 0, 0, 0));
        }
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
            zombie.getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE).setBaseValue(0);
            rising.add(zombie);
            level.addFreshEntity(zombie);
            sound(level, Vec3.atBottomCenterOf(floor), SoundEvents.WARDEN_EMERGE, 1.0F, 1.5F);
            wanted--;
        }
    }

    // Solid ground with room to stand, close to the given height
    static BlockPos floor(ServerLevel level, BlockPos near) {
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
