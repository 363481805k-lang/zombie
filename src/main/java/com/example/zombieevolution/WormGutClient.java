package com.example.zombieevolution;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.common.NeoForge;

// Camera work for the swallow, the fall with the sword, and the burning
class WormGutClient {
    private static WormGut.Scene scene;
    private static int time;
    private static ArmorStand camera;
    private static RemotePlayer actor; // stands in for you: your own body is not drawn from outside
    private static CameraType oldView;
    private static Vec3 start, worm = Vec3.ZERO, stomach = Vec3.ZERO;
    private static boolean listening;

    static boolean filming() {
        return scene != null;
    }

    static void start(WormGut.Scene next) {
        if (!listening) {
            listening = true;
            NeoForge.EVENT_BUS.addListener(WormGutClient::tick);
            NeoForge.EVENT_BUS.addListener(WormGutClient::draw);
            NeoForge.EVENT_BUS.addListener((RenderGuiLayerEvent.Pre e) -> {
                if (scene != null) e.setCanceled(true);
            });
            NeoForge.EVENT_BUS.addListener((MovementInputUpdateEvent e) -> {
                if (scene == null) return;
                var input = e.getInput();
                input.forwardImpulse = input.leftImpulse = 0;
                input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
            });
        }
        stop();
        Minecraft mc = Minecraft.getInstance();
        if (next.length() <= 0 || mc.level == null || mc.player == null) return; // 0: just end it
        scene = next;
        time = 0;
        oldView = mc.options.getCameraType();
        start = mc.player.position();
        Entity found = mc.level.getEntity(next.worm());
        worm = found != null ? found.position() : start.add(0, 0, 12);
        actor = new RemotePlayer(mc.level, mc.player.getGameProfile());
        actor.setId(-48010);
        actor.setItemSlot(EquipmentSlot.MAINHAND, mc.player.getMainHandItem().copy());
        for (EquipmentSlot slot : new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            actor.setItemSlot(slot, mc.player.getItemBySlot(slot).copy());
        }
        actor.setPos(start.x, start.y, start.z);
        mc.level.addEntity(actor);
        direct(mc);
    }

    private static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (scene == null || mc.isPaused()) return;
        // The swallow holds on black until the fall arrives, and the fall lasts until you can move again,
        // so the HUD never flickers back while you are being taken inside
        boolean done = ++time > scene.length() && (scene.kind() == WormGut.BURNING
                || time > scene.length() + 100 // in case the next step never arrives
                || scene.kind() == WormGut.FALL && mc.player != null && !mc.player.isPassenger());
        if (mc.level == null || mc.player == null || !mc.player.isAlive() || done) {
            stop();
            return;
        }
        direct(mc);
    }

    // One tick of the scene: move the stand-in, then choose the shot
    private static void direct(Minecraft mc) {
        Vec3 you = mc.player.position();
        Entity found = mc.level.getEntity(scene.worm());
        if (found != null) worm = found.position();
        Vec3 mid = Vec3.atBottomCenterOf(scene.base());
        Vec3 away = start.subtract(worm).multiply(1, 0, 1);
        away = away.length() < 1 ? new Vec3(0, 0, 1) : away.normalize();
        Vec3 side = new Vec3(-away.z, 0, away.x);
        if (scene.kind() == WormGut.EATEN) {
            // lifted off your feet and into its mouth
            double p = smooth((time - 35) / 40.0);
            Vec3 at = start.lerp(worm.add(0, 14, 0), p * p).add(0, Math.sin(p * Math.PI) * 4, 0);
            body(at, away.scale(-1), p > 0);
            if (time < 30) { // close on your face as the ground starts to shake
                aim(start.subtract(away.scale(3.5 - time * 0.04)).add(side.scale(1.5)).add(0, 1.4, 0),
                        start.add(0, 1.6, 0), time == 0, time * 0.006);
            } else {
                aim(start.add(away.scale(9 - 2 * p)).add(side.scale(6)).add(0, 2 + 3 * p, 0),
                        at.lerp(worm.add(0, 10, 0), 0.35), time == 30, p * 0.25);
            }
        } else if (scene.kind() == WormGut.FALL) {
            stomach = mid;
            body(you, new Vec3(1, 0, 0), time < 75);
            Vec3 blade = new Vec3(mid.x + 2.35, Math.max(you.y + 1, mid.y + 11), mid.z);
            if (time < 40) { // looking down the throat after you
                aim(new Vec3(mid.x - 1.4, you.y + 3.5, mid.z), you.add(0, 0.5, 0), time == 0, 0.12);
            } else if (time < 75) { // the stab
                aim(new Vec3(mid.x - 0.4, you.y + 1.8, mid.z + 1.7), blade, time == 40, 0.2);
                if (time < 54) actor.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            } else if (time < 115) { // from the stomach floor, watching you slide down
                aim(mid.add(-1.5, 1.6, 1), you.add(0, 1, 0), time == 75, 0.05);
            } else if (time < 145) { // the sword, left behind in its flesh
                double p = smooth((time - 115) / 30.0);
                aim(new Vec3(mid.x - 0.5 + p, blade.y - 3.5 + p, mid.z + 0.8), blade, time == 115, 0);
            } else { // touching down
                aim(mid.add(-1.8, 2.5, -1), you.add(0, 1, 0), time == 145, 0);
            }
        } else if (scene.kind() == WormGut.CORE) { // the camera creeps round the core as it catches
            Vec3 core = Vec3.atBottomCenterOf(scene.base());
            Vec3 in = stomach.subtract(core).multiply(1, 0, 1);
            in = in.length() < 1 ? new Vec3(0, 0, 1) : in.normalize();
            Vec3 across = new Vec3(-in.z, 0, in.x);
            double p = smooth(time / (double) scene.length());
            body(core.add(in.scale(3)).add(across.scale(2.5)), in.scale(-1), false);
            aim(core.add(in.scale(5.8 - 1.5 * p)).add(across.scale(2.5 * (0.5 - p))).add(0, 1.8 + 3 * p, 0),
                    core.add(0, 4.3, 0), time == 0, time > 80 ? 0.15 : 0.03);
        } else { // the death of it, in six shots
            body(start, away.scale(-1), false);
            double face = Math.atan2(away.z, away.x);
            var random = mc.level.getRandom();
            for (int i = 0; i < 8; i++) { // ash falling over everything
                mc.level.addAlwaysVisibleParticle(net.minecraft.core.particles.ParticleTypes.WHITE_ASH, true,
                        worm.x + (random.nextDouble() - 0.5) * 50, worm.y + random.nextDouble() * 25,
                        worm.z + (random.nextDouble() - 0.5) * 50, 0, -0.05, 0);
            }
            if (time < 50) { // wide and low, creeping in as it catches
                double p = smooth(time / 50.0), far = 48 - 10 * p;
                aim(worm.add(Math.cos(face - 0.5) * far, 6, Math.sin(face - 0.5) * far),
                        worm.add(0, 9 + 2 * p, 0), time == 0, 0.04);
            } else if (time < 110) { // round it as it thrashes, all of it in view
                double turn = face + 0.6 + (time - 50) * 0.014;
                aim(worm.add(Math.cos(turn) * 36, 12 + (time - 50) * 0.1, Math.sin(turn) * 36),
                        worm.add(0, 10, 0), time == 50, 0.12);
            } else if (time < 170) { // far off: a pillar of fire over the sand
                double p = smooth((time - 110) / 60.0), far = 62 + 16 * p;
                aim(worm.add(Math.cos(face + 0.3) * far, 10 + 22 * p, Math.sin(face + 0.3) * far),
                        worm.add(0, 10, 0), time == 110, 0.06);
            } else if (time < 222) { // drifting in for the last of its life
                double p = smooth((time - 170) / 50.0), far = 52 - 16 * p;
                aim(worm.add(Math.cos(face) * far, 14, Math.sin(face) * far),
                        worm.add(0, 10 - p, 0), time == 170, 0.1 + 0.3 * p);
            } else if (time < 300) { // along the fallen body
                Vec3 near = away.scale(-1);
                double p = smooth((time - 222) / 78.0);
                Vec3 spot = worm.add(side.scale(28 - 50 * p));
                aim(spot.add(near.scale(34)).add(0, 14 + 4 * p, 0), spot.add(side.scale(-4)).add(0, 1, 0),
                        time == 222, time < 250 ? 0.35 * (250 - time) / 28.0 : 0);
            } else { // and up, to see the whole length of it
                double p = smooth((time - 300) / 60.0);
                aim(worm.add(away.scale(-(40 + 35 * p))).add(side.scale(-10 * p)).add(0, 22 + 40 * p, 0),
                        worm.add(0, 1, 0), time == 300, 0);
            }
        }
    }

    private static void body(Vec3 at, Vec3 facing, boolean flailing) {
        actor.setPos(at.x, at.y, at.z);
        float yaw = (float) Math.toDegrees(Math.atan2(-facing.x, facing.z));
        actor.setYRot(yaw);
        actor.yBodyRot = actor.yHeadRot = yaw;
        actor.walkAnimation.update(flailing ? 1.5F : 0, 0.6F);
    }

    private static void aim(Vec3 from, Vec3 look, boolean cut, double shake) {
        Minecraft mc = Minecraft.getInstance();
        if (camera == null) {
            camera = new ArmorStand(EntityType.ARMOR_STAND, mc.level);
            cut = true;
        }
        var random = mc.level.getRandom();
        from = from.add((random.nextDouble() - 0.5) * shake, (random.nextDouble() - 0.5) * shake,
                (random.nextDouble() - 0.5) * shake);
        Vec3 to = look.subtract(from);
        float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z)));
        double feet = from.y - camera.getEyeHeight();
        Vec3 old = camera.position();
        float oldYaw = camera.getYRot(), oldPitch = camera.getXRot();
        if (!cut) yaw = oldYaw + Mth.wrapDegrees(yaw - oldYaw);
        camera.setPos(from.x, feet, from.z);
        camera.setYRot(yaw);
        camera.setXRot(pitch);
        camera.setYHeadRot(yaw);
        camera.xo = camera.xOld = cut ? from.x : old.x;
        camera.yo = camera.yOld = cut ? feet : old.y;
        camera.zo = camera.zOld = cut ? from.z : old.z;
        camera.yRotO = camera.yHeadRotO = cut ? yaw : oldYaw;
        camera.xRotO = cut ? pitch : oldPitch;
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        if (mc.getCameraEntity() != camera) mc.setCameraEntity(camera);
    }

    // Black bars, a fade at each end, and a title
    private static void draw(RenderGuiEvent.Post event) {
        if (scene == null) return;
        var g = event.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        float now = time + event.getPartialTick().getGameTimeDeltaPartialTick(false);
        int end = scene.length();
        int bar = (int) (h * 0.12 * Math.min(smooth(now / 10), smooth((end - now) / 8)));
        g.fill(0, 0, w, bar, 0xFF000000);
        g.fill(0, h - bar, w, h, 0xFF000000);
        double dark = scene.kind() == WormGut.EATEN ? smooth((now - end + 8) / 8)
                : Math.max(1 - smooth(now / 8), scene.kind() == WormGut.BURNING ? smooth((now - end + 10) / 10) : 0);
        if (dark > 0) g.fill(0, 0, w, h, (int) (255 * Math.min(1, dark)) << 24);
        if (scene.kind() == WormGut.BURNING && now >= 216 && now < 236) { // the white flash as it goes
            double white = Math.min(smooth((now - 216) / 3), smooth((236 - now) / 14));
            g.fill(0, 0, w, h, (int) (255 * white) << 24 | 0xFFFFFF);
        }
        String title = scene.kind() == WormGut.EATEN ? (now > 60 ? "\u00a74SWALLOWED" : null)
                : scene.kind() == WormGut.FALL ? (now > 145 ? "\u00a76FIND THE CORE" : null)
                : scene.kind() == WormGut.BURNING && now > 300 ? "\u00a76THE BLOOM WORM FALLS" : null;
        if (title != null) {
            g.pose().pushPose();
            g.pose().translate(w / 2F, h * 0.72F, 0);
            g.pose().scale(2, 2, 1);
            g.drawCenteredString(Minecraft.getInstance().font, title, 0, 0, 0xFFFFFFFF);
            g.pose().popPose();
        }
    }

    private static double smooth(double x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }

    private static void stop() {
        Minecraft mc = Minecraft.getInstance();
        if (actor != null) actor.discard();
        actor = null;
        if (camera != null && mc.player != null) {
            mc.setCameraEntity(mc.player);
            mc.options.setCameraType(oldView);
        }
        camera = null;
        scene = null;
    }
}
