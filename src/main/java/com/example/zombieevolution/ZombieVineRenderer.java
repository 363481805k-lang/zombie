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
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;

// Draws the vines flying from the Titan and coiling round whoever they catch
public class ZombieVineRenderer {
    private static final class Lash {
        ZombieBossAttacks.Vine vine;
        int age;
    }

    private static final Map<Integer, Lash> lashes = new HashMap<>(); // by trapped player
    private static ModelPart segment;

    static void init() {
        NeoForge.EVENT_BUS.addListener(ZombieVineRenderer::tick);
        NeoForge.EVENT_BUS.addListener(ZombieVineRenderer::input);
        NeoForge.EVENT_BUS.addListener(ZombieVineRenderer::render);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> lashes.clear());
    }

    static void receive(ZombieBossAttacks.Vine vine) {
        if (vine.state() == ZombieBossAttacks.RELEASE) {
            lashes.remove(vine.player());
            return;
        }
        Lash lash = new Lash();
        lash.vine = vine;
        lashes.put(vine.player(), lash);
    }

    private static void tick(ClientTickEvent.Pre event) {
        if (Minecraft.getInstance().isPaused()) return;
        // The server releases them; the age limit is only a backup
        lashes.values().removeIf(lash -> ++lash.age > ZombieBossAttacks.HOLD + 20);
    }

    private static void input(MovementInputUpdateEvent event) {
        Lash lash = lashes.get(event.getEntity().getId());
        if (lash == null || lash.vine.state() != ZombieBossAttacks.TRAP) return;
        var input = event.getInput(); // sneak still works, to break free
        input.forwardImpulse = input.leftImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = false;
    }

    private static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || lashes.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack pose = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        RenderType type = RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath(
                ZombieEvolution.MODID, "textures/boss/vine.png"));
        VertexConsumer out = buffers.getBuffer(type);
        if (segment == null) segment = build();

        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        for (Lash lash : lashes.values()) {
            Entity boss = mc.level.getEntity(lash.vine.boss());
            if (boss == null) continue;
            float age = lash.age + partial;
            boolean trapped = lash.vine.state() == ZombieBossAttacks.TRAP;
            Entity victim = mc.level.getEntity(lash.vine.player());
            Vec3 end = trapped && victim != null ? victim.getPosition(partial).add(0, 0.9, 0)
                    : new Vec3(lash.vine.x(), lash.vine.y() + 0.1, lash.vine.z());
            Vec3 start = boss.getPosition(partial).add(0, 3.9, 0);
            float reach = trapped ? 1 : Mth.clamp(age / ZombieBossAttacks.WINDUP, 0, 1);
            for (int strand = -1; strand <= 1; strand += 2) {
                Vec3 last = start;
                for (int i = 1; i <= 24; i++) {
                    double t = i / 24.0 * reach;
                    double wave = Math.sin(t * 14 - age * 0.45 + strand) * 0.3 * Math.sin(t * Math.PI);
                    Vec3 next = start.lerp(end, t).add(wave * strand, Math.sin(t * Math.PI) * 2.2 + wave, wave);
                    piece(pose, out, mc, last, next, 1.0F);
                    last = next;
                }
            }
            if (trapped && victim != null) { // coils climbing round the body, growing in quickly
                Vec3 feet = victim.getPosition(partial);
                int pieces = (int) (48 * Mth.clamp(age / 8, 0, 1));
                Vec3 last = feet.add(0.55, 0, 0);
                for (int i = 1; i <= pieces; i++) {
                    double a = i * Math.PI / 6 + Math.sin(age * 0.2) * 0.2;
                    double radius = 0.55 - 0.06 * Math.sin(age * 0.4 + i);
                    Vec3 next = feet.add(Math.cos(a) * radius, i / 48.0 * 1.45, Math.sin(a) * radius);
                    piece(pose, out, mc, last, next, 0.8F);
                    last = next;
                }
            }
        }
        pose.popPose();
        buffers.endBatch(type);
    }

    // One length of thorny vine stretched between two points
    private static void piece(PoseStack pose, VertexConsumer out, Minecraft mc, Vec3 from, Vec3 to, float thick) {
        Vec3 d = to.subtract(from);
        double length = d.length();
        if (length < 0.001) return;
        pose.pushPose();
        pose.translate(from.x, from.y, from.z);
        pose.mulPose(Axis.YP.rotation((float) Math.atan2(d.x, d.z)));
        pose.mulPose(Axis.XP.rotation((float) -Math.asin(d.y / length)));
        pose.scale(thick, thick, (float) (length * 2)); // the segment is half a block long
        segment.render(pose, out, LevelRenderer.getLightColor(mc.level, BlockPos.containing(from)),
                OverlayTexture.NO_OVERLAY);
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
