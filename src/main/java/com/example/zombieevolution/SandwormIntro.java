package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerModelPart;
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
import net.neoforged.neoforge.common.NeoForge;

// The Bloom Worm's entrance. Every player nearby is in it: stand-ins with their skins act it out together,
// while the real bodies wait, hidden, where they were
final class SandwormIntro {
    // walk up, read the map, look up, look back, the dive over their heads, it rises and roars
    private static final int WALK = 80, LOOK_UP = 125, LOOK_BACK = 150, DIVE = 190, TURN_FRONT = 245, RISE = 285;
    // The drop is 10 seconds (200 ticks) into the song, so this lands it as you get control back
    private static final int MUSIC_START = Sandworm.SCENE_END - 200;
    private static final double BEHIND = 70, BEYOND = 80; // where it bursts out and where it dives in
    private static final float HEIGHT = 100;

    private static SimpleSoundInstance theme;
    private static Vec3 ground;
    private static int wormGone;

    private static Sandworm.Intro scene;
    private static int time;
    private static Vec3 spot, ahead, side; // where the leader stands, toward the worm's ground, and to the right
    private static float facing;
    private static ArmorStand camera;
    private static final List<RemotePlayer> actors = new ArrayList<>();
    private static RemotePlayer leader; // the one who woke it: holds the map, gets the close ups
    private static Sandworm worm;
    private static boolean oldHideGui;
    private static CameraType oldView;

    static void register() {
        NeoForge.EVENT_BUS.addListener(SandwormIntro::tick);
        NeoForge.EVENT_BUS.addListener(SandwormIntro::musicTick);
        NeoForge.EVENT_BUS.addListener((MovementInputUpdateEvent event) -> {
            if (scene == null) return;
            var input = event.getInput();
            input.forwardImpulse = input.leftImpulse = 0;
            input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
        });
        // hide the real bodies of everyone who has a stand-in
        NeoForge.EVENT_BUS.addListener((RenderPlayerEvent.Pre event) -> {
            if (scene != null && scene.players().contains(event.getEntity().getId())) event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            if (scene != null) restore(Minecraft.getInstance());
            stopTheme();
        });
    }

    static void start(Sandworm.Intro intro) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (scene != null) restore(mc);
        stopTheme();
        scene = intro;
        time = 0;
        ground = Vec3.atBottomCenterOf(intro.centre());
        spot = new Vec3(intro.x(), intro.y(), intro.z());
        ahead = ground.subtract(spot).multiply(1, 0, 1);
        ahead = ahead.length() < 1 ? new Vec3(0, 0, -1) : ahead.normalize();
        side = new Vec3(-ahead.z, 0, ahead.x);
        facing = yawOf(ahead);
        oldHideGui = mc.options.hideGui;
        oldView = mc.options.getCameraType();
        mc.setScreen(null);

        leader = null;
        int place = 0;
        for (int id : intro.players()) { // the one who woke it comes first
            if (!(mc.level.getEntity(id) instanceof AbstractClientPlayer real)) continue;
            RemotePlayer actor = actor(mc, real, place);
            if (place++ == 0) leader = actor;
        }
        if (leader == null) leader = actor(mc, mc.player, 0);
    }

    private static RemotePlayer actor(Minecraft mc, AbstractClientPlayer real, int place) {
        // the leader in the middle, the others a little ahead on both sides where they can see the map
        double[] across = {0, 1.4, -1.4, 2.6, -2.6};
        int column = place % across.length, row = place / across.length;
        Vec3 stand = spot.add(side.scale(across[column]))
                .add(ahead.scale((column == 0 ? 0 : 0.6) - 2.2 * row));
        RemotePlayer actor = new RemotePlayer(mc.level,
                new GameProfile(UUID.randomUUID(), real.getGameProfile().getName())) {
            @Override
            public PlayerSkin getSkin() {
                return real.getSkin();
            }

            // hat, jacket, sleeves, trouser legs and cape, as the real player has them set
            @Override
            public boolean isModelPartShown(PlayerModelPart part) {
                return real.isModelPartShown(part);
            }

            @Override
            public void tick() {
                tickCount++;
                act(this, stand, place);
            }
        };
        actor.setId(-48010 - place);
        if (place == 0) actor.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.FILLED_MAP));
        actor.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TORCH));
        Vec3 begin = stand.subtract(ahead.scale(12));
        actor.setPos(begin.x, begin.y, begin.z);
        actor.setYRot(facing);
        actor.yRotO = actor.yBodyRot = actor.yBodyRotO = actor.yHeadRot = actor.yHeadRotO = facing;
        mc.level.addEntity(actor);
        actors.add(actor);
        return actor;
    }

    // Where the leader's map hand is once they have stopped
    private static Vec3 mapHand() {
        return floor(spot).add(side.scale(0.38)).add(ahead.scale(0.35)).add(0, 0.85, 0);
    }

    // One stand-in's part. The body only ever turns part way round and comes back the same way, never a spin
    private static void act(RemotePlayer who, Vec3 stand, int place) {
        int t = time - (place % 3) * 2; // not quite in step
        Vec3 at = floor(stand.subtract(ahead.scale(12 * Math.max(0, 1 - time / (double) WALK))));
        who.setPos(at.x, at.y, at.z);
        who.walkAnimation.update(time < WALK ? 0.8F : 0, 0.4F);

        float turned = ease((t - LOOK_BACK) / 22F) * (1 - ease((t - TURN_FRONT) / 30F));
        float body = facing + 105 * turned, head = facing + 170 * turned;
        float pitch;
        if (t < WALK) pitch = 10;
        else if (t < LOOK_UP) pitch = 38 * ease((t - WALK) / 10F); // reading the map
        else if (t < LOOK_BACK) pitch = Mth.lerp(ease((t - LOOK_UP) / 12F), 38, -28); // something overhead
        else if (t < DIVE + 20) pitch = -12;
        else if (t < RISE) pitch = -45 * (1 - ease((t - TURN_FRONT - 20) / 20F)); // watching it pass over
        else pitch = -22;

        if (place > 0) { // everyone else watches the hand with the map
            float watch = ease((t - WALK + 8) / 12F) * (1 - ease((t - LOOK_UP) / 10F));
            if (watch > 0) {
                Vec3 to = mapHand().subtract(at.add(0, 1.62, 0));
                float turn = Mth.wrapDegrees(yawOf(to) - facing);
                float down = (float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z)));
                head = Mth.lerp(watch, head, facing + turn);
                body = Mth.lerp(watch, body, facing + turn * 0.5F);
                pitch = Mth.lerp(watch, pitch, down);
            }
        }

        // the old values too, or the model swings round from zero between ticks
        who.yBodyRotO = who.yBodyRot;
        who.yHeadRotO = who.yHeadRot;
        who.setYRot(head);
        who.setXRot(pitch);
        who.yBodyRot = body;
        who.yHeadRot = head;
    }

    private static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (scene == null || mc.isPaused()) return;
        if (mc.level == null || mc.player == null || !mc.player.isAlive()) {
            restore(mc);
            return;
        }
        time++;
        if (time == MUSIC_START) playTheme(mc, ground, "worm_theme");
        if (time >= Sandworm.SCENE_END) {
            finish(mc);
            return;
        }
        mc.options.hideGui = true;
        mc.options.setCameraType(CameraType.FIRST_PERSON);

        Vec3 eye = leader.position().add(0, 1.62, 0);
        sounds(mc);
        if (time < WALK) { // walking, seen low from ahead, swinging round the group
            double p = time / (double) WALK;
            Vec3 middle = spot.subtract(ahead.scale(12 * (1 - p))).add(0, 1.3, 0);
            aim(middle.add(ahead.scale(8 - 3 * p)).add(side.scale(5 - 4 * p)).add(0, 0.2 + 1.5 * (1 - p), 0), middle,
                    time == 1);
        } else if (time >= WALK + 24 && time < LOOK_UP) { // the others crowding round to look at the map
            aim(eye.add(ahead.scale(3.2 - 0.4 * (time - WALK - 24) / 21.0)).add(side.scale(1.4)).add(0, 0.25, 0),
                    mapHand().add(0, 0.35, 0), time == WALK + 24);
        } else if (time < DIVE) { // tight on the leader's face: the map, the sky, and back over the shoulder
            if (time == LOOK_UP) play(SoundEvents.WARDEN_HEARTBEAT, 0.7F);
            if (time == LOOK_BACK) play(SoundEvents.WARDEN_DIG, 0.5F);
            if (time >= LOOK_UP) ZombieBossAnimation.shake(0.15F + 0.5F * (time - LOOK_UP) / (DIVE - LOOK_UP));
            Vec3 look = Vec3.directionFromRotation(leader.getXRot() * 0.45F, leader.yHeadRot);
            double far = 1.25 - 0.25 * ease((time - WALK) / (float) (DIVE - WALK));
            aim(eye.add(look.scale(far)).add(0, -0.05, 0), eye, time == WALK || time == LOOK_UP);
        } else if (time < RISE) {
            dive(mc, eye);
        } else {
            rise(mc);
        }
        if (camera != null && mc.getCameraEntity() != camera) mc.setCameraEntity(camera);
    }

    // Footsteps on whatever is underfoot, then the map coming out and being unfolded
    private static void sounds(Minecraft mc) {
        if (time < WALK) {
            for (int i = 0; i < actors.size(); i++) {
                if ((time + i * 3) % 7 != 0) continue;
                RemotePlayer who = actors.get(i);
                var below = net.minecraft.core.BlockPos.containing(who.getX(), who.getY() - 0.2, who.getZ());
                var state = mc.level.getBlockState(below);
                if (state.isAir()) continue;
                float pitch = 0.85F + mc.level.random.nextFloat() * 0.3F;
                play(state.getSoundType(mc.level, below, who).getStepSound(), pitch, i == 0 ? 0.9F : 0.45F);
            }
        }
        if (time == WALK + 2) play(SoundEvents.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1, 1); // out it comes
        if (time == WALK + 10 || time == WALK + 22) play(SoundEvents.BOOK_PAGE_TURN, 0.9F, 1); // unfolding
        if (time == WALK + 34) play(SoundEvents.VILLAGER_WORK_CARTOGRAPHER, 1.1F, 0.8F); // tracing the route
    }

    // It bursts out behind them, arcs over with every segment showing, and goes in head first ahead
    private static void dive(Minecraft mc, Vec3 eye) {
        Vec3 start = floor(spot.subtract(ahead.scale(BEHIND))), end = floor(spot.add(ahead.scale(BEYOND)));
        if (time == DIVE) {
            summon(mc, start);
            if (worm != null) worm.showPath = Sandworm.path(start, end, HEIGHT);
            burst(mc, start, 400);
            play(SoundEvents.WARDEN_EMERGE, 0.6F);
            play(SoundEvents.GENERIC_EXPLODE.value(), 0.5F);
            ZombieBossAnimation.shake(3);
        }
        if (worm == null) return;
        WormPath path = worm.showPath;
        float total = path.length() + WormPath.BODY;
        float last = worm.show;
        worm.show = total * (time - DIVE) / (float) (RISE - DIVE);
        float[] head = path.at(worm.show);
        Vec3 tip = start.add(ahead.scale(head[0])).add(0, head[1], 0);
        if (time < DIVE + 24) { // past your face as it comes out of the ground
            aim(eye.add(ahead.scale(3)).add(side.scale(1.2)).add(0, 0.3, 0), tip, time == DIVE);
            ZombieBossAnimation.shake(1.2F);
        } else if (time < RISE - 26) { // from far off to the side, the whole of it against the sky
            double p = (time - DIVE - 24) / (double) (RISE - DIVE - 50);
            aim(spot.add(side.scale(150 - 20 * p)).add(ahead.scale(-10 + 24 * p)).add(0, 22, 0),
                    spot.add(ahead.scale(-10 + 24 * p)).add(0, 48, 0), time == DIVE + 24);
            if (time % 14 == 0) play(SoundEvents.RAVAGER_ROAR, 0.5F);
        } else { // close to where it goes in
            aim(end.add(side.scale(75)).subtract(ahead.scale(45)).add(0, 12, 0), end.add(0, 24, 0), time == RISE - 26);
        }
        if (last < path.length() && worm.show >= path.length()) {
            play(SoundEvents.GENERIC_EXPLODE.value(), 0.4F);
            ZombieBossAnimation.shake(3.5F);
        }
        if (worm.show >= path.length()) burst(mc, end, 40);
        if (head[1] > -2 && head[1] < 6) burst(mc, floor(new Vec3(tip.x, spot.y, tip.z)), 20);
    }

    // Its head comes back up in front of them and opens, huge, over the group
    private static void rise(Minecraft mc) {
        Vec3 end = floor(spot.add(ahead.scale(BEYOND)));
        if (time == RISE) {
            summon(mc, end);
            play(SoundEvents.WARDEN_EMERGE, 0.8F);
        }
        if (worm == null) return;
        worm.pose(Sandworm.RISE, time - RISE);
        double p = ease((time - RISE) / (float) (Sandworm.SCENE_END - RISE));
        aim(spot.add(ahead.scale(2 + 14 * p)).add(side.scale(10 - 4 * p)).add(0, 1.5 + 2 * p, 0),
                end.add(0, 18 + 34 * ease((time - RISE) / 22F), 0), time == RISE);
        if (time < RISE + 20) burst(mc, end, 40);
        if (time == RISE + 22) {
            play(SoundEvents.WARDEN_ROAR, 0.6F);
            play(SoundEvents.ENDER_DRAGON_GROWL, 0.5F);
        }
        if (time >= RISE + 22 && time < RISE + 50) ZombieBossAnimation.shake(2.2F);
    }

    private static void summon(Minecraft mc, Vec3 at) {
        discardWorm();
        worm = Sandworm.TYPE.get().create(mc.level);
        if (worm == null) return;
        worm.setId(-48002);
        worm.setPos(at.x, at.y, at.z);
        float yaw = time >= RISE ? facing + 180 : facing;
        worm.setYRot(yaw);
        worm.yRotO = worm.yBodyRot = worm.yBodyRotO = worm.yHeadRot = worm.yHeadRotO = yaw;
        if (time < RISE) worm.show = 0;
        mc.level.addEntity(worm);
    }

    private static void burst(Minecraft mc, Vec3 at, int count) {
        var random = mc.level.random;
        var sand = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.SAND.defaultBlockState());
        for (int i = 0; i < count; i++) {
            mc.level.addAlwaysVisibleParticle(sand, true, at.x + random.nextGaussian() * 3, at.y + random.nextDouble(),
                    at.z + random.nextGaussian() * 3, 0, 0.8, 0);
        }
    }

    private static void finish(Minecraft mc) {
        var player = mc.player;
        // turn the short way to face it, once
        float yaw = player.getYRot() + Mth.wrapDegrees(facing - player.getYRot());
        restore(mc);
        // the title card, once the HUD is back to show it
        mc.gui.setTimes(5, 45, 15);
        mc.gui.setSubtitle(Component.literal("Devourer of the dunes"));
        mc.gui.setTitle(Component.literal("\u00a76THE BLOOM WORM"));
        player.setYRot(yaw);
        player.setXRot(-10);
        player.yRotO = player.yBodyRot = player.yBodyRotO = player.yHeadRot = player.yHeadRotO = yaw;
        player.xRotO = -10;
    }

    private static void restore(Minecraft mc) {
        discardWorm();
        actors.forEach(Entity::discard);
        actors.clear();
        leader = null;
        camera = null;
        scene = null;
        mc.options.hideGui = oldHideGui;
        mc.options.setCameraType(oldView);
        if (mc.player != null) mc.setCameraEntity(mc.player);
    }

    private static void discardWorm() {
        if (worm != null) worm.discard();
        worm = null;
    }

    static boolean filming() {
        return scene != null;
    }

    static boolean playing(String name) {
        return theme != null && theme.getLocation().getPath().equals(name);
    }

    static void playTheme(Minecraft mc, Vec3 arena, String name) {
        ground = arena; // the theme stops when you stray far from here
        wormGone = 0;
        theme = new SimpleSoundInstance(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, name),
                SoundSource.RECORDS, 1.0F, 1.0F, SoundInstance.createUnseededRandom(),
                true, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        mc.getSoundManager().play(theme);
    }

    static void stopTheme() {
        if (theme != null) Minecraft.getInstance().getSoundManager().stop(theme);
        theme = null;
    }

    // Loops until the worm dies or despawns, you die or you get far away
    private static void musicTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (theme == null || mc.isPaused()) return;
        if (mc.player == null || mc.level == null || !mc.player.isAlive()
                || mc.player.distanceToSqr(ground) > 160 * 160) {
            stopTheme();
            return;
        }
        mc.getMusicManager().stopPlaying(); // keep vanilla music out of the way
        if (scene != null) return;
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

    // Glides the camera, or jumps straight there on a cut
    private static void aim(Vec3 from, Vec3 look, boolean cut) {
        Minecraft mc = Minecraft.getInstance();
        if (camera == null) {
            camera = new ArmorStand(EntityType.ARMOR_STAND, mc.level);
            cut = true;
        }
        double under = floor(from).y; // never inside a hill
        if (under > from.y) from = new Vec3(from.x, under + 0.5, from.z);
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

    private static Vec3 floor(Vec3 at) {
        return Sandworm.floor(Minecraft.getInstance().level, at);
    }

    private static float yawOf(Vec3 way) {
        return (float) Math.toDegrees(Math.atan2(-way.x, way.z));
    }

    private static void play(SoundEvent sound, float pitch, float volume) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
    }

    private static void play(SoundEvent sound, float pitch) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, 1));
    }

    private static float ease(float x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }
}
