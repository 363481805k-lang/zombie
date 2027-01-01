package com.example.zombieevolution;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

// Client side: the great sweeping arm and the tendril cannon
class ZombieArms {
    private static ZombieBossAttacks.Vine sweep, gun;
    private static int sweepAge, gunAge, sinceShot, target;

    // hearts held up by vines, and how long since the server last mentioned each
    private static final java.util.Map<Vec3, Integer> hearts = new java.util.HashMap<>();

    static boolean isEmpty() {
        return sweep == null && gun == null && hearts.isEmpty();
    }

    static void clear() {
        sweep = null;
        gun = null;
        hearts.clear();
    }

    // True while one of his back tendrils is busy being a cannon
    static boolean gunning(int boss) {
        return gun != null && gun.boss() == boss;
    }

    static void receive(ZombieBossAttacks.Vine vine) {
        if (vine.kind() == ZombieBossAttacks.HEART) {
            hearts.put(new Vec3(vine.x(), vine.y(), vine.z()), 0);
        } else if (vine.kind() == ZombieBossAttacks.SWIPE) {
            sweep = vine;
            sweepAge = 0;
        } else {
            if (vine.stage() == 0) {
                gun = vine;
                gunAge = 0;
                sinceShot = 100;
            } else {
                sinceShot = 0;
            }
            target = vine.player();
        }
    }

    static void tick() {
        if (sweep != null && ++sweepAge > ZombieBossAttacks.SWIPE_START + ZombieBossAttacks.SWIPE_TIME + 8) sweep = null;
        sinceShot++;
        hearts.entrySet().removeIf(e -> {
            e.setValue(e.getValue() + 1);
            return e.getValue() > 60 // or sooner, once the heart is gone
                    || Minecraft.getInstance().level == null
                    || Minecraft.getInstance().level.getBlockState(net.minecraft.core.BlockPos.containing(e.getKey())).isAir();
        });
        if (gun != null && ++gunAge > ZombieBossAttacks.GUN_END) gun = null;
    }

    // Three thorny strands twisting up from the ground, closing over the heart like a fist
    private static void cradle(PoseStack pose, VertexConsumer out, Minecraft mc, Vec3 heart, float age) {
        Vec3 ground = heart.add(0, -3.5, 0);
        for (int strand = 0; strand < 3; strand++) {
            double offset = strand * Math.PI * 2 / 3;
            Vec3 last = ground.add(Math.cos(offset) * 1.7, 0.1, Math.sin(offset) * 1.7); // root spreading out
            for (int i = 0; i <= 14; i++) {
                double t = i / 14.0, a = offset + t * 7;
                double r = i == 14 ? 0.2 : 0.8 + Math.sin(age * 0.15 + i + strand) * 0.05;
                Vec3 next = ground.add(Math.cos(a) * r, 0.2 + t * 4.1, Math.sin(a) * r);
                ZombieVineRenderer.piece(pose, out, mc, last, next, 1.7F - i * 0.07F);
                last = next;
            }
        }
    }

    static void render(PoseStack pose, VertexConsumer out, Minecraft mc, float partial) {
        for (Vec3 heart : hearts.keySet()) cradle(pose, out, mc, heart, mc.level.getGameTime() + partial);
        if (sweep != null && mc.level.getEntity(sweep.boss()) instanceof LivingEntity boss && boss.isAlive()) {
            float age = sweepAge + partial;
            float reach = Mth.clamp((age - ZombieBossAttacks.SWIPE_HAUL)
                    / (ZombieBossAttacks.SWIPE_START - ZombieBossAttacks.SWIPE_HAUL), 0, 1);
            if (reach > 0) {
                double a = Math.toRadians(sweep.player())
                        + ZombieBossAttacks.swept(age - ZombieBossAttacks.SWIPE_START);
                Vec3 middle = new Vec3(sweep.x(), sweep.y(), sweep.z());
                Vec3 along = new Vec3(Math.cos(a), 0, Math.sin(a));
                Vec3 last = boss.getPosition(partial).add(0, 3.5, 0);
                for (int i = 1; i <= 18; i++) { // drops from his back, then skims the floor
                    double r = 1 + 28.0 * i / 18 * reach;
                    Vec3 next = middle.add(along.scale(r)).add(0, 0.5 + Math.max(0, 3 - i) * 0.6, 0);
                    ZombieVineRenderer.piece(pose, out, mc, last, next, 3.2F - i * 0.11F);
                    ZombieVineRenderer.piece(pose, out, mc, next, next.add(0, 1.1 + i % 2 * 0.5, 0), 0.7F);
                    last = next;
                }
            }
        }
        if (gun != null && mc.level.getEntity(gun.boss()) instanceof LivingEntity boss && boss.isAlive()) {
            float age = gunAge + partial;
            float formed = Mth.clamp(age / 15, 0, 1);
            float yaw = boss.yBodyRot * Mth.DEG_TO_RAD;
            Vec3 ahead = new Vec3(-Mth.sin(yaw), 0, Mth.cos(yaw)), side = new Vec3(Mth.cos(yaw), 0, Mth.sin(yaw));
            Vec3 feet = boss.getPosition(partial);
            Vec3 muzzle = ZombieBossAttacks.muzzle(feet, ahead);
            var victim = mc.level.getEntity(target);
            Vec3 aim = victim == null ? ahead : victim.getPosition(partial).add(0, 1, 0).subtract(muzzle).normalize();
            float kick = Math.max(0, 1 - (sinceShot + partial) / 6) * 0.9F; // recoil
            Vec3 mouth = muzzle.subtract(aim.scale(kick));
            Vec3 breech = mouth.subtract(aim.scale(2.4 * formed));
            Vec3 root = feet.add(0, 4.8, 0).subtract(ahead.scale(0.8)).add(side.scale(0.6));
            ZombieVineRenderer.rope(pose, out, mc, root, breech, formed, 1.8, 0.05, age, 1.8F);
            if (formed < 1) return;
            ZombieVineRenderer.piece(pose, out, mc, breech, mouth, 3.2F); // the barrel
            for (double at : new double[] {0, 0.55, 0.92}) { // thick bands round it
                Vec3 band = breech.lerp(mouth, at);
                ZombieVineRenderer.piece(pose, out, mc, band, band.add(aim.scale(0.25)), 4.4F);
            }
        }
    }
}
