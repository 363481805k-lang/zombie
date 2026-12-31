package com.example.zombieevolution;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.common.NeoForge;

// Client side of the death scene: camera, animation and the tendrils turning on him
class ZombieDeathClient {
    private static ZombieDeath.Start scene;
    private static int time;
    private static boolean oldHideGui;
    private static CameraType oldCameraType;

    static void init() {
        NeoForge.EVENT_BUS.addListener(ZombieDeathClient::tick);
        NeoForge.EVENT_BUS.addListener(ZombieDeathClient::input);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> stop());
    }

    static boolean active(int boss) {
        return scene != null && scene.boss() == boss;
    }

    static boolean running() {
        return scene != null;
    }

    static void start(ZombieDeath.Start payload) {
        Minecraft mc = Minecraft.getInstance();
        if (scene == null) {
            oldHideGui = mc.options.hideGui;
            oldCameraType = mc.options.getCameraType();
        }
        ZombieCutsceneClient.stopMusic();
        ZombieCutsceneClient.resetCamera();
        ZombieThorns.clear();
        ZombieArms.clear();
        scene = payload;
        time = 0;
        mc.setScreen(null);
        ZombieBossAnimation.play(payload.boss(), ZombieBossAnimation.DEATH, ZombieDeath.END);
    }

    private static void stop() {
        if (scene == null) return;
        Minecraft mc = Minecraft.getInstance();
        scene = null;
        ZombieCutsceneClient.resetCamera();
        mc.options.hideGui = oldHideGui;
        mc.options.setCameraType(oldCameraType);
        if (mc.player != null) mc.setCameraEntity(mc.player);
    }

    private static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (scene == null || mc.isPaused()) return;
        if (mc.player == null || mc.level == null || !mc.player.isAlive() || time >= ZombieDeath.END + 20) {
            stop();
            return;
        }
        time++;
        mc.options.hideGui = true;
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        if (time == 45 || time == 65 || time == 85 || time == 108) ZombieBossAnimation.shake(2.0F);
        if (time > ZombieDeath.DRAG && time < ZombieDeath.UNDER) ZombieBossAnimation.shake(0.6F);
        if (time == ZombieDeath.UNDER) ZombieBossAnimation.shake(3.0F);

        // a slow circle around him that sinks and closes in as he goes under
        Vec3 ground = new Vec3(scene.x(), scene.floor(), scene.z());
        double sink = Mth.clamp((time - ZombieDeath.DRAG) / 100.0, 0, 1);
        double angle = time * 0.012, far = 14 - 4 * sink;
        Entity cameraEntity = ZombieCutsceneClient.aim(
                ground.add(Math.cos(angle) * far, 6 - 2 * sink, Math.sin(angle) * far),
                ground.add(0, 3.5 - 3 * sink, 0), time == 1);
        if (mc.getCameraEntity() != cameraEntity) mc.setCameraEntity(cameraEntity);
    }

    private static void input(MovementInputUpdateEvent event) {
        if (scene == null) return;
        var input = event.getInput();
        input.forwardImpulse = input.leftImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
    }

    static void tendrils(PoseStack pose, VertexConsumer out, Minecraft mc, float partial) {
        if (scene == null || time > ZombieDeath.UNDER) return;
        Entity boss = mc.level.getEntity(scene.boss());
        if (boss == null) return;
        float age = time + partial;
        Vec3 at = boss.getPosition(partial);
        double floor = scene.floor();

        if (age < ZombieDeath.HAUL) { // the ropes that drag him to the middle
            for (int i = 0; i < 4; i++) {
                double a = i * Math.PI / 2;
                Vec3 root = new Vec3(scene.x() + Math.cos(a) * 1.5, floor, scene.z() + Math.sin(a) * 1.5);
                ZombieVineRenderer.rope(pose, out, mc, root, at.add(0, 1.5 + i * 0.7, 0), Math.min(1, age / 6),
                        0.5, 0.15, age + i * 3, 1.6F);
            }
        }

        // his four back tendrils rear up, swing round and stab him one after another
        for (int i = 0; i < 4; i++) {
            float reach = Mth.clamp((age - 25 - i * 20) / 20, 0, 1);
            double side = i % 2 == 0 ? -1 : 1, a = i * Math.PI / 2 + 0.7;
            Vec3 root = at.add(side * 0.6, i < 2 ? 4.8 : 3.4, 0);
            Vec3 chest = at.add(Math.cos(a) * 0.3, 2.5 + i * 0.6, Math.sin(a) * 0.3);
            if (reach <= 0) { // still writhing in the air
                Vec3 wild = root.add(Math.cos(a + age * 0.2) * 4, 2 + Math.sin(age * 0.3 + i), Math.sin(a + age * 0.2) * 4);
                ZombieVineRenderer.rope(pose, out, mc, root, wild, 1, 1.5, 0.5, age + i * 4, 1.4F);
            } else {
                ZombieVineRenderer.rope(pose, out, mc, root, chest, reach, 6, 0.4 * (1 - reach), age + i * 4, 1.6F);
            }
        }
        // then more burst from the ground, lash on and haul him down
        float grab = Mth.clamp((age - 110) / 30, 0, 1);
        if (grab <= 0) return;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            Vec3 root = new Vec3(scene.x() + Math.cos(a) * 4.5, floor - 0.2, scene.z() + Math.sin(a) * 4.5);
            Vec3 hold = new Vec3(at.x + Math.cos(a) * 0.7, Math.max(floor, at.y + 1.5 + (i % 3)), at.z + Math.sin(a) * 0.7);
            ZombieVineRenderer.rope(pose, out, mc, root, hold, grab, 2.5 * (1 - 0.7 * grab), 0.2, age + i * 3, 1.5F);
        }
    }
}
