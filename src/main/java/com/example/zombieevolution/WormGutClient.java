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
    private static Vec3 start, worm = Vec3.ZERO;
    private static boolean listening;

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
        if (mc.level == null || mc.player == null || !mc.player.isAlive() || ++time > scene.length()) {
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
            double p = smooth((time - 8) / 20.0);
            Vec3 at = start.lerp(worm.add(0, 14, 0), p * p).add(0, Math.sin(p * Math.PI) * 4, 0);
            body(at, away.scale(-1), p > 0);
            aim(start.add(away.scale(9 - 2 * p)).add(side.scale(6)).add(0, 2 + 3 * p, 0),
                    at.lerp(worm.add(0, 10, 0), 0.35), time == 0, p * 0.25);
        } else if (scene.kind() == WormGut.FALL) {
            body(you, new Vec3(1, 0, 0), time < 40);
            Vec3 blade = new Vec3(mid.x + 2.35, Math.max(you.y + 1, mid.y + 8), mid.z);
            if (time < 20) { // looking down the throat after you
                aim(new Vec3(mid.x - 1.4, you.y + 3.5, mid.z), you.add(0, 0.5, 0), time == 0, 0.12);
            } else if (time < 40) { // the stab
                aim(new Vec3(mid.x - 0.4, you.y + 1.8, mid.z + 1.7), blade, time == 20, 0.2);
                if (time < 27) actor.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            } else if (time < 62) { // from the stomach floor, watching you slide down
                aim(mid.add(-1.5, 1.6, 1), you.add(0, 1, 0), time == 40, 0.05);
            } else if (time < 76) { // the sword, left behind in its flesh
                double p = smooth((time - 62) / 14.0);
                aim(new Vec3(mid.x - 0.5 + p, blade.y - 3.5 + p, mid.z + 0.8), blade, time == 62, 0);
            } else { // touching down
                aim(mid.add(-1.8, 2.5, -1), you.add(0, 1, 0), time == 76, 0);
            }
        } else { // it burns, and the camera circles while it goes down
            body(start, away.scale(-1), false);
            double turn = Math.atan2(away.z, away.x) + time * 0.018;
            double far = 22 + time * 0.12;
            aim(worm.add(Math.cos(turn) * far, 9 + time * 0.08, Math.sin(turn) * far),
                    worm.add(0, 8, 0), time == 0, time < 70 ? 0.15 : 0);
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
        String title = scene.kind() == WormGut.EATEN ? (now > 16 ? "\u00a74SWALLOWED" : null)
                : scene.kind() == WormGut.FALL ? (now > 76 ? "\u00a76FIND THE CORE" : null)
                : now > 60 ? "\u00a76THE BLOOM WORM BURNS" : null;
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
