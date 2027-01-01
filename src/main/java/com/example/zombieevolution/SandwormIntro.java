package com.example.zombieevolution;

import java.util.UUID;

import com.mojang.authlib.GameProfile;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;

// The entrance, as each player sees it. The actor is a stand-in; your real body waits where you were
final class SandwormIntro {
    private static final int WALK = 70, MAP = 105, AHEAD = 125, ZOOM = 215, TURN = 245;
    private static final int STORM_END = Sandworm.SCENE_END + 220;
    // The drop is 10 seconds (200 ticks) into the song, so this lands it as you get control back
    private static final int MUSIC_START = Sandworm.SCENE_END - 200;

    private static SimpleSoundInstance theme;
    private static Vec3 arena;
    private static int wormGone;

    private static Sandworm.Intro scene;
    private static int time;
    private static Vec3 spot, ahead, side; // where you stand, toward the temple, and to the right of that
    private static float facing;
    private static ArmorStand camera;
    private static RemotePlayer actor;
    private static Sandworm worm;
    private static boolean oldHideGui;
    private static CameraType oldView;

    static void register() {
        NeoForge.EVENT_BUS.addListener(SandwormIntro::tick);
        NeoForge.EVENT_BUS.addListener(SandwormIntro::musicTick);
        NeoForge.EVENT_BUS.addListener((MovementInputUpdateEvent event) -> {
            if (!watching()) return;
            var input = event.getInput();
            input.forwardImpulse = input.leftImpulse = 0;
            input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
        });
        NeoForge.EVENT_BUS.addListener((RenderPlayerEvent.Pre event) -> {
            if (watching() && event.getEntity() == Minecraft.getInstance().player) event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((ViewportEvent.RenderFog event) -> {
            float storm = storm();
            if (storm <= 0) return;
            event.setNearPlaneDistance(Mth.lerp(storm, event.getNearPlaneDistance(), 4));
            event.setFarPlaneDistance(Mth.lerp(storm, event.getFarPlaneDistance(), 22));
            event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((ViewportEvent.ComputeFogColor event) -> {
            float storm = storm();
            event.setRed(Mth.lerp(storm, event.getRed(), 0.72F));
            event.setGreen(Mth.lerp(storm, event.getGreen(), 0.56F));
            event.setBlue(Mth.lerp(storm, event.getBlue(), 0.34F));
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            if (watching()) restore(Minecraft.getInstance());
            stopTheme();
            scene = null;
            camera = null;
        });
    }

    private static boolean watching() {
        return scene != null && time < Sandworm.SCENE_END;
    }

    // 0 for clear air, 1 for the full storm
    private static float storm() {
        if (scene == null || time < ZOOM) return 0;
        return Mth.clamp(Math.min((time - ZOOM) / 20F, (STORM_END - time) / 60F), 0, 1);
    }

    static void start(Sandworm.Intro intro) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        stopTheme();
        scene = intro;
        arena = Vec3.atBottomCenterOf(intro.temple());
        time = 0;
        spot = new Vec3(intro.x(), intro.y(), intro.z());
        ahead = Vec3.atBottomCenterOf(intro.temple()).subtract(spot).multiply(1, 0, 1);
        ahead = ahead.length() < 1 ? new Vec3(0, 0, -1) : ahead.normalize();
        side = new Vec3(-ahead.z, 0, ahead.x);
        facing = yawOf(ahead);
        oldHideGui = mc.options.hideGui;
        oldView = mc.options.getCameraType();
        camera = null;

        var skin = mc.player;
        actor = new RemotePlayer(mc.level, new GameProfile(UUID.randomUUID(), "explorer")) {
            @Override
            public PlayerSkin getSkin() {
                return skin.getSkin();
            }

            @Override
            public void tick() {
                tickCount++;
                act(this);
            }
        };
        actor.setId(-48001);
        actor.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.TORCH));
        actor.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.FILLED_MAP));
        Vec3 begin = spot.subtract(ahead.scale(12));
        actor.setPos(begin.x, begin.y, begin.z);
        mc.level.addEntity(actor);
    }

    private static void playTheme(Minecraft mc) {
        wormGone = 0;
        theme = new SimpleSoundInstance(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "worm_theme"),
                SoundSource.RECORDS, 1.0F, 1.0F, SoundInstance.createUnseededRandom(),
                true, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        mc.getSoundManager().play(theme);
    }

    private static void stopTheme() {
        if (theme != null) Minecraft.getInstance().getSoundManager().stop(theme);
        theme = null;
    }

    // Loops until the worm dies or despawns, you die or you get far away
    private static void musicTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (theme == null || mc.isPaused()) return;
        if (mc.player == null || mc.level == null || !mc.player.isAlive()
                || mc.player.distanceToSqr(arena) > 96 * 96) {
            stopTheme();
            return;
        }
        mc.getMusicManager().stopPlaying(); // keep vanilla music out of the way
        if (watching()) return;
        boolean alive = false;
        for (Entity entity : mc.level.entitiesForRendering()) {
            // the cutscene's own worm has a negative id
            if (entity instanceof Sandworm real && real.getId() > 0) {
                if (real.isDeadOrDying()) {
                    stopTheme();
                    return;
                }
                alive = true;
            }
        }
        wormGone = alive ? 0 : wormGone + 1;
        if (wormGone > 40) stopTheme();
    }

    // The stand-in's part: walk, check the map, look up, turn away, turn back
    private static void act(RemotePlayer who) {
        boolean walking = time < WALK;
        Vec3 at = spot.subtract(ahead.scale(12 * Math.max(0, 1 - time / (double) WALK)));
        who.setPos(at.x, at.y, at.z);
        who.walkAnimation.update(walking ? 0.8F : 0, 0.4F);
        float yaw = facing;
        if (time >= ZOOM) yaw += 180 * ease((time - ZOOM) / 14F); // turns his back on it
        if (time >= TURN) yaw += 180 * ease((time - TURN) / 10F); // and spins round again
        float pitch = time >= WALK && time < MAP ? 50 * ease((time - WALK) / 10F)
                : time >= MAP && time < AHEAD ? 50 * (1 - ease((time - MAP) / 8F)) : walking ? 12 : 0;
        who.setYRot(yaw);
        who.setXRot(pitch);
        who.yBodyRot = who.yHeadRot = yaw;
    }

    private static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (scene == null || mc.isPaused()) return;
        if (mc.level == null || mc.player == null) {
            scene = null;
            return;
        }
        time++;
        if (time == MUSIC_START && mc.player.isAlive()) playTheme(mc);
        if (time >= STORM_END) {
            scene = null;
            return;
        }
        if (storm() > 0) blow(mc);
        if (time > Sandworm.SCENE_END) return;
        if (time == Sandworm.SCENE_END) {
            restore(mc);
            return;
        }
        mc.options.hideGui = true;
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        mc.player.setYRot(facing); // so you come back facing it
        mc.player.setXRot(-10);

        Vec3 head = actor.position().add(0, 1.6, 0);
        if (time < WALK) { // walking, seen from ahead and to one side
            aim(head.add(ahead.scale(5)).add(side.scale(3)).add(0, 0.3, 0), head, time == 1);
            if (time % 9 == 0) play(SoundEvents.SAND_STEP, 0.8F);
        } else if (time < MAP) { // over his shoulder at the map
            aim(head.subtract(ahead.scale(1.3)).subtract(side.scale(0.7)).add(0, 0.6, 0),
                    head.add(ahead.scale(0.7)).add(0, -0.8, 0), time == WALK);
            if (time == WALK + 4) play(SoundEvents.BOOK_PAGE_TURN, 1);
        } else if (time < AHEAD) {
            aim(head.subtract(ahead.scale(3)).add(side).add(0, 0.5, 0), head.add(ahead.scale(20)), time == MAP);
        } else if (time < ZOOM) {
            zoom(mc);
        } else if (time < TURN) { // the storm rolls in
            aim(head.add(ahead.scale(4)).add(side.scale(1.5)), head, time == ZOOM);
            if (time == ZOOM + 2) {
                discardWorm();
                play(SoundEvents.ELYTRA_FLYING, 0.6F);
            }
        } else { // and out of it comes the worm
            if (time == TURN) {
                summon(mc, spot.add(ahead.scale(45)), facing + 180);
                play(SoundEvents.WARDEN_ROAR, 0.8F);
            }
            if (worm != null) worm.show = 8 + 17 * (time - TURN) / (float) (Sandworm.SCENE_END - TURN);
            aim(head.subtract(ahead.scale(3.5)).add(side.scale(1.2)).add(0, 0.4, 0),
                    head.add(ahead.scale(18)).add(0, 3, 0), time == TURN);
        }
        if (camera != null && mc.getCameraEntity() != camera) mc.setCameraEntity(camera);
    }

    // The camera races out over the sand while the whole worm leaps past
    private static void zoom(Minecraft mc) {
        Vec3 origin = spot.add(ahead.scale(34)).subtract(side.scale(40));
        float p = (time - AHEAD) / (float) (ZOOM - AHEAD);
        if (time == AHEAD) {
            summon(mc, origin, yawOf(side));
            play(SoundEvents.WARDEN_EMERGE, 0.7F);
        }
        if (worm == null) return;
        worm.show = 110 * p;
        double u = Math.max(0, worm.show - 12);
        Vec3 body = origin.add(side.scale(u)).add(0, Math.max(2, SandwormRenderer.arc((float) u)), 0);
        Vec3 from = spot.add(0, 3, 0).lerp(spot.add(ahead.scale(2)).add(0, 14, 0), ease(p * 3));
        aim(from, body, false);
        if (time % 8 == 0) play(SoundEvents.SAND_BREAK, 0.5F);
        if (time == AHEAD + 30) play(SoundEvents.RAVAGER_ROAR, 0.6F);
    }

    private static void summon(Minecraft mc, Vec3 at, float yaw) {
        discardWorm();
        worm = Sandworm.TYPE.get().create(mc.level);
        if (worm == null) return;
        worm.setId(-48002);
        worm.setPos(at.x, at.y, at.z);
        worm.setYRot(yaw);
        worm.show = 0;
        mc.level.addEntity(worm);
    }

    private static void discardWorm() {
        if (worm != null) worm.discard();
        worm = null;
    }

    private static void restore(Minecraft mc) {
        discardWorm();
        if (actor != null) actor.discard();
        actor = null;
        camera = null;
        mc.options.hideGui = oldHideGui;
        mc.options.setCameraType(oldView);
        if (mc.player != null) mc.setCameraEntity(mc.player);
    }

    private static void blow(Minecraft mc) {
        Entity eye = mc.getCameraEntity();
        if (eye == null) return;
        var random = mc.level.random;
        var sand = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.SAND.defaultBlockState());
        var dust = new DustParticleOptions(new org.joml.Vector3f(0.8F, 0.65F, 0.4F), 3);
        for (int i = 0; i < 120 * storm(); i++) {
            double x = eye.getX() + random.nextDouble() * 24 - 12, z = eye.getZ() + random.nextDouble() * 24 - 12;
            double y = eye.getEyeY() + random.nextDouble() * 8 - 2;
            mc.level.addParticle(i % 3 == 0 ? dust : sand, x, y, z, 1.4, 0, 0.5);
        }
    }

    // Glides the camera, or jumps straight there on a cut
    private static void aim(Vec3 from, Vec3 look, boolean cut) {
        Minecraft mc = Minecraft.getInstance();
        if (camera == null) {
            camera = new ArmorStand(EntityType.ARMOR_STAND, mc.level);
            cut = true;
        }
        Vec3 to = look.subtract(from);
        float yaw = yawOf(to);
        float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z)));
        float oldYaw = camera.getYRot(), oldPitch = camera.getXRot();
        Vec3 old = camera.position();
        double feet = from.y - camera.getEyeHeight();
        yaw = cut ? yaw : oldYaw + Mth.wrapDegrees(yaw - oldYaw);
        camera.setPos(from.x, feet, from.z);
        camera.setYRot(yaw);
        camera.setXRot(pitch);
        camera.setYHeadRot(yaw);
        camera.xo = camera.xOld = cut ? from.x : old.x;
        camera.yo = camera.yOld = cut ? feet : old.y;
        camera.zo = camera.zOld = cut ? from.z : old.z;
        camera.yRotO = camera.yHeadRotO = cut ? yaw : oldYaw;
        camera.xRotO = cut ? pitch : oldPitch;
    }

    private static float yawOf(Vec3 way) {
        return (float) Math.toDegrees(Math.atan2(-way.x, way.z));
    }

    private static void play(SoundEvent sound, float pitch) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, 1));
    }

    private static float ease(float x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }
}
