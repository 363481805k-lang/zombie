package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3f;

// Three area attacks and three normal attacks. One runs at a time (20 ticks = 1 second)
class ZombieBossMoves {
    // Area: QUAKE, ERUPTION, NOVA. Normal: VOLLEY, LEAP, SWEEP
    static final int QUAKE = 0, ERUPTION = 1, NOVA = 2, VOLLEY = 3, LEAP = 4, SWEEP = 5;
    static final int COUNT = 6;

    private static final DustParticleOptions RED = new DustParticleOptions(new Vector3f(1.0F, 0.1F, 0.1F), 2.5F);
    private static final DustParticleOptions PINK = new DustParticleOptions(new Vector3f(1.0F, 0.4F, 0.7F), 4.0F);
    private static final DustParticleOptions YELLOW = new DustParticleOptions(new Vector3f(1.0F, 0.85F, 0.1F), 3.0F);

    private static final class Move {
        Zombie boss;
        int kind, age;
        Vec3 origin, facing;
        final List<Vec3> spots = new ArrayList<>();
        final List<ServerPlayer> targets = new ArrayList<>();
        final List<String> hit = new ArrayList<>(); // so one ring or landing hits once
    }

    private static Move move;

    static boolean busy() {
        return move != null;
    }

    static void clear() {
        move = null;
    }

    static void start(ServerLevel level, Zombie boss, List<ServerPlayer> targets, int kind) {
        Move m = new Move();
        m.boss = boss;
        m.kind = kind;
        m.origin = boss.position();
        m.targets.addAll(targets);
        ServerPlayer first = targets.get(level.random.nextInt(targets.size()));
        Vec3 to = first.position().subtract(m.origin).multiply(1, 0, 1);
        m.facing = to.lengthSqr() > 0.01 ? to.normalize() : new Vec3(0, 0, 1);
        face(boss, m.facing);
        move = m;

        String warning = switch (kind) {
            case QUAKE -> "QUAKE! Jump over the rings!";
            case ERUPTION -> "Roots are coming up! Leave the red circles!";
            case NOVA -> "The OverGrowth gathers pollen... brace yourself!";
            case VOLLEY -> "Thorns are hunting you!";
            case LEAP -> "The OverGrowth is about to leap!";
            default -> "The OverGrowth swings! Get behind him or away!";
        };
        for (ServerPlayer player : targets) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(warning), true);
        }

        if (kind == ERUPTION) {
            for (ServerPlayer player : targets) m.spots.add(player.position());
            for (int i = 0; i < 8; i++) {
                double a = level.random.nextDouble() * Math.PI * 2, d = 4 + level.random.nextDouble() * 10;
                BlockPos floor = ZombieBossAttacks.floor(level,
                        BlockPos.containing(m.origin.add(Math.cos(a) * d, 0, Math.sin(a) * d)));
                if (floor != null) m.spots.add(Vec3.atBottomCenterOf(floor));
            }
        }
        if (kind == LEAP) m.spots.add(first.position());

        // Body animation, borrowed from the closest existing pose
        int pose = switch (kind) {
            case QUAKE -> ZombieBossAttacks.HANDS;
            case ERUPTION -> ZombieBossAttacks.WALL;
            case NOVA -> ZombieBossAnimation.ROAR;
            case VOLLEY -> ZombieBossAttacks.SNARE;
            case SWEEP -> ZombieBossAttacks.TENDRIL;
            default -> ZombieBossAnimation.COIL;
        };
        PacketDistributor.sendToPlayersTrackingEntity(boss, new ZombieBossAttacks.Vine(boss.getId(), -1,
                ZombieBossAttacks.POSE * 10, pose, kind == QUAKE || kind == ERUPTION ? 30 : 20, 0));
        sound(level, m.origin, SoundEvents.EVOKER_PREPARE_ATTACK, 3.0F, 0.5F);
    }

    static void tick() {
        if (move == null) return;
        Move m = move;
        if (!m.boss.isAlive() || m.boss.isRemoved() || !(m.boss.level() instanceof ServerLevel level)) {
            move = null;
            return;
        }
        m.age++;
        m.targets.removeIf(p -> !ZombieBossAttacks.fair(p) || p.hasDisconnected() || p.level() != level);
        if (m.kind != LEAP) {
            m.boss.getNavigation().stop();
            face(m.boss, m.facing);
        }
        boolean more = switch (m.kind) {
            case QUAKE -> quake(level, m);
            case ERUPTION -> eruption(level, m);
            case NOVA -> nova(level, m);
            case VOLLEY -> volley(level, m);
            case LEAP -> leap(level, m);
            default -> sweep(level, m);
        };
        if (!more) move = null;
    }

    // Three shockwaves roll out, 15 ticks apart
    private static boolean quake(ServerLevel level, Move m) {
        if (m.age < 30) {
            if (m.age % 4 == 0) circle(level, RED, m.origin, 4, 32);
            return true;
        }
        for (int wave = 0; wave < 3; wave++) {
            int since = m.age - 30 - wave * 15;
            if (since < 0) continue;
            double r = since * 0.8;
            if (r > 18) continue;
            if (since == 0) sound(level, m.origin, SoundEvents.GENERIC_EXPLODE.value(), 3.0F, 0.6F);
            circle(level, dirt(), m.origin, r, (int) (r * 6) + 12);
            circle(level, ParticleTypes.CLOUD, m.origin, r, (int) (r * 2) + 8);
            for (ServerPlayer p : m.targets) {
                double d = flat(p.position(), m.origin);
                // jumping clears it
                if (Math.abs(d - r) < 0.9 && p.getY() < m.origin.y + 0.4 && once(m, wave + ":" + p.getId())) {
                    hit(level, m, p, 5, false);
                    p.push(0, 0.6, 0);
                    p.hurtMarked = true;
                }
            }
        }
        return m.age < 30 + 2 * 15 + 23;
    }

    private static boolean eruption(ServerLevel level, Move m) {
        if (m.age < 30) {
            if (m.age % 3 == 0) for (Vec3 spot : m.spots) circle(level, RED, spot, 3, 28);
            return true;
        }
        sound(level, m.origin, SoundEvents.EVOKER_FANGS_ATTACK, 3.0F, 0.5F);
        for (Vec3 spot : m.spots) {
            for (double y = 0; y < 5; y += 0.35) { // a tapering spike of roots
                double w = 1.4 * (1 - y / 5);
                level.sendParticles(dirt(), spot.x, spot.y + y, spot.z, 14, w, 0.1, w, 0.05);
            }
            level.sendParticles(ParticleTypes.EXPLOSION, spot.x, spot.y + 0.5, spot.z, 2, 0.8, 0.2, 0.8, 0);
            for (ServerPlayer p : m.targets) {
                if (flat(p.position(), spot) < 3 && Math.abs(p.getY() - spot.y) < 4 && once(m, "e" + p.getId())) {
                    hit(level, m, p, 7, false);
                    p.push(0, 0.9, 0);
                    p.hurtMarked = true;
                }
            }
        }
        return false;
    }

    // Cannot be dodged
    private static boolean nova(ServerLevel level, Move m) {
        Vec3 chest = m.origin.add(0, 3.5, 0);
        if (m.age < 40) {
            double r = 7 * (1 - m.age / 40.0) + 1; // pollen drawn inwards
            if (m.age % 2 == 0) for (int i = 0; i < 6; i++) circle(level, YELLOW, m.origin.add(0, i, 0), r, 20);
            if (m.age % 10 == 0) sound(level, chest, SoundEvents.WARDEN_HEARTBEAT, 4.0F, 1.0F);
            return true;
        }
        int since = m.age - 40;
        if (since == 0) {
            sound(level, chest, SoundEvents.GENERIC_EXPLODE.value(), 4.0F, 1.2F);
            level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, chest.x, chest.y, chest.z, 2, 1, 1, 1, 0);
            for (ServerPlayer p : m.targets) {
                hit(level, m, p, 4, true);
                p.addEffect(new MobEffectInstance(MobEffects.POISON, 60));
                p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 1));
            }
        }
        double r = 2 + since * 2.0;
        for (int i = -3; i <= 3; i++) { // an expanding dome
            double a = i * Math.PI / 8;
            circle(level, since % 2 == 0 ? PINK : YELLOW, chest.add(0, Math.sin(a) * r * 0.5, 0),
                    Math.cos(a) * r, 24);
        }
        return since < 8;
    }

    // Three homing thorns for every player. Cannot be dodged
    private static boolean volley(ServerLevel level, Move m) {
        Vec3 from = m.origin.add(0, 5, 0);
        for (ServerPlayer p : m.targets) {
            for (int shot = 0; shot < 3; shot++) {
                int since = m.age - 20 - shot * 8;
                if (since < 0 || since > 12) continue;
                if (since == 0) sound(level, from, SoundEvents.ARROW_SHOOT, 2.0F, 0.6F);
                double t = since / 12.0;
                double side = (shot - 1) * 3 * Math.sin(t * Math.PI);
                Vec3 at = from.lerp(p.position().add(0, 1, 0), t).add(side, Math.sin(t * Math.PI) * 2, -side);
                level.sendParticles(PINK, at.x, at.y, at.z, 8, 0.2, 0.2, 0.2, 0);
                level.sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 12, 0.3, 0.3, 0.3, 0.1);
                if (since == 12) {
                    hit(level, m, p, 2, true);
                    sound(level, at, SoundEvents.THORNS_HIT, 2.0F, 0.7F);
                }
            }
        }
        return m.age < 20 + 2 * 8 + 12;
    }

    private static boolean leap(ServerLevel level, Move m) {
        Vec3 spot = m.spots.get(0);
        if (m.age < 20) {
            m.boss.getNavigation().stop();
            if (m.age % 3 == 0) circle(level, RED, spot, 5, 40);
            return true;
        }
        if (m.age == 20) {
            Vec3 to = spot.subtract(m.boss.position()).multiply(1, 0, 1);
            double distance = to.length();
            if (distance > 0.1) {
                Vec3 v = to.scale(Math.min(3.5, distance / 8.6) / distance);
                m.boss.setDeltaMovement(v.x, 0.75, v.z);
                m.boss.hurtMarked = true;
                face(m.boss, to.normalize());
            }
            sound(level, m.boss.position(), SoundEvents.RAVAGER_ROAR, 4.0F, 0.9F);
            return true;
        }
        if (m.age < 26 || !m.boss.onGround() && m.age < 60) return true;
        Vec3 at = m.boss.position();
        sound(level, at, SoundEvents.GENERIC_EXPLODE.value(), 4.0F, 0.5F);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, at.x, at.y + 0.5, at.z, 1, 0, 0, 0, 0);
        for (double r = 1; r <= 5; r++) circle(level, dirt(), at, r, (int) r * 14);
        for (ServerPlayer p : m.targets) {
            if (flat(p.position(), at) < 5 && Math.abs(p.getY() - at.y) < 3) {
                hit(level, m, p, 8, false);
                knock(p, at, 1.2);
            }
        }
        return false;
    }

    // A wide swing across the 140 degrees in front of him
    private static boolean sweep(ServerLevel level, Move m) {
        double middle = Math.atan2(m.facing.z, m.facing.x), half = Math.toRadians(70);
        if (m.age < 20) {
            if (m.age % 3 == 0) {
                for (int i = -10; i <= 10; i++) {
                    double a = middle + half * i / 10;
                    dot(level, RED, m.origin.add(Math.cos(a) * 9, 0.2, Math.sin(a) * 9));
                }
                for (double r = 2; r < 9; r++) {
                    dot(level, RED, m.origin.add(Math.cos(middle - half) * r, 0.2, Math.sin(middle - half) * r));
                    dot(level, RED, m.origin.add(Math.cos(middle + half) * r, 0.2, Math.sin(middle + half) * r));
                }
            }
            return true;
        }
        int since = m.age - 20;
        double a = middle - half + half * 2 * since / 6.0; // the arc is drawn as it travels
        for (double r = 2; r <= 9; r += 0.7) {
            Vec3 at = m.origin.add(Math.cos(a) * r, 1.2, Math.sin(a) * r);
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, at.x, at.y, at.z, 1, 0, 0, 0, 0);
            level.sendParticles(PINK, at.x, at.y, at.z, 4, 0.4, 0.3, 0.4, 0);
        }
        if (since == 0) {
            sound(level, m.origin, SoundEvents.PLAYER_ATTACK_SWEEP, 4.0F, 0.5F);
            for (ServerPlayer p : m.targets) {
                Vec3 to = p.position().subtract(m.origin).multiply(1, 0, 1);
                if (to.length() < 9.5 && to.normalize().dot(m.facing) > Math.cos(half)
                        && Math.abs(p.getY() - m.origin.y) < 3) {
                    hit(level, m, p, 7, false);
                    knock(p, m.origin, 1.5);
                }
            }
        }
        return since < 6;
    }

    private static void hit(ServerLevel level, Move m, ServerPlayer player, float amount, boolean sure) {
        if (sure) player.invulnerableTime = 0; // an earlier hit cannot swallow this one
        player.hurt(level.damageSources().indirectMagic(m.boss, m.boss), amount * ZombiePhase.damage(m.boss));
    }

    private static void knock(ServerPlayer player, Vec3 from, double strength) {
        Vec3 away = player.position().subtract(from).multiply(1, 0, 1).normalize();
        player.push(away.x * strength, 0.5, away.z * strength);
        player.hurtMarked = true;
    }

    private static boolean once(Move m, String key) {
        if (m.hit.contains(key)) return false;
        m.hit.add(key);
        return true;
    }

    private static double flat(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    private static void face(Zombie boss, Vec3 direction) {
        float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        boss.setYRot(yaw);
        boss.setYBodyRot(yaw);
        boss.setYHeadRot(yaw);
    }

    private static BlockParticleOption dirt() {
        return new BlockParticleOption(ParticleTypes.BLOCK, Blocks.ROOTED_DIRT.defaultBlockState());
    }

    private static void dot(ServerLevel level, ParticleOptions type, Vec3 at) {
        level.sendParticles(type, at.x, at.y, at.z, 1, 0, 0, 0, 0);
    }

    private static void circle(ServerLevel level, ParticleOptions type, Vec3 middle, double r, int points) {
        for (int i = 0; i < points; i++) {
            double a = i * Math.PI * 2 / points;
            dot(level, type, middle.add(Math.cos(a) * r, 0.2, Math.sin(a) * r));
        }
    }

    private static void sound(ServerLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.HOSTILE, volume, pitch);
    }
}
