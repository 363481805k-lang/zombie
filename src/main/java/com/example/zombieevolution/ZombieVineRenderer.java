package com.example.zombieevolution;

import java.util.HashMap;
import java.util.Map;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

// Draws every vine attack, and moves and listens to the player who is caught
public class ZombieVineRenderer {
    private static final class Lash {
        ZombieBossAttacks.Vine vine;
        Vec3 spot;
        int age, fading;
    }

    private static final Map<Integer, Lash> lashes = new HashMap<>(); // by target player
    private static ModelPart segment;
    private static boolean jumpWasDown;

    static void init() {
        NeoForge.EVENT_BUS.addListener(ZombieVineRenderer::tick);
        NeoForge.EVENT_BUS.addListener(ZombieVineRenderer::input);
        NeoForge.EVENT_BUS.addListener(ZombieVineRenderer::render);
        NeoForge.EVENT_BUS.addListener(ZombieBossAnimation::camera);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            lashes.clear();
            ZombieThorns.clear();
            ZombieArms.clear();
        });
    }

    static void receive(ZombieBossAttacks.Vine vine) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (vine.kind() == ZombieBossAttacks.SUMMON) {
            ZombieBossAnimation.play(vine.boss(), ZombieBossAnimation.SUMMON, 0);
            return;
        }
        if (vine.kind() == ZombieBossAttacks.POSE) { // x is the pose, y the warning time
            ZombieBossAnimation.play(vine.boss(), (int) vine.x(), (int) vine.y());
            return;
        }
        if (vine.kind() == ZombieBossAttacks.ARENA) {
            ZombieCutsceneClient.arrival(new Vec3(vine.x(), vine.y(), vine.z()));
            return;
        }
        if (vine.kind() == ZombieBossAttacks.SWIPE || vine.kind() == ZombieBossAttacks.CANNON
                || vine.kind() == ZombieBossAttacks.HEART) {
            ZombieArms.receive(vine);
            return;
        }
        if (vine.kind() == ZombieBossAttacks.THORNS) {
            ZombieThorns.receive(vine);
            return;
        }
        if (vine.kind() == ZombieBossAttacks.HANDS) {
            if (vine.stage() == ZombieBossAttacks.DRAG) {
                ZombieThorns.patch(vine.player(), new Vec3(vine.x(), vine.y(), vine.z()));
            } else if (vine.stage() == ZombieBossAttacks.RELEASE) {
                ZombieThorns.release(vine.player());
            }
        }
        boolean mine = mc.player != null && mc.player.getId() == vine.player();
        if (vine.stage() == ZombieBossAttacks.RELEASE) {
            Lash old = lashes.get(vine.player());
            if (old != null && old.vine.kind() == ZombieBossAttacks.TENDRIL) {
                if (mine && mc.player.position().distanceToSqr(old.spot) < 9) ZombieBossAnimation.shake(1.8F);
                old.fading = 8; // leave the tendrils planted for a moment
            } else {
                lashes.remove(vine.player());
            }
            return;
        }
        if (vine.kind() == ZombieBossAttacks.GRAB) {
            // nothing else to start: the pose was sent separately
        } else if (vine.stage() == ZombieBossAttacks.WARN) {
            int normal = vine.kind() == ZombieBossAttacks.TENDRIL ? 20 : 24;
            if (mc.level.getEntity(vine.boss()) instanceof LivingEntity boss) {
                ZombieBossAnimation.play(vine.boss(), vine.kind(), ZombiePhase.windup(boss, normal));
            }
        } else {
            boolean slam = vine.kind() == ZombieBossAttacks.WALL && vine.stage() == ZombieBossAttacks.HOLD;
            boolean caught = vine.stage() == ZombieBossAttacks.DRAG
                    || vine.kind() == ZombieBossAttacks.SNARE;
            if (caught) ZombieBossAnimation.play(vine.boss(), ZombieBossAnimation.CAUGHT, 0);
            if (mine) ZombieBossAnimation.shake(slam ? 3.0F : caught ? 1.2F : 0);
        }
        Lash lash = new Lash();
        lash.vine = vine;
        lash.spot = new Vec3(vine.x(), vine.y(), vine.z());
        lashes.put(vine.player(), lash);
    }

    // True while the Titan's back tendrils are stretched out attacking
    static boolean striking(int boss) {
        return ZombieDeathClient.active(boss) || lashes.values().stream().anyMatch(
                l -> l.vine.boss() == boss && l.vine.kind() == ZombieBossAttacks.TENDRIL);
    }

    private static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isPaused()) return;
        ZombieBossAnimation.tickShake();
        ZombieThorns.tick(mc);
        ZombieArms.tick();
        // The age limit is a backup: the server releases them
        lashes.values().removeIf(lash -> ++lash.age > 130 || lash.fading > 0 && --lash.fading == 0);
        LocalPlayer player = mc.player;
        if (player == null) return;
        Lash lash = lashes.get(player.getId());
        if (lash == null || lash.vine.stage() == ZombieBossAttacks.WARN) return;

        Vec3 motion = player.getDeltaMovement();
        if (lash.vine.kind() == ZombieBossAttacks.GRAB) {
            if (lash.age == ZombieBossAttacks.LIFT + ZombieBossAttacks.HANG + ZombieBossAttacks.SLAM) {
                ZombieBossAnimation.shake(3.0F);
            }
            player.setDeltaMovement((lash.spot.x - player.getX()) * 0.5,
                    lash.spot.y + ZombieBossAttacks.grabHeight(lash.age) - player.getY(),
                    (lash.spot.z - player.getZ()) * 0.5);
            return;
        }
        if (lash.vine.stage() == ZombieBossAttacks.DRAG) { // hauled towards the wall or the thorns
            int length = lash.vine.kind() == ZombieBossAttacks.WALL
                    ? ZombieBossAttacks.DRAG_TICKS : ZombieBossAttacks.HANDS_DRAG;
            double share = 1.0 / Math.max(1, length - lash.age);
            player.setDeltaMovement((lash.spot.x - player.getX()) * share, motion.y,
                    (lash.spot.z - player.getZ()) * share);
        } else {
            player.setDeltaMovement(0, Math.min(0, motion.y), 0);
        }
    }

    private static void input(MovementInputUpdateEvent event) {
        var input = event.getInput();
        boolean pressed = input.jumping && !jumpWasDown;
        jumpWasDown = input.jumping;
        Lash lash = lashes.get(event.getEntity().getId());
        if (lash == null || lash.vine.stage() == ZombieBossAttacks.WARN) return;
        if (pressed && lash.vine.kind() != ZombieBossAttacks.SNARE) {
            PacketDistributor.sendToServer(new ZombieBossAttacks.Struggle());
        }
        input.forwardImpulse = input.leftImpulse = 0; // sneak still works
        input.up = input.down = input.left = input.right = input.jumping = false;
    }

    private static int tint = -1;

    private static void render(RenderLevelStageEvent event) {
        Vec3 entrance = ZombieCutsceneClient.riseSpot();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES
                || lashes.isEmpty() && ZombieThorns.isEmpty() && ZombieArms.isEmpty() && entrance == null && !ZombieDeathClient.running()
                && !ZombieCutsceneClient.arriving()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack pose = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        // every vine of his wears the same charring as his body
        String folder = "textures/boss/";
        tint = -1;
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof net.minecraft.world.entity.monster.Zombie titan && ZombieLooks.boss(titan)) {
                tint = ZombiePhase.tint(titan);
                if (ZombiePhase.burnt(titan)) folder = "textures/boss/burnt/";
                break;
            }
        }
        RenderType type = RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath(
                ZombieEvolution.MODID, folder + "vine.png"));
        VertexConsumer out = buffers.getBuffer(type);
        if (segment == null) segment = build();

        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        if (entrance != null) eruption(pose, out, mc, entrance, ZombieCutsceneClient.time() + partial);
        ZombieDeathClient.tendrils(pose, out, mc, partial);
        ZombieCutsceneClient.arrivalVines(pose, out, mc, partial);
        for (Lash lash : lashes.values()) {
            if (!(mc.level.getEntity(lash.vine.boss()) instanceof LivingEntity boss)) continue;
            Entity victim = mc.level.getEntity(lash.vine.player());
            if (victim == null) continue;
            float age = lash.age + partial;
            if (lash.vine.kind() == ZombieBossAttacks.TENDRIL && lash.fading == 0) lash.spot = victim.position();
            Vec3 feet = victim.getPosition(partial), middle = feet.add(0, 0.9, 0);
            Vec3 chest = boss.getPosition(partial).add(0, 3.9, 0);
            int kind = lash.vine.kind(), stage = lash.vine.stage();
            float warned = Mth.clamp(age / ZombiePhase.windup(boss, kind == ZombieBossAttacks.TENDRIL ? 20 : 24), 0, 1);

            if (kind == ZombieBossAttacks.SNARE) {
                boolean held = stage == ZombieBossAttacks.HOLD;
                for (int strand = -1; strand <= 1; strand += 2) {
                    rope(pose, out, mc, chest, held ? middle : lash.spot, held ? 1 : warned,
                            2.2, 0.3 * strand, age, 1.0F);
                }
                if (held) coils(pose, out, mc, feet, age);
            } else if (kind == ZombieBossAttacks.WALL) {
                Vec3 anchor = lash.spot.add(0, 1.2, 0);
                // three vines burst out of the wall behind the pin point
                Vec3 out2 = anchor.subtract(middle).multiply(1, 0, 1);
                Vec3 back = out2.lengthSqr() > 0.05 ? anchor.add(out2.normalize().scale(0.6)) : anchor;
                for (int i = -1; i <= 1; i++) {
                    Vec3 root = back.add(0, i * 0.9, 0);
                    rope(pose, out, mc, root, middle.add(0, i * 0.5, 0),
                            stage == ZombieBossAttacks.WARN ? warned * warned : 1, 0.4 * i, 0.25, age + i * 3, 1.2F);
                }
                if (stage != ZombieBossAttacks.WARN) coils(pose, out, mc, feet, age);
            } else if (kind == ZombieBossAttacks.HANDS) {
                if (stage == ZombieBossAttacks.WARN) {
                    hand(pose, out, mc, lash.spot.add(-0.7, 0, 0), lash.spot.add(0, 0.6, 0), warned, age);
                    hand(pose, out, mc, lash.spot.add(0.7, 0, 0), lash.spot.add(0, 0.6, 0), warned, age + 7);
                } else {
                    // the hands ride along the ground, holding your legs
                    hand(pose, out, mc, feet.add(-0.8, -0.2, 0.3), feet.add(0, 0.5, 0), 1, age);
                    hand(pose, out, mc, feet.add(0.8, -0.2, -0.3), feet.add(0, 0.8, 0), 1, age + 7);
                    rope(pose, out, mc, lash.spot, feet.add(0, 0.2, 0), 1, 0.2, 0, age, 0.9F);
                }
            } else if (kind == ZombieBossAttacks.GRAB) {
                boolean held = stage == ZombieBossAttacks.HOLD;
                rope(pose, out, mc, chest, middle, held ? 1 : Mth.clamp(age / 15, 0, 1), 1.5, held ? 0.1 : 0.6, age, 2.2F);
                if (held) coils(pose, out, mc, feet, age);
            } else { // the four back tendrils rear up, then stab
                float yaw = boss.yBodyRot * Mth.DEG_TO_RAD;
                Vec3 behind = new Vec3(Mth.sin(yaw), 0, -Mth.cos(yaw)), side = new Vec3(Mth.cos(yaw), 0, Mth.sin(yaw));
                float reach = lash.fading > 0 ? 1 : 0.35F + 0.65F * warned * warned * warned;
                for (int i = 0; i < 4; i++) {
                    double s = i % 2 == 0 ? -1 : 1, height = i < 2 ? 4.8 : 3.4;
                    Vec3 root = boss.getPosition(partial).add(behind.scale(0.8)).add(side.scale(s * 0.6)).add(0, height, 0);
                    Vec3 tip = lash.spot.add(side.scale(s * (i < 2 ? 0.9 : 0.4))).add(0, 0.3, 0);
                    rope(pose, out, mc, root, tip, reach, i < 2 ? 4.5 : 2.5, 0.25 * s, age + i * 4, 1.5F);
                }
            }
        }
        ZombieArms.render(pose, out, mc, partial);
        ZombieThorns.render(pose, out, mc, partial, false);
        buffers.endBatch(type);
        RenderType pale = RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath(
                ZombieEvolution.MODID, folder + "tooth.png"));
        ZombieThorns.render(pose, buffers.getBuffer(pale), mc, partial, true);
        buffers.endBatch(pale);
        pose.popPose();
    }

    private static void eruption(PoseStack pose, VertexConsumer out, Minecraft mc, Vec3 middle, float time) {
        for (int i = 0; i < 10; i++) {
            float up = Mth.clamp((time - ZombieCutscene.DIG - i * 4) / 14, 0, 1);
            float down = Mth.clamp((time - ZombieCutscene.RISEN - 8) / 16, 0, 1); // sink back after the roar
            float grown = up * (1 - down);
            if (grown <= 0) continue;
            double a = i * Math.PI / 5 + 0.3, height = (i % 2 == 0 ? 7 : 4.5) * grown;
            Vec3 root = middle.add(Math.cos(a) * 4.2, -0.2, Math.sin(a) * 4.2);
            // curl in over him, then fling outwards when he roars
            double lean = time < ZombieCutscene.RISEN + 6 ? -1.8 : 1.8;
            rope(pose, out, mc, root, root.add(Math.cos(a) * lean * grown, height, Math.sin(a) * lean * grown),
                    1, 0.3, 0.35, time + i * 5, 2.6F);
        }
    }

    // A wavy, arching vine; reach is how much of the way it has got
    static void rope(PoseStack pose, VertexConsumer out, Minecraft mc, Vec3 start, Vec3 end,
            float reach, double arch, double sway, float age, float thick) {
        Vec3 last = start;
        int parts = ZombieGraphics.pick(8, 12, 18);
        for (int i = 1; i <= parts; i++) {
            double t = (double) i / parts * reach;
            double wave = Math.sin(t * 12 - age * 0.45) * sway * Math.sin(t * Math.PI);
            Vec3 next = start.lerp(end, t).add(wave, Math.sin(t * Math.PI) * arch + wave, wave);
            piece(pose, out, mc, last, next, thick * (1.1F - (float) i / parts * 0.5F));
            last = next;
        }
    }

    // A wrist out of the ground with four curling fingers
    private static void hand(PoseStack pose, VertexConsumer out, Minecraft mc, Vec3 ground, Vec3 grab,
            float grown, float age) {
        Vec3 wrist = ground.lerp(grab, 0.55 * grown).add(0, 0.5 * grown, 0);
        rope(pose, out, mc, ground, wrist, 1, 0.1, 0.08, age, 2.0F);
        for (int f = 0; f < 4; f++) {
            double a = f * Math.PI / 2 + 0.4;
            Vec3 knuckle = wrist.add(Math.cos(a) * 0.45 * grown, 0.35 * grown, Math.sin(a) * 0.45 * grown);
            Vec3 tip = knuckle.lerp(grab.add(0, 0.3, 0), 0.55 + Math.sin(age * 0.3 + f) * 0.15);
            piece(pose, out, mc, wrist, knuckle, 1.0F);
            piece(pose, out, mc, knuckle, tip, 0.65F);
        }
    }

    // Coils climbing round a body
    private static void coils(PoseStack pose, VertexConsumer out, Minecraft mc, Vec3 feet, float age) {
        Vec3 last = feet.add(0.55, 0, 0);
        int parts = ZombieGraphics.pick(20, 30, 42);
        for (int i = 1; i <= parts; i++) {
            double a = i * 7 * Math.PI / parts + Math.sin(age * 0.2) * 0.2;
            double radius = 0.55 - 0.06 * Math.sin(age * 0.4 + i);
            Vec3 next = feet.add(Math.cos(a) * radius, (double) i / parts * 1.45, Math.sin(a) * radius);
            piece(pose, out, mc, last, next, 0.8F);
            last = next;
        }
    }

    // One length of thorny vine stretched between two points
    static void piece(PoseStack pose, VertexConsumer out, Minecraft mc, Vec3 from, Vec3 to, float thick) {
        Vec3 d = to.subtract(from);
        double length = d.length();
        if (length < 0.001) return;
        pose.pushPose();
        pose.translate(from.x, from.y, from.z);
        pose.mulPose(Axis.YP.rotation((float) Math.atan2(d.x, d.z)));
        pose.mulPose(Axis.XP.rotation((float) -Math.asin(d.y / length)));
        pose.scale(thick * 1.6F, thick * 1.6F, (float) (length * 2)); // the segment is half a block long
        segment.render(pose, out, LevelRenderer.getLightColor(mc.level, BlockPos.containing(from)),
                OverlayTexture.NO_OVERLAY, tint);
        pose.popPose();
    }

    private static ModelPart build() {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("vine", CubeListBuilder.create()
                .texOffs(0, 0).addBox(-1.5F, -1.5F, 0, 3, 3, 8)
                .texOffs(0, 0).addBox(1.5F, -0.4F, 2, 1.8F, 0.8F, 1)
                .texOffs(0, 0).addBox(-0.4F, 1.5F, 5, 0.8F, 1.8F, 1), PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64).bakeRoot();
    }
}
