package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

// The Bloom Worm's fifteen newer attacks. Only shapes and timing live here, shared by the server and the
// renderer, so what you see is exactly what hits you
final class WormAttacks {
    // whole body attacks, there from the start
    static final int TAILSLAM = 19, COIL = 20, ROLL = 21, CYCLONE = 22, SLITHER = 23, TIMBER = 24;
    // unlocked below 80% health
    static final int FISSURE = 25, SKYTHORNS = 26, BLOOMS = 27;
    // below 55%
    static final int GEYSERS = 28, PETALS = 29, SPIRAL = 30;
    // below 30%
    static final int METEORS = 31, QUAKE = 32, CAGE = 33;

    static final int SEGMENTS = 27, WARN = 22;

    // something that hurts this tick
    record Hit(Vec3 at, double radius, float damage, double lift) {}

    static boolean is(int state) {
        return state >= TAILSLAM && state <= CAGE;
    }

    static boolean body(int state) {
        return state >= TAILSLAM && state <= TIMBER;
    }

    static String name(int state) {
        String[] names = {"Tail Hammer", "Constrictor", "Crushing Roll", "Lashing Cyclone", "Serpent Rush",
                "Falling Titan", "Thorn Fissures", "Rain of Fangs", "Bursting Blooms", "Acid Geysers",
                "Petal Blades", "Thorn Spiral", "Burning Seeds", "Earthquake", "Bramble Cage"};
        return names[state - TAILSLAM];
    }

    static int length(int state) {
        return switch (state) {
            case TAILSLAM -> 80;
            case COIL -> 90;
            case ROLL -> 74;
            case CYCLONE -> 96;
            case SLITHER -> 82;
            case TIMBER -> 68;
            case FISSURE, SKYTHORNS -> 70;
            case BLOOMS -> 72;
            case GEYSERS -> 96;
            case PETALS -> 90;
            case SPIRAL -> 76;
            case METEORS -> 90;
            case QUAKE -> 100;
            default -> 66;
        };
    }

    static float ease(float x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }

    private static Vec3 flatDir(Vec3 from, Vec3 to) {
        Vec3 way = to.subtract(from).multiply(1, 0, 1);
        return way.length() < 0.5 ? new Vec3(0, 0, 1) : way.normalize();
    }

    private static Vec3 around(double angle) {
        return new Vec3(Math.cos(angle), 0, Math.sin(angle));
    }

    // The whole animal during a body attack, head first. marks: where it is aiming
    static List<Vec3> spine(int state, float t, Vec3 o, List<Vec3> marks) {
        Vec3 target = marks.get(0), f = flatDir(o, target), r = new Vec3(-f.z, 0, f.x);
        double far = Mth.clamp(target.subtract(o).horizontalDistance(), 20, 64);
        List<Vec3> points = new ArrayList<>();
        for (int i = 0; i < SEGMENTS; i++) {
            float u = i / (float) (SEGMENTS - 1);
            Vec3 p;
            switch (state) {
                case TAILSLAM -> { // head reared back, the tail comes over the top twice
                    if (i < 7) {
                        float v = i / 7F;
                        p = o.add(f.scale(-12 * (1 - v))).add(0, 4 + 14 * (1 - v), 0);
                    } else {
                        boolean second = t >= 42;
                        if (marks.size() > 1) {
                            float turn = ease((t - 38) / 12);
                            Vec3 aim = marks.get(0).add(marks.get(1).subtract(marks.get(0)).scale(turn));
                            f = flatDir(o, aim);
                            far = Mth.clamp(aim.subtract(o).horizontalDistance(), 20, 64);
                        }
                        float local = second ? t - 42 : t - 8;
                        double up = Math.toRadians(105 * ease(local / 14) * (1 - ease((local - 17) / 5)));
                        double along = (i - 7) / (double) (SEGMENTS - 8) * (far + 8);
                        p = o.add(f.scale(along * Math.cos(up))).add(0, 4 + along * Math.sin(up), 0);
                    }
                }
                case COIL -> { // a ring with one gap in it, closing on the spot
                    double radius = 24 - 17 * ease((t - 30) / 44);
                    double angle = u * Math.PI * 2 * 0.84 + t * 0.07;
                    p = target.add(around(angle).scale(radius))
                            .add(0, 3 + (i < 3 ? 7 - i * 2 : 0) - 14 * (1 - ease(t / 18)), 0);
                }
                case ROLL -> { // lying across the way, rolling at you
                    double go = (far + 26) * ease((t - WARN) / 44);
                    p = o.add(f.scale(go)).add(r.scale((u - 0.5) * 70))
                            .add(0, 4 + Math.sin(u * 14 + t * 0.4) - 14 * (1 - ease(t / 18)), 0);
                }
                case CYCLONE -> { // spun right round, arched in places you can pass under
                    double angle = Math.atan2(f.z, f.x) - 1.2 + 3 * Math.PI * ease((t - WARN) / 70) + u * 0.9;
                    double high = Math.max(0, Math.sin(u * Math.PI * 3 - t * 0.12)) * 13;
                    p = o.add(around(angle).scale(5 + u * 52)).add(0, 3 + high * ease((t - WARN) / 10), 0);
                }
                case SLITHER -> { // weaving straight through you
                    double s = (t - 16) * 2.6 - i * 4.6;
                    p = o.add(f.scale(s)).add(r.scale(Math.sin(s * 0.11) * 10 * ease((float) s / 20)))
                            .add(0, Math.max(-14, Math.min(4, 4 + s * 0.8)), 0);
                }
                default -> { // TIMBER: stands to its full height, then falls on you
                    double up = Math.toRadians(90 * (1 - ease((t - 36) / 10)));
                    double along = (1 - u) * (far + 18) * ease(t / 26);
                    p = o.add(f.scale(along * Math.cos(up))).add(r.scale(Math.sin(u * 5 + t * 0.2) * (t < 36 ? 2 : 0)))
                            .add(0, 4 + along * Math.sin(up), 0);
                }
            }
            points.add(p);
        }
        return points;
    }

    // Which tick this mark goes off
    static int burstAt(int state, int index) {
        return switch (state) {
            case FISSURE -> 22 + index % 9 * 3;
            case SKYTHORNS -> 24 + index * 2;
            case BLOOMS -> 38 + index * 2;
            case GEYSERS -> 18 + index * 9;
            case SPIRAL -> 18 + index;
            case METEORS -> 32 + index * 4;
            default -> 52;
        };
    }

    static float burstRadius(int state) {
        return switch (state) {
            case FISSURE, SKYTHORNS, SPIRAL -> 3.5F;
            case GEYSERS -> 4;
            case BLOOMS -> 5;
            case METEORS -> 6.5F;
            default -> 9;
        };
    }

    // Petal blades: three waves flying out from the worm
    static List<Vec3> blades(int t, Vec3 o) {
        List<Vec3> found = new ArrayList<>();
        for (int wave = 0; wave < 3; wave++) {
            int age = t - 16 - wave * 18;
            if (age < 0 || age > 40) continue;
            for (int i = 0; i < 12; i++) {
                double angle = i * Math.PI / 6 + wave * Math.PI / 12 + age * 0.015;
                found.add(o.add(around(angle).scale(8 + age * 1.6)).add(0, 1.2, 0));
            }
        }
        return found;
    }

    // Earthquake: how wide each ring is now
    static List<Float> rings(int t) {
        List<Float> found = new ArrayList<>();
        for (int wave = 0; wave < 4; wave++) {
            int age = t - 20 - wave * 17;
            if (age >= 0 && age <= 30) found.add(8 + age * 1.9F);
        }
        return found;
    }

    // The cage: its thorn pillars drawing in
    static List<Vec3> cage(float t, Vec3 middle) {
        List<Vec3> found = new ArrayList<>();
        double radius = 13 - 9 * ease((t - 26) / 24);
        for (int i = 0; i < 14; i++) found.add(middle.add(around(i * Math.PI / 7 + t * 0.03).scale(radius)));
        return found;
    }

    // Everything dangerous this tick, apart from the earthquake, which only catches feet on the ground
    static List<Hit> hits(int state, int t, Vec3 o, List<Vec3> marks) {
        List<Hit> hits = new ArrayList<>();
        if (marks.isEmpty()) return hits;
        if (body(state)) {
            List<Vec3> spine = spine(state, t, o, marks);
            boolean live = switch (state) {
                case TAILSLAM -> t >= 27 && t <= 31 || t >= 61 && t <= 65;
                case TIMBER -> t >= 44 && t <= 48;
                case COIL -> t >= WARN;
                case CYCLONE -> t >= WARN + 4 && t <= 92;
                default -> t >= WARN;
            };
            if (!live || t > length(state) - 12) return hits;
            double radius = state == TIMBER ? 5.5 : state == TAILSLAM || state == ROLL || state == SLITHER ? 4.5 : 3.5;
            float damage = state == TIMBER ? 46 : state == COIL ? 16 : state == CYCLONE ? 26 : 32;
            for (int i = state == TAILSLAM ? 7 : 0; i < spine.size(); i++) {
                Vec3 here = spine.get(i), next = spine.get(Math.min(i + 1, spine.size() - 1));
                int steps = Math.max(1, (int) Math.ceil(here.distanceTo(next) / 2));
                for (int k = 0; k < steps; k++) { // the whole length between two joints, not just the joints
                    hits.add(new Hit(here.lerp(next, k / (double) steps), radius, damage, 0.8));
                }
            }
            if (state == COIL && t == 78) hits.add(new Hit(marks.get(0), 8, 34, 1.2));
        } else if (state == PETALS) {
            for (Vec3 blade : blades(t, o)) hits.add(new Hit(blade, 2.4, 20, 0.5));
        } else if (state == CAGE) {
            if (t >= 16 && t < 52) for (Vec3 at : cage(t, marks.get(0))) hits.add(new Hit(at.add(0, 1, 0), 1.6, 10, 0.3));
            if (t == 52) hits.add(new Hit(marks.get(0), 9, 40, 1.3));
        } else if (state != QUAKE) {
            for (int i = 0; i < marks.size(); i++) {
                if (t != burstAt(state, i)) continue;
                float damage = state == METEORS ? 36 : state == GEYSERS || state == BLOOMS ? 26 : 22;
                hits.add(new Hit(marks.get(i).add(0, 1, 0), burstRadius(state), damage, state == GEYSERS ? 1.4 : 0.8));
            }
        }
        return hits;
    }
}
