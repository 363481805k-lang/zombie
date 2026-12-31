package com.example.zombieevolution;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.monster.Zombie;
import net.neoforged.neoforge.client.event.ViewportEvent;

// The Titan's body animations: attacks, roars, leaping, climbing into the arena, and screen shake
class ZombieBossAnimation {
    // Moves besides the four vine attacks (0-3)
    static final int SUMMON = 4, CAUGHT = 5, ROAR = 6, MELEE = 7, COIL = 8, LAND = 9, DEATH = 10;

    // A pose: torso lean, torso twist, head nod, right arm swing, right arm out, left arm swing,
    // left arm out, right forearm, left forearm, crouch, petals opening, tendril curl
    private static final class State {
        int move = -1, mood = -1, air;
        float start, windup, lastAge, lastStep;
    }

    private static final Map<Integer, State> states = new HashMap<>();
    private static float shake;

    private static float now(float partial) {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime() % 1_000_000 + partial;
    }

    static void play(int boss, int move, int windup) {
        State state = states.computeIfAbsent(boss, id -> new State());
        state.move = move;
        state.start = now(0);
        state.windup = windup;
    }

    static void shake(float amount) {
        shake = Math.max(shake, amount);
    }

    static void tickShake() {
        shake *= 0.82F;
    }

    static void camera(ViewportEvent.ComputeCameraAngles event) {
        if (shake < 0.05F || Minecraft.getInstance().isPaused()) return;
        float time = now((float) event.getPartialTick());
        event.setPitch(event.getPitch() + Mth.sin(time * 2.9F) * shake * 1.6F);
        event.setYaw(event.getYaw() + Mth.cos(time * 3.7F) * shake);
        event.setRoll(event.getRoll() + Mth.sin(time * 2.3F) * shake * 1.8F);
    }

    // One keyframe: the time, then the twelve pose values
    private static float[] key(float time, float... pose) {
        float[] key = new float[13];
        key[0] = time;
        System.arraycopy(pose, 0, key, 1, pose.length);
        return key;
    }

    // The pose at a moment, easing from each keyframe to the next
    private static float[] sample(float t, float[]... keys) {
        float[] a = keys[0], b = keys[0];
        for (float[] k : keys) {
            a = b;
            b = k;
            if (t <= k[0]) break;
        }
        float f = b[0] > a[0] ? Mth.clamp((t - a[0]) / (b[0] - a[0]), 0, 1) : 1;
        f = f * f * (3 - 2 * f);
        float[] out = new float[12];
        for (int i = 0; i < 12; i++) out[i] = Mth.lerp(f, a[i + 1], b[i + 1]);
        return out;
    }

    private static float[][] move(int move, float w) {
        float[] still = key(0);
        return switch (move) {
            case ZombieBossAttacks.SNARE -> new float[][] {still, // reach back, then hurl the vines overarm
                    key(w * 0.75F, -0.35F, -0.7F, -0.2F, -3.4F, 0.5F, -1.3F, -0.3F, -0.8F, -0.2F, 0.15F, 0.1F, 0.2F),
                    key(w, 0.6F, 0.6F, 0.2F, -1.3F, -0.1F, 0.7F, -0.5F, 0.1F, -0.4F, 0.3F, 0.2F, -0.2F),
                    key(w + 6, 0.55F, 0.5F, 0.2F, -1.1F, -0.1F, 0.6F, -0.5F, 0, -0.4F, 0.3F, 0.1F, 0),
                    key(w + 15)};
            case ZombieBossAttacks.WALL -> new float[][] {still, // arms flung wide, then clapped together
                    key(w * 0.75F, -0.3F, 0, -0.35F, -1.2F, 1.5F, -1.2F, -1.5F, -0.5F, -0.5F, 0.1F, 0.2F, 0.1F),
                    key(w, 0.35F, 0, 0.2F, -1.6F, -0.35F, -1.6F, 0.35F, -0.2F, -0.2F, 0.3F, 0.2F, -0.1F),
                    key(w + 7, 0.35F, 0, 0.2F, -1.6F, -0.3F, -1.6F, 0.3F, -0.2F, -0.2F, 0.3F),
                    key(w + 15)};
            case ZombieBossAttacks.HANDS -> new float[][] {still, // rear up, then drive both claws into the earth
                    key(w * 0.55F, -0.4F, 0, -0.4F, -3.1F, 0.4F, -3.1F, -0.4F, -0.3F, -0.3F, 0, 0.2F, -0.1F),
                    key(w * 0.85F, 1.15F, 0, 0.35F, -1.15F, 0.15F, -1.15F, -0.15F, -0.2F, -0.2F, 0.9F, 0, 0.3F),
                    key(w + 8, 1.2F, 0, 0.3F, -1.2F, 0.2F, -1.2F, -0.2F, -0.25F, -0.25F, 0.95F, 0, 0.35F),
                    key(w + 18)};
            case ZombieBossAttacks.TENDRIL -> new float[][] {still, // arch back, then whip the whole body forward
                    key(w * 0.8F, -0.55F, 0, -0.45F, 0.4F, 0.9F, 0.4F, -0.9F, -0.7F, -0.7F, 0.2F, 0.3F, 0),
                    key(w, 0.75F, 0, 0.15F, 0.5F, 1.2F, 0.5F, -1.2F, -0.3F, -0.3F, 0.45F, 0.35F, 0),
                    key(w + 8, 0.7F, 0, 0.15F, 0.4F, 1.1F, 0.4F, -1.1F, -0.3F, -0.3F, 0.4F, 0.2F, 0),
                    key(w + 16)};
            case SUMMON -> new float[][] {still, // calls the dead up with raised arms
                    key(8, 0.6F, 0, 0.5F, -0.4F, 0.5F, -0.4F, -0.5F, -0.9F, -0.9F, 0.6F, -0.3F, 0.4F),
                    key(18, -0.35F, 0, -0.6F, -2.9F, 0.8F, -2.9F, -0.8F, -0.2F, -0.2F, 0, 0.35F, -0.25F),
                    key(32, -0.35F, 0, -0.6F, -2.8F, 0.9F, -2.8F, -0.9F, -0.2F, -0.2F, 0, 0.35F, -0.25F),
                    key(42)};
            case CAUGHT -> new float[][] {still, // got you: hauls back on the vines and gloats
                    key(3, 0.45F, 0, 0.1F, -1.7F, 0.1F, -1.7F, -0.1F, 0, 0, 0.25F),
                    key(9, -0.4F, 0.3F, -0.3F, 0.35F, 0.45F, -0.2F, -0.45F, -1.6F, -1.3F, 0.35F, 0.35F, -0.1F),
                    key(16, -0.3F, 0.2F, -0.45F, 0.2F, 0.45F, -0.2F, -0.45F, -1.4F, -1.1F, 0.25F, 0.35F, -0.1F),
                    key(24)};
            case ROAR -> new float[][] {still,
                    key(8, 0.5F, 0, 0.6F, -0.5F, -0.2F, -0.5F, 0.2F, -1.1F, -1.1F, 0.55F, -0.4F, 0.4F),
                    key(15, -0.45F, 0, -0.65F, -0.5F, 1.35F, -0.5F, -1.35F, -0.4F, -0.4F, 0, 0.45F, -0.3F),
                    key(40, -0.45F, 0, -0.65F, -0.5F, 1.35F, -0.5F, -1.35F, -0.4F, -0.4F, 0, 0.45F, -0.3F),
                    key(52)};
            case MELEE -> new float[][] {still, // double-fisted slam
                    key(2, -0.35F, 0, -0.2F, -3.0F, 0.35F, -3.0F, -0.35F, -0.5F, -0.5F),
                    key(5, 0.75F, 0, 0.2F, -0.8F, -0.1F, -0.8F, 0.1F, -0.15F, -0.15F, 0.55F),
                    key(9, 0.7F, 0, 0.2F, -0.75F, -0.1F, -0.75F, 0.1F, -0.15F, -0.15F, 0.5F),
                    key(16)};
            case COIL -> new float[][] { // stays gathered from the end of the entrance until the leap
                    key(0, 0.6F, 0, -0.35F, 0.9F, 0.5F, 0.9F, -0.5F, -0.6F, -0.6F, 0.85F, 0.1F, 0.3F),
                    key(12, 0.6F, 0, -0.35F, 0.9F, 0.5F, 0.9F, -0.5F, -0.6F, -0.6F, 0.85F, 0.1F, 0.3F),
                    key(18)};
            case DEATH -> new float[][] {still, // struck from all sides, then dragged down still reaching up
                    key(20, -0.45F, 0, -0.6F, -0.5F, 1.3F, -0.5F, -1.3F, -0.4F, -0.4F, 0, 0.4F, -0.3F),
                    key(46, 0.6F, 0.5F, 0.4F, -1.4F, 0.3F, 0.3F, -0.9F, -1.2F, -0.3F, 0.3F),
                    key(66, -0.4F, -0.6F, -0.4F, 0.3F, 0.9F, -1.6F, -0.3F, -0.3F, -1.2F, 0.3F),
                    key(86, 0.7F, 0.4F, 0.5F, -2.2F, 0.6F, -0.4F, -0.8F, -0.8F, -0.5F, 0.5F),
                    key(112, 0.9F, 0, 0.6F, -0.6F, -0.3F, -0.6F, 0.3F, -1.3F, -1.3F, 0.8F, -0.3F, 0.5F),
                    key(150, -0.3F, 0, -0.7F, -3.0F, 0.3F, -3.0F, -0.3F, -0.2F, -0.2F),
                    key(260, -0.3F, 0.3F, -0.7F, -2.8F, 0.6F, -3.1F, -0.2F, -0.8F, -0.3F),
                    key(280, -0.3F, 0, -0.7F, -2.9F, 0.4F, -2.9F, -0.4F, -0.5F, -0.5F)};
            default -> new float[][] {still, // landing
                    key(2, 0.8F, 0, 0.3F, -0.6F, 0.6F, -0.6F, -0.6F, -0.3F, -0.3F, 0.9F, 0.2F, 0.4F),
                    key(9, 0.7F, 0, 0.3F, -0.5F, 0.6F, -0.5F, -0.6F, -0.3F, -0.3F, 0.75F),
                    key(18)};
        };
    }

    // Called while he is up and fighting; emergence has its own animation below
    static void fight(ModelPart root, Zombie titan, float partial) {
        State state = states.computeIfAbsent(titan.getId(), id -> new State());
        float time = now(partial), age = titan.tickCount + partial;

        int mood = ZombiePhase.exhausted(titan) ? 10 : ZombiePhase.frenzied(titan) ? 9
                : ZombiePhase.burnt(titan) ? 8 : ZombiePhase.anger(titan);
        if (state.mood >= 0 && mood > state.mood && mood < 10) play(titan.getId(), ROAR, 0);
        state.mood = mood;
        // These run once per new tick, even though the model is posed several times a frame
        if (titan.tickCount != (int) state.lastAge) {
            state.lastAge = titan.tickCount;
            // Each footfall of a charge thuds, kicks up dirt and shakes whoever is close
            float step = Math.signum(Mth.cos(titan.walkAnimation.position(partial) * 0.55F));
            var mc = Minecraft.getInstance();
            if (step != state.lastStep && titan.onGround() && titan.walkAnimation.speed(partial) > 0.35F) {
                titan.level().playLocalSound(titan.getX(), titan.getY(), titan.getZ(),
                        net.minecraft.sounds.SoundEvents.RAVAGER_STEP, net.minecraft.sounds.SoundSource.HOSTILE,
                        2.0F, 0.6F, false);
                var dirt = new net.minecraft.core.particles.BlockParticleOption(
                        net.minecraft.core.particles.ParticleTypes.BLOCK,
                        net.minecraft.world.level.block.Blocks.ROOTED_DIRT.defaultBlockState());
                for (int i = 0; i < ZombieGraphics.pick(0, 8, 20); i++) {
                    titan.level().addParticle(dirt, titan.getX() + Mth.cos(i) * 1.5, titan.getY() + 0.1,
                            titan.getZ() + Mth.sin(i) * 1.5, Mth.cos(i) * 0.2, 0.3, Mth.sin(i) * 0.2);
                }
                if (mc.player != null && mc.player.distanceTo(titan) < 16) shake(0.4F);
            }
            state.lastStep = step;
            // petals drifting down around him
            var random = titan.getRandom();
            for (int i = 0; i < ZombieGraphics.pick(0, 1, 2); i++) {
                titan.level().addParticle(net.minecraft.core.particles.ParticleTypes.CHERRY_LEAVES,
                        titan.getX() + (random.nextDouble() - 0.5) * 18, titan.getY() + 8 + random.nextDouble() * 3,
                        titan.getZ() + (random.nextDouble() - 0.5) * 18, 0, 0, 0);
            }
            // He only counts as leaping if he really took off (standing still with no AI doesn't)
            if (!titan.onGround()) {
                if (state.air > 0 || titan.getY() - titan.yo > 0.25) state.air++;
            } else {
                if (state.air > 6) {
                    play(titan.getId(), LAND, 0);
                    shake(1.6F);
                }
                state.air = 0;
            }
        }
        boolean busy = state.move >= 0 && time - state.start < state.windup + 14;
        if (titan.getAttackAnim(partial) > 0 && !busy) play(titan.getId(), MELEE, 0);

        if (state.air > 4) { // in mid leap
            apply(root, sample(1, key(0), key(1, -0.25F, 0, 0.3F, -2.7F, 0.6F, -2.7F, -0.6F,
                    -0.5F, -0.5F, 0.6F, 0.2F, -0.2F)), 1, age);
            return;
        }
        if (state.move < 0) return;
        float t = time - state.start;
        float[][] keys = move(state.move, state.windup);
        float length = keys[keys.length - 1][0];
        if (t > length || t < 0) {
            state.move = -1;
            return;
        }
        // Fade in and out so it never snaps away from walking
        float weight = Math.min(1, Math.min(state.move == COIL ? 1 : t / 3, (length - t) / 6));
        apply(root, sample(t, keys), Math.max(0, weight), age);
        if (state.move == ROAR && t > 14 && t < 42) tremble(root, age);
    }

    // Climbing into the arena. e: 0 to 1 while digging out, above 1 for the unfurling roar
    static void emerge(ModelPart root, float e, float age) {
        float[] pose = sample(e,
                key(0),
                key(0.08F, -0.2F, -0.3F, -0.4F, -3.2F, 0.2F, 0, 0, -0.2F, 0, 0, 0, 0.55F),    // one claw
                key(0.2F, -0.2F, 0.3F, -0.4F, -2.6F, 0.6F, -3.2F, -0.2F, -0.9F, -0.2F, 0, 0, 0.55F), // two
                key(0.34F, -0.1F, -0.2F, -0.2F, -3.1F, 0.8F, -2.7F, -0.8F, -0.2F, -0.9F, 0, 0, 0.55F),
                key(0.45F, 0.95F, 0, 0.6F, -1.4F, 0.5F, -1.4F, -0.5F, -0.7F, -0.7F, 0, 0, 0.55F),  // slam
                key(0.6F, 1.15F, 0.15F, 0.7F, -1.2F, 0.6F, -1.2F, -0.6F, -1.1F, -1.1F, 0, 0, 0.55F), // strain
                key(0.72F, -0.15F, -0.15F, 0.3F, -0.4F, 0.5F, -0.4F, -0.5F, -0.6F, -0.6F, 0, 0, 0.5F),
                key(0.92F, 0.85F, 0, 0.8F, -0.5F, -0.25F, -0.5F, 0.25F, -1.2F, -1.2F, 0.7F, 0, 0.6F), // curled up
                key(1.0F, 0.95F, 0, 0.9F, -0.6F, -0.3F, -0.6F, 0.3F, -1.3F, -1.3F, 0.8F, 0, 0.65F),
                key(1.06F, -0.5F, 0, -0.75F, -0.6F, 1.45F, -0.6F, -1.45F, -0.3F, -0.3F, 0, 0.3F, -0.35F), // ROAR
                key(1.16F, -0.45F, 0, -0.7F, -0.6F, 1.35F, -0.6F, -1.35F, -0.3F, -0.3F, 0, 0.3F, -0.3F),
                key(1.23F, 0.5F, 0, -0.3F, 0.8F, 0.45F, 0.8F, -0.45F, -0.6F, -0.6F, 0.8F, 0.1F, 0.2F));
        apply(root, pose, 1, age);
        if (e > 0.02F && e < 0.92F) { // grasping and straining
            root.getChild("torso").getChild("armR").getChild("foreR").xRot += Mth.sin(age * 0.9F) * 0.2F;
            root.getChild("torso").getChild("armL").getChild("foreL").xRot += Mth.cos(age * 0.9F) * 0.2F;
            root.getChild("torso").zRot += Mth.sin(age * 0.5F) * 0.07F;
        }
        if (e > 1.06F && e < 1.17F) tremble(root, age);
    }

    private static void tremble(ModelPart root, float age) {
        ModelPart torso = root.getChild("torso");
        torso.zRot += Mth.sin(age * 4.1F) * 0.035F;
        torso.getChild("head").zRot += Mth.sin(age * 5.3F) * 0.12F;
    }

    private static void apply(ModelPart root, float[] p, float w, float age) {
        ModelPart torso = root.getChild("torso"), head = torso.getChild("head"), rose = head.getChild("rose");
        ModelPart right = torso.getChild("armR"), left = torso.getChild("armL");
        torso.xRot += p[0] * w;
        torso.yRot += p[1] * w;
        head.xRot += p[2] * w;
        right.xRot = Mth.lerp(w, right.xRot, p[3]);
        right.zRot += p[4] * w;
        left.xRot = Mth.lerp(w, left.xRot, p[5]);
        left.zRot += p[6] * w;
        right.getChild("foreR").xRot += p[7] * w;
        left.getChild("foreL").xRot += p[8] * w;

        float bend = p[9] * w;
        if (bend > 0.01F) { // knees bend and the body sinks by the same amount
            float drop = 12 * (1 - Mth.cos(bend));
            for (String side : new String[] {"R", "L"}) {
                ModelPart leg = root.getChild("leg" + side);
                leg.xRot = Mth.lerp(w, leg.xRot, -p[9]);
                leg.getChild("shin" + side).xRot += 2 * bend;
                leg.y += drop;
            }
            torso.y += drop;
        }
        for (int ring = 0; ring < 4; ring++) {
            for (int i = 0; i < 4 + ring; i++) rose.getChild("petal" + ring + "_" + i).xRot *= 1 + p[10] * w;
        }
        for (int whip = 0; whip < 4; whip++) {
            ModelPart segment = torso;
            for (int k = 0; k < 6; k++) {
                segment = segment.getChild("whip" + whip + "_" + k);
                if (k > 0) segment.xRot += (p[11] + Mth.sin(age * 0.3F - k + whip) * 0.06F) * w;
            }
        }
    }
}
