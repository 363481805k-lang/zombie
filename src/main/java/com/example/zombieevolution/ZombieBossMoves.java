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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3f;

// Three area attacks, three normal attacks the grab and the cannon. One runs at a time (20 ticks = 1 second)
class ZombieBossMoves {
    // Area: QUAKE, ERUPTION, NOVA. Normal: VOLLEY, LEAP, SWEEP
    static final int QUAKE = 0, ERUPTION = 1, NOVA = 2, VOLLEY = 3, LEAP = 4, SWEEP = 5, GRAB = 6, CANNON = 7;
    static final int COUNT = 8;

    private static final DustParticleOptions RED = new DustParticleOptions(new Vector3f(1.0F, 0.1F, 0.1F), 2.5F);
    private static final DustParticleOptions PINK = new DustParticleOptions(new Vector3f(1.0F, 0.4F, 0.7F), 4.0F);
    private static final DustParticleOptions YELLOW = new DustParticleOptions(new Vector3f(1.0F, 0.85F, 0.1F), 3.0F);

    private static final class Move {
        Zombie boss;
        int kind, age;
        Vec3 origin, facing, from;
        double start; // the angle the sweeping arm sets out from
        final List<Vec3> spots = new ArrayList<>();
        final List<ServerPlayer> targets = new ArrayList<>();
        final java.util.Map<ServerPlayer, Vec3> grabbed = new java.util.HashMap<>(); // where each was taken
        final List<Shot> shots = new java.util.ArrayList<>(); // zombies still in the air
        final List<String> hit = new ArrayList<>(); // so one ring or landing hits once
    }

    private static Move move;

    static boolean busy() {
        return move != null;
    }

    private record Shot(Zombie zombie, Vec3 velocity, int until) { }

    static void clear() {
        if (move != null) move.shots.forEach(shot -> shot.zombie().setNoAi(false));
        if (move != null && !move.boss.isRemoved()) { // nothing to tell once he is unloaded
            for (ServerPlayer p : move.grabbed.keySet()) letGo(move, p);
        }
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
            case GRAB -> "A vine has you! There is no escape!";
            case CANNON -> "The OverGrowth is taking aim!";
            default -> "The OverGrowth sweeps the whole arena! JUMP!";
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
        if (kind == ERUPTION) {
            for (Vec3 spot : m.spots) { // small points show where, then the great thorns burst up
                ZombieBossAttacks.spikes(boss, spot, 0.8F, 0, 30);
                ZombieBossAttacks.spikes(boss, spot, 5.5F, 30, 30);
            }
        }
        if (kind == LEAP) m.spots.add(first.position());
        if (kind == SWEEP) {
            m.from = m.origin;
            BlockPos arena = level == level.getServer().overworld() ? ZombieBoss.arenaCenter(level) : null;
            if (arena != null && arena.getCenter().distanceTo(m.from) < 64) m.origin = Vec3.atBottomCenterOf(arena);
            // sets out a quarter turn before whoever he picked, so they see it coming
            Vec3 toward = first.position().subtract(m.origin);
            int degrees = (int) Math.round(Math.toDegrees(Math.atan2(toward.z, toward.x))) - 90;
            m.start = Math.toRadians(degrees);
            send(m, ZombieBossAttacks.SWIPE * 10, degrees, m.origin);
        }
        if (kind == CANNON) send(m, ZombieBossAttacks.CANNON * 10, first.getId(), m.origin);
        if (kind == GRAB) {
            for (ServerPlayer p : targets) {
                ZombieBossAttacks.free(p);
                p.stopRiding();
                Vec3 under = p.position(); // caught mid-jump, you still come down on the ground
                for (int i = 0; i < 10 && level.noCollision(p, p.getBoundingBox()
                        .move(under.subtract(p.position())).move(0, -0.5, 0)); i++) under = under.add(0, -0.5, 0);
                m.grabbed.put(p, under);
                grab(m, p, ZombieBossAttacks.WARN);
            }
        }

        // Body animation, borrowed from the closest existing pose
        int pose = switch (kind) {
            case QUAKE -> ZombieBossAttacks.HANDS;
            case ERUPTION -> ZombieBossAttacks.WALL;
            case NOVA -> ZombieBossAnimation.ROAR;
            case VOLLEY -> ZombieBossAttacks.SNARE;
            case SWEEP -> ZombieBossAttacks.TENDRIL;
            case GRAB -> ZombieBossAttacks.WALL;
            case CANNON -> ZombieBossAttacks.SNARE;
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
            clear();
            return;
        }
        m.age++;
        m.grabbed.keySet().removeIf(p -> {
            if (ZombieBossAttacks.fair(p) && !p.hasDisconnected() && p.level() == level) return false;
            letGo(m, p);
            return true;
        });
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
            case GRAB -> slam(level, m);
            case CANNON -> cannon(level, m);
            default -> sweep(level, m);
        };
        if (!more) clear();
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
            if (since == 0) ZombieBossAttacks.ring(m.boss, m.origin, 18, 1.5F);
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
            ZombieBossAttacks.ring(m.boss, m.origin, 10, 2.8F);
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
                if (since == 0) {
                    sound(level, from, SoundEvents.ARROW_SHOOT, 2.0F, 0.6F);
                    ZombieBossAttacks.dart(m.boss, from, p, shot);
                }
                double t = since / 12.0;
                double side = (shot - 1) * 3 * Math.sin(t * Math.PI);
                Vec3 at = from.lerp(p.position().add(0, 1, 0), t).add(side, Math.sin(t * Math.PI) * 2, -side);
                level.sendParticles(PINK, at.x, at.y, at.z, 8, 0.2, 0.2, 0.2, 0);
                level.sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 12, 0.3, 0.3, 0.3, 0.1);
                if (since == 12) {
                    hit(level, m, p, 2, true);
                    ZombieBossAttacks.spikes(m.boss, p.position(), 1.4F, 0, 10);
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
            if (m.age % 3 == 0) circle(level, RED, spot, 6, 48);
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
        ZombieBossAttacks.ring(m.boss, at, 7, 2.4F);
        for (ServerPlayer p : m.targets) {
            if (flat(p.position(), at) < 6 && Math.abs(p.getY() - at.y) < 3) {
                hit(level, m, p, 14, false); // the leap slam
                knock(p, at, 1.2);
            }
        }
        return false;
    }

    // He is hauled to the middle and drags one huge arm right round the floor
    private static boolean sweep(ServerLevel level, Move m) {
        if (m.age <= ZombieBossAttacks.SWIPE_HAUL) {
            double t = m.age / (double) ZombieBossAttacks.SWIPE_HAUL;
            Vec3 at = m.from.lerp(m.origin, t * t * (3 - 2 * t));
            m.boss.setPos(at.x, at.y + Math.sin(t * Math.PI) * 3, at.z);
            m.boss.setDeltaMovement(Vec3.ZERO);
            if (m.age == ZombieBossAttacks.SWIPE_HAUL) sound(level, m.origin, SoundEvents.RAVAGER_ROAR, 4.0F, 0.6F);
        }
        int since = m.age - ZombieBossAttacks.SWIPE_START;
        double now = ZombieBossAttacks.swept(since), before = ZombieBossAttacks.swept(since - 1);
        double a = m.start + now;
        m.facing = new Vec3(Math.cos(a), 0, Math.sin(a)); // he turns with the swing
        if (since <= 0 || since > ZombieBossAttacks.SWIPE_TIME) {
            return m.age < ZombieBossAttacks.SWIPE_START + ZombieBossAttacks.SWIPE_TIME + 8;
        }
        if (since % 12 == 1) sound(level, m.origin, SoundEvents.PLAYER_ATTACK_SWEEP, 4.0F, 0.5F);
        for (double r = 4; r <= 28; r += 4) {
            Vec3 at = m.origin.add(m.facing.scale(r));
            level.sendParticles(dirt(), at.x, at.y + 0.2, at.z, 6, 0.4, 0.1, 0.4, 0.2);
            if (since % 3 == 0) ZombieBossAttacks.spikes(m.boss, at, 1.2F, 0, 8);
        }
        for (ServerPlayer p : m.targets) {
            double angle = Math.atan2(p.getZ() - m.origin.z, p.getX() - m.origin.x) - m.start;
            double turn = angle - Math.floor(angle / (Math.PI * 2)) * Math.PI * 2;
            // jumping clears it
            double out = flat(p.position(), m.origin);
                double arm = Math.asin(Math.min(1, 1.3 / Math.max(1.3, out))); // the arm is thick, not a line
                boolean reached = turn >= before - arm && turn < now + arm
                        || since == 1 && turn > Math.PI * 2 - arm;
                if (reached && out < 29.5
                    && p.getY() < m.origin.y + 0.7 && once(m, "s" + p.getId())) {
                hit(level, m, p, 7, true);
                knock(p, m.origin, 1.2);
            }
        }
        return true;
    }

    // A back tendril becomes a cannon and fires four zombies
    private static boolean cannon(ServerLevel level, Move m) {
        if (m.targets.isEmpty()) return false;
        int shot = (m.age - 30) / 10;
        ServerPlayer p = m.targets.get(Math.max(0, shot) % m.targets.size());
        Vec3 to = p.position().subtract(m.origin).multiply(1, 0, 1);
        if (to.lengthSqr() > 0.01) m.facing = to.normalize();
        if (m.age >= 30 && m.age <= 60 && m.age % 10 == 0) fire(level, m, p);
        m.shots.removeIf(flying -> !fly(level, m, flying));
        return m.age < ZombieBossAttacks.GUN_END || !m.shots.isEmpty();
    }

    private static void fire(ServerLevel level, Move m, ServerPlayer p) {
        // never more than a dozen of his zombies at once
        if (level.getEntitiesOfClass(Zombie.class, m.boss.getBoundingBox().inflate(64),
                z -> z.isAlive() && z.getPersistentData().getBoolean(ZombieBossAttacks.MINION)).size() >= 12) return;
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) return;
        Vec3 muzzle = ZombieBossAttacks.muzzle(m.boss.position(), m.facing);
        zombie.moveTo(muzzle.x, muzzle.y - 1, muzzle.z, m.boss.getYRot(), 0);
        zombie.getPersistentData().putBoolean(ZombieBossAttacks.MINION, true);
        zombie.getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE).setBaseValue(0);
        // straight at where you stand right now: keep moving to get out of the way
        Vec3 velocity = p.position().add(0, 0.9, 0).subtract(zombie.position().add(0, 0.9, 0)).normalize().scale(1.4);
        zombie.setNoAi(true); // flies dead straight until it hits something
        zombie.setTarget(p);
        m.shots.add(new Shot(zombie, velocity, m.age + 30));
        level.addFreshEntity(zombie);
        send(m, ZombieBossAttacks.CANNON * 10 + 1, p.getId(), muzzle);
        sound(level, muzzle, SoundEvents.GENERIC_EXPLODE.value(), 3.0F, 1.4F);
        level.sendParticles(ParticleTypes.EXPLOSION, muzzle.x, muzzle.y, muzzle.z, 2, 0.3, 0.3, 0.3, 0);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, muzzle.x, muzzle.y, muzzle.z, 20, 0.3, 0.3, 0.3, 0.1);
    }

    // False once this zombie has hit someone, struck something solid or run out of range
    private static boolean fly(ServerLevel level, Move m, Shot shot) {
        Zombie zombie = shot.zombie();
        if (!zombie.isAlive()) return false;
        for (int step = 0; step < 2; step++) { // two half steps, so it cannot skip past you
            Vec3 next = zombie.position().add(shot.velocity().scale(0.5));
            if (m.age >= shot.until()
                    || !level.noCollision(zombie, zombie.getBoundingBox().move(next.subtract(zombie.position())))) {
                return land(zombie);
            }
            zombie.setPos(next.x, next.y, next.z);
            for (ServerPlayer p : level.players()) {
                if (ZombieBossAttacks.fair(p) && p.getBoundingBox().inflate(0.2).intersects(zombie.getBoundingBox())) {
                    hit(level, m, p, 6, true);
                    knock(p, zombie.position().subtract(shot.velocity()), 0.9);
                    sound(level, p.position(), SoundEvents.PLAYER_ATTACK_KNOCKBACK, 2.0F, 0.7F);
                    return land(zombie);
                }
            }
        }
        return true;
    }

    // Back to being an ordinary zombie, wherever it ended up
    private static boolean land(Zombie zombie) {
        zombie.setNoAi(false);
        zombie.resetFallDistance();
        return false;
    }

    private static void send(Move m, int code, int data, Vec3 at) {
        PacketDistributor.sendToPlayersTrackingEntity(m.boss,
                new ZombieBossAttacks.Vine(m.boss.getId(), data, code, at.x, at.y, at.z));
    }

    // The vine wraps you, hoists you up and drives you into the floor. Cannot be dodged
    private static boolean slam(ServerLevel level, Move m) {
        int taken = 15, impact = taken + ZombieBossAttacks.LIFT + ZombieBossAttacks.HANG + ZombieBossAttacks.SLAM;
        for (var entry : m.grabbed.entrySet()) {
            ServerPlayer p = entry.getKey();
            Vec3 spot = entry.getValue();
            p.resetFallDistance(); // the slam is the damage, not the fall
            if (m.age == taken) {
                grab(m, p, ZombieBossAttacks.HOLD);
                sound(level, spot, SoundEvents.EVOKER_FANGS_ATTACK, 2.0F, 0.6F);
            }
            if (m.age == impact) {
                // the player's own game does the moving; this catches anyone who did not follow
                if (p.position().distanceToSqr(spot) > 4) p.teleportTo(spot.x, spot.y, spot.z);
                hit(level, m, p, 13, true);
                sound(level, spot, SoundEvents.GENERIC_EXPLODE.value(), 3.0F, 0.6F);
                level.sendParticles(ParticleTypes.EXPLOSION, spot.x, spot.y + 0.5, spot.z, 4, 1, 0.3, 1, 0);
                level.sendParticles(dirt(), spot.x, spot.y + 0.3, spot.z, 150, 1.5, 0.5, 1.5, 0.4);
                ZombieBossAttacks.ring(m.boss, spot, 4, 2.0F);
            }
        }
        return m.age < impact + 4 && !m.grabbed.isEmpty();
    }

    private static void grab(Move m, ServerPlayer player, int stage) {
        Vec3 spot = m.grabbed.get(player);
        PacketDistributor.sendToPlayersTrackingEntity(m.boss, new ZombieBossAttacks.Vine(m.boss.getId(),
                player.getId(), ZombieBossAttacks.GRAB * 10 + stage, spot.x, spot.y, spot.z));
    }

    private static void letGo(Move m, ServerPlayer player) {
        grab(m, player, ZombieBossAttacks.RELEASE);
    }

    private static void hit(ServerLevel level, Move m, ServerPlayer player, float amount, boolean sure) {
        if (sure) player.invulnerableTime = 0; // an earlier hit cannot swallow this one
        // the pollen blast and the hunting thorns are sorcery and go through armour; the rest is brute force
        var source = m.kind == NOVA || m.kind == VOLLEY ? level.damageSources().indirectMagic(m.boss, m.boss)
                : ZombieBossAttacks.physical(level, m.boss);
        player.hurt(source, amount * ZombiePhase.damage(m.boss));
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
