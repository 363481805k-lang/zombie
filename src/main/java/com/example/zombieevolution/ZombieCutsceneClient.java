package com.example.zombieevolution;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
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

    static boolean filming() {
        return scene != null || arena != null;
    }

    private static int title; // ticks left of the name card

    private static double smooth(double x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }

    // Black bars, dips to black on the big cuts, and his name as he roars
    private static void frame(net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
        var g = event.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        if (filming()) {
            double in = scene != null
                    ? Math.min(smooth((time + partial) / 12), smooth((ZombieCutscene.END - time - partial) / 10))
                    : Math.min(smooth((arenaTime + partial) / 15),
                            smooth((ZombieBoss.INTRO_END - arenaTime - partial) / 10));
            int bar = (int) (h * 0.12 * in);
            g.fill(0, 0, w, bar, 0xFF000000);
            g.fill(0, h - bar, w, h, 0xFF000000);
        }
        if (scene != null) {
            float now = time + partial;
            double dark = 1 - smooth(now / 15);
            for (int cut : new int[] {ZombieCutscene.OVERVIEW, ZombieCutscene.WIDE, ZombieCutscene.DIG}) {
                dark = Math.max(dark, 1 - Math.abs(now - cut) / 5);
            }
            if (dark > 0) g.fill(0, 0, w, h, (int) (255 * Math.min(1, dark)) << 24);
        }
        if (title > 0) {
            float left = title - partial;
            int alpha = (int) (255 * Math.min(smooth((60 - left) / 8), smooth(left / 12)));
            if (alpha < 8) return;
            var font = Minecraft.getInstance().font;
            g.pose().pushPose();
            g.pose().translate(w / 2F, h * 0.68F, 0);
            g.pose().scale(3, 3, 1);
            g.drawCenteredString(font, "THE OVERGROWTH", 0, 0, alpha << 24 | 0xC8E070);
            g.pose().popPose();
            g.drawCenteredString(font, "It has been waiting", w / 2, (int) (h * 0.68F) + 32, alpha << 24 | 0xE0E0E0);
        }
    }

    // A longer lens for the close shots
    private static void lens(net.neoforged.neoforge.client.event.ViewportEvent.ComputeFov event) {
        if (scene == null) return;
        float now = time + (float) event.getPartialTick();
        double zoom = 1;
        if (now >= ZombieCutscene.OVERVIEW && now < ZombieCutscene.WIDE) zoom = 0.8;
        else if (now >= ZombieCutscene.DIG && now < ZombieCutscene.DIG + 34) zoom = 0.72;
        else if (now >= ZombieCutscene.RISEN - 4) {
            zoom = 0.9 - 0.3 * smooth((now - ZombieCutscene.RISEN + 4) / 10)
                    + 0.4 * smooth((now - ZombieCutscene.RISEN - 6) / 5);
        }
        event.setFOV(event.getFOV() * zoom);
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
            title = 60;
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
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::frame);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::lens);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            if (title > 0 && !Minecraft.getInstance().isPaused()) title--;
        });
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::musicTick);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::tick);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::input);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::arrivalTick);
        NeoForge.EVENT_BUS.addListener(ZombieCutsceneClient::arrivalInput);
        NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) -> arena = null);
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
        title = 0;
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

        Vec3 middle = Vec3.atBottomCenterOf(scene.center());
        boolean walking = time < ZombieCutscene.OVERVIEW - 5;
        if (time < ZombieCutscene.OVERVIEW) {
            player.setYRot(90);
            player.setXRot(0);
            player.setYHeadRot(90);
        }
        // The game ignores movement keys while we look through another camera, so walk and report it ourselves
        player.xxa = 0;
        player.zza = walking ? 0.6F : 0;
        player.setJumping(false);
        if (mc.getCameraEntity() != player && time <= ZombieCutscene.OVERVIEW + 5) {
            player.connection.send(new ServerboundMovePlayerPacket.PosRot(player.getX(), player.getY(), player.getZ(),
                    player.getYRot(), player.getXRot(), player.onGround()));
        }

        if (time < ZombieCutscene.OVERVIEW) {
            walkIn(mc, middle);
        } else if (time < ZombieCutscene.WIDE) {
            closeUp(mc);
        } else if (time < ZombieCutscene.DIG) { // high outside view, drifting slowly
            float t = (time - ZombieCutscene.WIDE) / (float) (ZombieCutscene.DIG - ZombieCutscene.WIDE);
            aim(middle.add(28 - 5 * t, 34, 20), middle.add(0, 1, 0), time == ZombieCutscene.WIDE);
        } else {
            Vec3 spot = middle.add(-ZombieCutscene.BACK, 0, 0); // where the Titan comes up
            Entity titan = mc.level.getEntity(scene.bossId());
            int hands = ZombieCutscene.DIG + 34, face = ZombieCutscene.RISEN - 4;
            if (time < hands) { // down in the dirt as the first claw punches out
                double t = (time - ZombieCutscene.DIG) / 34.0;
                aim(spot.add(7 - t * 1.5, 0.7, 3.5 - t), spot.add(0, 1.6 + t, 0), time == ZombieCutscene.DIG);
            } else if (time < face) { // circle him and tilt up as he climbs
                float t = (float) smooth((time - hands) / (float) (face - hands));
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

    // Three tracking shots: boots on the stone, over the shoulders into the arena, then head on
    private static void walkIn(Minecraft mc, Vec3 middle) {
        var party = players(mc);
        double lead = party.stream().mapToDouble(Entity::getX).min().orElse(mc.player.getX()); // they walk toward -x
        double rear = party.stream().mapToDouble(Entity::getX).max().orElse(mc.player.getX());
        double y = middle.y, z = middle.z; // the middle of the tunnel, so the camera stays out of the walls
        int behind = 24, front = 52;
        if (time < behind) {
            aim(new Vec3(lead - 3, y + 0.4, z + 1.8), new Vec3(lead + 0.3, y + 0.8, z), time == 1);
        } else if (time < front) { // rising to show what they are walking into
            double t = smooth((time - behind) / (double) (front - behind));
            aim(new Vec3(rear + 3.5, y + 1.8 + 1.4 * t, z), new Vec3(lead - 12, y + 1.5, z), time == behind);
        } else { // backing away in front of them
            double t = (time - front) / (double) (ZombieCutscene.OVERVIEW - front);
            aim(new Vec3(lead - 3 - 2.5 * t, y + 1.2 + t, z + 1.2), new Vec3(lead + 0.5, y + 1.3, z), time == front);
        }
    }

    private static java.util.List<Entity> players(Minecraft mc) {
        java.util.List<Entity> found = scene.players().stream()
                .map(id -> mc.level.getEntity(id)).filter(java.util.Objects::nonNull).toList();
        return found.isEmpty() ? java.util.List.of(mc.player) : found;
    }

    // A shot from the front of each player. Big groups share, so there are at most five shots
    private static void closeUp(Minecraft mc) {
        var players = players(mc);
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

    // ---- The arena's arrival ----

    private static Vec3 arena; // its middle, while that cutscene plays
    private static int arenaTime;
    private static boolean guiBefore;
    private static net.minecraft.client.CameraType viewBefore;

    static boolean arriving() {
        return arena != null;
    }

    static void arrival(Vec3 middle) {
        Minecraft mc = Minecraft.getInstance();
        if (arena == null) {
            guiBefore = mc.options.hideGui;
            viewBefore = mc.options.getCameraType();
        }
        arena = middle;
        arenaTime = 0;
        mc.setScreen(null);
    }

    private static void endArrival(Minecraft mc) {
        arena = null;
        resetCamera();
        mc.options.hideGui = guiBefore;
        mc.options.setCameraType(viewBefore);
        if (mc.player != null) mc.setCameraEntity(mc.player);
    }

    private static void arrivalTick(net.neoforged.neoforge.client.event.ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (arena == null || mc.isPaused()) return;
        if (mc.player == null || mc.level == null || !mc.player.isAlive()) {
            endArrival(mc);
            return;
        }
        int t = ++arenaTime;
        if (t >= ZombieBoss.INTRO_END) {
            endArrival(mc);
            mc.gui.setTimes(10, 70, 30);
            mc.gui.setSubtitle(net.minecraft.network.chat.Component.literal("Something stirs beneath it..."));
            mc.gui.setTitle(net.minecraft.network.chat.Component.literal("\u00a72The OverGrowth's Arena"));
            return;
        }
        mc.options.hideGui = true;
        mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);

        // stand still, but keep telling the server where we are so a fall or jump finishes properly
        var player = mc.player;
        player.xxa = 0;
        player.zza = 0;
        player.setJumping(false);
        if (mc.getCameraEntity() != player) {
            player.connection.send(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.PosRot(
                    player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), player.onGround()));
        }

        Vec3 from, look = arena.add(0, 3, 0);
        boolean cut = false;
        if (t < ZombieBoss.INTRO_RISE) { // the quiet ground, creeping closer
            from = arena.add(60 - t * 0.2, 26, 32 - t * 0.1);
            cut = t == 1;
        } else if (t < ZombieBoss.INTRO_BUILT) { // circling as it heaves up
            double p = (t - ZombieBoss.INTRO_RISE) / (double) (ZombieBoss.INTRO_BUILT - ZombieBoss.INTRO_RISE);
            double a = 0.5 + p * 3.6, far = 62 - 12 * p;
            from = arena.add(Math.cos(a) * far, 22 + 14 * p, Math.sin(a) * far);
            cut = t == ZombieBoss.INTRO_RISE;
        } else if (t < 215) { // in through the tunnel and across the floor
            double p = (t - ZombieBoss.INTRO_BUILT) / (double) (215 - ZombieBoss.INTRO_BUILT);
            from = arena.add(35 - 27 * p, 2.5 + 2 * p, 0);
            look = arena.add(-20, 4 + 6 * p, 0);
            cut = t == ZombieBoss.INTRO_BUILT;
        } else { // and up, to see all of it
            double p = (t - 215) / (double) (ZombieBoss.INTRO_END - 215), smooth = p * p * (3 - 2 * p);
            from = arena.add(8 + 30 * smooth, 4.5 + 45 * smooth, 30 * smooth);
            look = arena.add(-20 + 20 * smooth, 10 - 8 * smooth, 0);
        }
        var camera = aim(from, look, cut);
        if (mc.getCameraEntity() != camera) mc.setCameraEntity(camera);

        // rumbling, and dirt thrown up along the edge of whatever is rising
        var dirt = new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,
                net.minecraft.world.level.block.Blocks.ROOTED_DIRT.defaultBlockState());
        if (t < ZombieBoss.INTRO_BUILT) ZombieBossAnimation.shake(t < ZombieBoss.INTRO_RISE ? 0.4F : 0.9F);
        if (t == 1) sound(mc, from, net.minecraft.sounds.SoundEvents.WARDEN_EMERGE, 0.5F);
        if (t % 12 == 0 && t < ZombieBoss.INTRO_BUILT) {
            sound(mc, from, net.minecraft.sounds.SoundEvents.WARDEN_DIG, 0.5F);
            sound(mc, from, net.minecraft.sounds.SoundEvents.WARDEN_HEARTBEAT, 0.7F);
        }
        if (t == ZombieBoss.INTRO_BUILT) {
            sound(mc, from, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value(), 0.5F);
            ZombieBossAnimation.shake(3.0F);
        }
        if (t == 220) sound(mc, from, net.minecraft.sounds.SoundEvents.WARDEN_ROAR, 0.5F);
        if (t > ZombieBoss.INTRO_RISE && t <= ZombieBoss.INTRO_BUILT) {
            double r = 37.0 * (t - ZombieBoss.INTRO_RISE) / (ZombieBoss.INTRO_BUILT - ZombieBoss.INTRO_RISE);
            for (int i = 0; i < ZombieGraphics.pick(30, 70, 120); i++) {
                double a = mc.level.random.nextDouble() * Math.PI * 2;
                mc.level.addAlwaysVisibleParticle(dirt, true, arena.x + Math.cos(a) * r, arena.y + 0.3,
                        arena.z + Math.sin(a) * r, 0, 0.6, 0);
            }
        }
    }

    // Played next to the camera so it is heard however far away the player stands
    private static void sound(Minecraft mc, Vec3 at, net.minecraft.sounds.SoundEvent sound, float pitch) {
        mc.level.playLocalSound(at.x, at.y, at.z, sound, net.minecraft.sounds.SoundSource.HOSTILE, 2.0F, pitch, false);
    }

    private static void arrivalInput(net.neoforged.neoforge.client.event.MovementInputUpdateEvent event) {
        if (arena == null) return;
        var input = event.getInput();
        input.forwardImpulse = input.leftImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
    }

    // Giant vines burst up around the outside, reach over the arena, then draw back
    static void arrivalVines(com.mojang.blaze3d.vertex.PoseStack pose,
            com.mojang.blaze3d.vertex.VertexConsumer out, Minecraft mc, float partial) {
        if (arena == null) return;
        float t = arenaTime + partial;
        for (int i = 0; i < 14; i++) {
            float up = net.minecraft.util.Mth.clamp((t - ZombieBoss.INTRO_RISE - i * 5) / 30, 0, 1);
            float down = net.minecraft.util.Mth.clamp((t - 215) / 40, 0, 1);
            float grown = up * (1 - down);
            if (grown <= 0) continue;
            double a = i * Math.PI * 2 / 14 + 0.2, height = (i % 2 == 0 ? 30 : 22) * grown;
            Vec3 root = arena.add(Math.cos(a) * 39, -0.5, Math.sin(a) * 39);
            Vec3 tip = root.add(-Math.cos(a) * 11 * grown, height, -Math.sin(a) * 11 * grown);
            ZombieVineRenderer.rope(pose, out, mc, root, tip, 1, 3, 0.35, t * 0.6F + i * 5, 7.0F);
        }
    }
}
