package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

// Client side: the thorns that burst out of the ground, and the ones the Titan throws
class ZombieThorns {
    private static final class Spike {
        Vec3 base;
        float height;
        int age, delay, life, owner = -1;
        boolean cluster;
    }

    private static final class Dart {
        Vec3 from;
        int target, shot, age;
    }

    private static final int SINK = 6;
    private static final List<Spike> spikes = new ArrayList<>();
    private static final List<Dart> darts = new ArrayList<>();

    private static final List<Spike> floor = new ArrayList<>(); // stays for as long as the server says so
    private static int floorLeft;

    static boolean isEmpty() {
        return spikes.isEmpty() && darts.isEmpty() && floor.isEmpty();
    }

    static void clear() {
        spikes.clear();
        darts.clear();
        floor.clear();
    }

    static void receive(ZombieBossAttacks.Vine vine) {
        Vec3 at = new Vec3(vine.x(), vine.y(), vine.z());
        int data = vine.player(), style = vine.stage();
        if (style == 0) { // one cluster
            add(at, data % 100 / 10.0F, data / 100000, data / 100 % 1000, true);
        } else if (style == 1) { // a ring rolling outwards, 0.8 blocks a tick like the quake
            int max = data / 100;
            float height = data % 100 / 10.0F;
            for (double r = 1.6; r <= max; r += 1.6) {
                int points = (int) (r * ZombieGraphics.pick(1, 2, 2)) + 5;
                for (int i = 0; i < points; i++) {
                    double a = i * Math.PI * 2 / points + r;
                    add(at.add(Math.cos(a) * r, 0, Math.sin(a) * r), height, (int) (r / 0.8), 8, false);
                }
            }
        } else if (style == 5) {
            floorLeft = 40;
            while (floor.size() > data) floor.remove(floor.size() - 1);
            while (floor.size() < data) {
                int i = floor.size();
                Spike spike = add(ZombieBossAttacks.floorSpot(at, i), 1.0F + i % 4 * 0.25F, 0, Integer.MAX_VALUE / 2, true);
                spikes.remove(spike);
                floor.add(spike);
            }
        } else {
            Dart dart = new Dart();
            dart.from = at;
            dart.target = data;
            dart.shot = style - 2;
            darts.add(dart);
        }
    }

    // The bed of thorns the claws drag you into; it lasts until you are let go
    static void patch(int player, Vec3 middle) {
        release(player);
        for (int i = 0; i < 9; i++) {
            double a = i * Math.PI / 4, r = i == 8 ? 0 : 1.7;
            Spike spike = add(middle.add(Math.cos(a) * r, 0, Math.sin(a) * r), i == 8 ? 2.6F : 1.4F + i % 3 * 0.3F,
                    ZombieBossAttacks.HANDS_DRAG / 3 + i, 120, true);
            spike.owner = player;
        }
    }

    static void release(int player) {
        for (Spike spike : spikes) {
            if (spike.owner == player) {
                spike.life = Math.max(0, spike.age - spike.delay);
                spike.owner = -1;
            }
        }
    }

    private static Spike add(Vec3 at, float height, int delay, int life, boolean cluster) {
        Spike spike = new Spike();
        spike.base = ground(at);
        spike.height = height;
        spike.delay = delay;
        spike.life = life;
        spike.cluster = cluster;
        spikes.add(spike);
        return spike;
    }

    // Steps up or down a block so thorns do not float or start buried
    private static Vec3 ground(Vec3 at) {
        var level = Minecraft.getInstance().level;
        BlockPos pos = BlockPos.containing(at.x, at.y + 0.1, at.z);
        if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) return at.add(0, 1, 0);
        BlockPos below = pos.below();
        return level.getBlockState(below).getCollisionShape(level, below).isEmpty() ? at.add(0, -1, 0) : at;
    }

    static void tick(Minecraft mc) {
        if (mc.level == null) {
            clear();
            return;
        }
        if (floorLeft > 0 && --floorLeft == 0) floor.clear();
        for (Spike s : floor) s.age++;
        for (Spike s : spikes) {
            if (++s.age == s.delay + 1) { // dirt flies as it breaks the surface
                var dirt = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.ROOTED_DIRT.defaultBlockState());
                for (int i = 0; i < (s.cluster ? 14 : 2); i++) {
                    mc.level.addParticle(dirt, s.base.x + (mc.level.random.nextDouble() - 0.5), s.base.y + 0.2,
                            s.base.z + (mc.level.random.nextDouble() - 0.5), 0, 0.3, 0);
                }
            }
        }
        spikes.removeIf(s -> s.age > s.delay + s.life + SINK);
        darts.removeIf(d -> ++d.age > 12);
    }

    // Called twice: once for the stalks and once, with another texture, for the pale points
    static void render(PoseStack pose, VertexConsumer out, Minecraft mc, float partial, boolean points) {
        var all = new ArrayList<>(floor);
        all.addAll(spikes);
        for (Spike s : all) {
            float t = s.age + partial - s.delay;
            if (t <= 0) continue;
            float grown = t < 3 ? t / 3 * 1.2F : Math.max(1, 1.2F - (t - 3) * 0.07F); // shoots up, settles
            if (t > s.life) grown *= Mth.clamp(1 - (t - s.life) / SINK, 0, 1);
            if (grown <= 0.02F) continue;
            long seed = BlockPos.containing(s.base).asLong();
            double turn = Math.floorMod(seed, 628L) / 100.0;
            thorn(pose, out, mc, s.base, turn, 0.2, s.height * grown, points);
            if (!s.cluster) continue;
            int sides = ZombieGraphics.pick(3, 4, 6);
            for (int i = 0; i < sides; i++) {
                double a = turn + i * Math.PI * 2 / sides, r = 0.3 + s.height * 0.1;
                thorn(pose, out, mc, s.base.add(Math.cos(a) * r, 0, Math.sin(a) * r), a, 0.75,
                        s.height * grown * (0.4F + i % 3 * 0.12F), points);
            }
        }
        for (Dart d : darts) {
            Entity target = mc.level.getEntity(d.target);
            if (target == null) continue;
            double t = Math.min(1, (d.age + partial) / 12.0);
            Vec3 end = target.getPosition(partial).add(0, 1, 0);
            Vec3 head = flight(d, end, t), tail = flight(d, end, Math.max(0, t - 0.14));
            Vec3 neck = tail.lerp(head, 0.6);
            if (points) ZombieVineRenderer.piece(pose, out, mc, neck, head, 0.7F);
            else ZombieVineRenderer.piece(pose, out, mc, tail, neck, 1.4F);
        }
    }

    // The same curve the server uses to decide where the thorn is
    private static Vec3 flight(Dart d, Vec3 end, double t) {
        double side = (d.shot - 1) * 3 * Math.sin(t * Math.PI);
        return d.from.lerp(end, t).add(side, Math.sin(t * Math.PI) * 2, -side);
    }

    // A curved, tapering thorn; lean is how far it bends away from upright
    private static void thorn(PoseStack pose, VertexConsumer out, Minecraft mc, Vec3 base, double turn,
            double lean, float height, boolean points) {
        double x = Math.cos(turn) * lean * height, z = Math.sin(turn) * lean * height;
        Vec3 low = base.add(x * 0.2, height * 0.45, z * 0.2);
        Vec3 high = base.add(x * 0.45, height * 0.75, z * 0.45);
        float thick = 0.4F + height * 0.45F;
        if (points) {
            ZombieVineRenderer.piece(pose, out, mc, high, base.add(x * 0.8, height, z * 0.8), thick * 0.35F);
        } else {
            ZombieVineRenderer.piece(pose, out, mc, base.add(0, 0.05, 0), low, thick);
            ZombieVineRenderer.piece(pose, out, mc, low, high, thick * 0.65F);
        }
    }
}
