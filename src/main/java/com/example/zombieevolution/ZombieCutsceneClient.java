package com.example.zombieevolution;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;

// Client side of the cutscene: walking, camera and HUD
public class ZombieCutsceneClient {
    private static ZombieCutscene.Start scene;
    private static int time;
    private static ArmorStand camera; // never added to the world, only looked through
    private static boolean oldHideGui;
    private static CameraType oldCameraType;

    private static SimpleSoundInstance music;
    private static ZombieCutscene.Start fight; // what the music belongs to
    private static int musicTime;

    // How far through the dig the Titan is: under 1 digging, over 1 roaring, -1 when not in a cutscene
    static float emerge(int entityId, float partial) {
        if (scene == null || scene.bossId() != entityId) return -1;
        return Math.max(0, (time + partial - ZombieCutscene.DIG) / (ZombieCutscene.RISEN - ZombieCutscene.DIG));
    }

    // Where the Titan is coming up, or null outside that part of the cutscene
    static Vec3 riseSpot() {
        if (scene == null || time < ZombieCutscene.DIG) return null;
        return Vec3.atBottomCenterOf(scene.center()).add(-ZombieCutscene.BACK, 0, 0);
    }

    static int time() {
        return time;
    }

    // Camera shake, petals and dirt timed to his climb
    private static void effects(Minecraft mc) {
        Vec3 spot = riseSpot();
        if (spot == null) return;
        int length = ZombieCutscene.RISEN - ZombieCutscene.DIG;
        for (double burst : new double[] {0.08, 0.2, 0.45, 0.72}) {
            if (time == ZombieCutscene.DIG + (int) (length * burst)) ZombieBossAnimation.shake(1.5F);
        }
        int roar = ZombieCutscene.RISEN + 6;
        if (time >= roar && time < roar + 14) ZombieBossAnimation.shake(2.2F);
        if (time == roar) {
            var random = mc.level.random;
            for (int i = 0; i < 260; i++) {
                double a = random.nextDouble() * Math.PI * 2, speed = 0.2 + random.nextDouble() * 0.5;
                mc.level.addParticle(ParticleTypes.CHERRY_LEAVES, spot.x + Math.cos(a) * random.nextDouble() * 4,
                        spot.y + 2 + random.nextDouble() * 6, spot.z + Math.sin(a) * random.nextDouble() * 4,
                        Math.cos(a) * speed, 0.1, Math.sin(a) * speed);
            }
        }
    }

    static void init() {
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::musicTick);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::tick);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::input);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::angles);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::names);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            stop();
            stopMusic();
        });
    }

    static void start(ZombieCutscene.Start payload) {
        Minecraft mc = Minecraft.getInstance();
        if (scene == null) {
            oldHideGui = mc.options.hideGui;
            oldCameraType = mc.options.getCameraType();
        }
        stopMusic();
        fight = payload;
        musicTime = 0;
        scene = payload;
        time = 0;
        camera = null;
        mc.setScreen(null);
    }

    private static void stop() {
        if (scene == null) return;
        Minecraft mc = Minecraft.getInstance();
        ZombieBossAnimation.play(scene.bossId(), ZombieBossAnimation.COIL, 0);
        scene = null;
        camera = null;
        mc.options.hideGui = oldHideGui;
        mc.options.setCameraType(oldCameraType);
        if (mc.player != null) mc.setCameraEntity(mc.player);
    }

    // Loops until the Titan dies, you die or you get far away
    private static void musicTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (fight == null || mc.isPaused()) return;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || !player.isAlive()
                || player.blockPosition().distSqr(fight.center()) > 64 * 64
                || mc.level.getEntity(fight.bossId()) instanceof LivingEntity titan && titan.isDeadOrDying()) {
            stopMusic();
            return;
        }
        mc.getMusicManager().stopPlaying(); // keep vanilla music out of the way
        if (musicTime++ == ZombieCutscene.MUSIC_START) {
            music = new SimpleSoundInstance(
                    ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "boss_theme"),
                    SoundSource.RECORDS, 1.0F, 1.0F, SoundInstance.createUnseededRandom(),
                    true, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
            mc.getSoundManager().play(music);
        }
    }

    static void stopMusic() {
        if (music != null) Minecraft.getInstance().getSoundManager().stop(music);
        music = null;
        fight = null;
    }

    private static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (scene == null || mc.isPaused()) return;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || !player.isAlive() || time >= ZombieCutscene.END
                || player.blockPosition().distSqr(scene.center()) > 40 * 40) {
            stop();
            return;
        }
        time++;
        effects(mc);
        mc.options.hideGui = true;
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        player.setSprinting(false);
        if (time < ZombieCutscene.OVERVIEW) {
            player.setYRot(90);
            player.setXRot(0);
            return;
        }
        // Stand still while the camera is away
        player.xxa = 0;
        player.zza = 0;
        player.setJumping(false);

        Vec3 middle = Vec3.atBottomCenterOf(scene.center());
        if (time < ZombieCutscene.WIDE) {
            closeUp(mc);
        } else if (time < ZombieCutscene.DIG) { // high outside view, drifting slowly
            float t = (time - ZombieCutscene.WIDE) / (float) (ZombieCutscene.DIG - ZombieCutscene.WIDE);
            aim(middle.add(20 - 4 * t, 24, 14), middle.add(0, 1, 0), time == ZombieCutscene.WIDE);
        } else {
            Vec3 spot = middle.add(-ZombieCutscene.BACK, 0, 0); // where the Titan comes up
            Entity titan = mc.level.getEntity(scene.bossId());
            int hands = ZombieCutscene.DIG + 34, face = ZombieCutscene.RISEN - 4;
            if (time < hands) { // down in the dirt as the first claw punches out
                double t = (time - ZombieCutscene.DIG) / 34.0;
                aim(spot.add(7 - t * 1.5, 0.7, 3.5 - t), spot.add(0, 1.6 + t, 0), time == ZombieCutscene.DIG);
            } else if (time < face) { // circle him and tilt up as he climbs
                float t = (time - hands) / (float) (face - hands);
                double angle = Math.toRadians(-55 + 110 * t);
                double bossY = titan != null ? titan.getY() : middle.y - ZombieCutscene.DEPTH * (1 - t);
                aim(spot.add(Math.cos(angle) * 14, 1.2 + 4 * t, Math.sin(angle) * 14),
                        new Vec3(spot.x, Math.max(middle.y + 1, bossY + 3.5), spot.z), time == hands);
            } else { // low in front of him: push in on the rose as it opens, then pull back fast
                double in = Mth.clamp((time - face) / 12.0, 0, 1);
                double back = Mth.clamp((time - ZombieCutscene.RISEN - 6) / 6.0, 0, 1);
                aim(spot.add(9 - 3 * in + 7 * back, 2.2 - back * 0.6, 1.8), spot.add(0, 4.4 - back * 0.8, 0),
                        time == face);
            }
        }
        if (mc.getCameraEntity() != camera) mc.setCameraEntity(camera);
    }

    // A shot from the front of each player. Big groups share, so there are at most five shots
    private static void closeUp(Minecraft mc) {
        java.util.List<Entity> players = scene.players().stream()
                .map(id -> mc.level.getEntity(id)).filter(java.util.Objects::nonNull).toList();
        if (players.isEmpty()) players = java.util.List.of(mc.player);
        int count = players.size(), shots = Math.min(count, 5);
        int length = ZombieCutscene.WIDE - ZombieCutscene.OVERVIEW;
        int passed = time - ZombieCutscene.OVERVIEW;
        int shot = passed * shots / length;
        boolean cut = passed == 0 || shot != (passed - 1) * shots / length;
        var group = players.subList(shot * count / shots, (shot + 1) * count / shots);

        Vec3 focus = Vec3.ZERO;
        for (Entity entity : group) focus = focus.add(entity.position());
        focus = focus.scale(1.0 / group.size());
        double spread = 0;
        for (Entity entity : group) spread = Math.max(spread, focus.distanceTo(entity.position()));
        // They face -x, so the camera stands on that side
        aim(focus.add(-2.8 - spread * 1.5, 2.0 + spread * 0.4, 0), focus.add(0, 1.3, 0), cut);
    }

    // Names stay visible over the avatars even though the HUD is hidden
    private static void names(RenderNameTagEvent event) {
        if (scene != null && time >= ZombieCutscene.OVERVIEW && time < ZombieCutscene.DIG
                && scene.players().contains(event.getEntity().getId())) {
            event.setCanRender(TriState.TRUE);
        }
    }

    // Moves the camera smoothly, or jumps straight there on a cut
    static Entity aim(Vec3 from, Vec3 at, boolean cut) {
        Minecraft mc = Minecraft.getInstance();
        if (camera == null) {
            camera = new ArmorStand(EntityType.ARMOR_STAND, mc.level);
            cut = true;
        }
        Vec3 d = at.subtract(from);
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        float oldYaw = camera.getYRot(), oldPitch = camera.getXRot();
        Vec3 old = camera.position();
        yaw = oldYaw + Mth.wrapDegrees(yaw - oldYaw);

        double feet = from.y - camera.getEyeHeight();
        camera.setPos(from.x, feet, from.z);
        camera.setYRot(yaw);
        camera.setXRot(pitch);
        camera.setYHeadRot(yaw);
        camera.xo = camera.xOld = cut ? from.x : old.x;
        camera.yo = camera.yOld = cut ? feet : old.y;
        camera.zo = camera.zOld = cut ? from.z : old.z;
        camera.yRotO = camera.yHeadRotO = cut ? yaw : oldYaw;
        camera.xRotO = cut ? pitch : oldPitch;
        return camera;
    }

    static void resetCamera() {
        camera = null;
    }

    private static void input(MovementInputUpdateEvent event) {
        if (scene == null) return;
        var input = event.getInput();
        boolean walk = time < ZombieCutscene.OVERVIEW - 5; // stop before the camera leaves
        input.forwardImpulse = walk ? 0.6F : 0;
        input.leftImpulse = 0;
        input.up = walk;
        input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
    }

    // Lock the view so the mouse cannot look away during the walk
    private static void angles(ViewportEvent.ComputeCameraAngles event) {
        if (scene == null || time >= ZombieCutscene.OVERVIEW) return;
        event.setYaw(90);
        event.setPitch(0);
    }
}
