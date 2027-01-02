package com.example.zombieevolution;

import com.mojang.math.Axis;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;

// The half health finale: the worm sinking away, and later swallowing its pile and the sand under it
class WormFinaleClient {
    private static final float REACH = 40; // how much of the neck stands up along its path
    private static Sandworm.Finale scene;
    private static Sandworm worm;
    private static ArmorStand camera;
    private static CameraType oldView;
    private static int time;
    private static Vec3 spot, mouth, view;
    private static boolean listening;
    private static final int STEP = 20, DROP = 40, LAST = 240; // the swallow: you fall from DROP to LAST
    private static final int NEEDED = 25;
    private static int presses;
    private static final int WALK = 210, DRAW = 270; // setting off for the treasure, drawing the pickaxe
    private static net.minecraft.client.player.RemotePlayer actor;
    private static final int TYPE = 10, BREAK = 130, EAT_END = 270; // the music is cut from TYPE to BREAK, over the swallow
    private static SoundInstance music;
    private static boolean walking; // the walking track is on
    private static Vec3 walkingTo;

    static void start(Sandworm.Finale next) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (!listening) {
            listening = true;
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.InputEvent.Key e) -> {
                Minecraft now = Minecraft.getInstance();
                if (scene == null || !scene.eat() || now.screen != null || e.getAction() != 1 // 1: a fresh press
                        || !now.options.keyJump.matches(e.getKey(), e.getScanCode())
                        || time < DROP || time >= LAST || presses >= NEEDED) return;
                if (++presses == NEEDED) {
                    net.neoforged.neoforge.network.PacketDistributor.sendToServer(new Sandworm.Mash());
                    play(SoundEvents.PLAYER_LEVELUP, 1);
                }
            });
            NeoForge.EVENT_BUS.addListener(WormFinaleClient::tick);
            NeoForge.EVENT_BUS.addListener(WormFinaleClient::render);
            NeoForge.EVENT_BUS.addListener(WormFinaleClient::bars);
            // the stand-in plays you, so real bodies are not drawn
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderPlayerEvent.Pre e) -> {
                if (scene != null && e.getEntity().getId() > 0) e.setCanceled(true);
            });
            // no HUD and no walking about while the cutscene runs
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Pre e) -> {
                if (cinema()) e.setCanceled(true);
            });
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.MovementInputUpdateEvent e) -> {
                if (!cinema()) return;
                var input = e.getInput();
                input.forwardImpulse = input.leftImpulse = 0;
                input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
            });
        }
        if (!next.eat() && next.at().contains(2L)) { // escaped: back to the fight and its theme
            if (SandwormIntro.playing("devour_walk")) return;
            stop();
            silence();
            SandwormIntro.playTheme(mc, Vec3.atBottomCenterOf(next.spot()), "devour_walk");
            return;
        }
        if (!next.eat() && !next.at().isEmpty()) { // the player is heading for the pile
            walkingTo = Vec3.atBottomCenterOf(next.spot());
            // the cutscene's song carries on if it is still going
            if (music == null || !Minecraft.getInstance().getSoundManager().isActive(music)) music("devour_walk");
            walking = true;
            return;
        }
        stop();
        SandwormIntro.stopTheme();
        if (!next.eat()) music("devour_intro"); // the swallow keeps the song going until the words start
        scene = next;
        oldView = mc.options.getCameraType();
        time = 0;
        presses = 0;
        spot = Vec3.atBottomCenterOf(next.spot());
        mouth = spot.add(0, -23, 0); // down at the bottom of the pit
        Vec3 away = mc.player.position().subtract(spot).multiply(1, 0, 1);
        view = away.length() < 1 ? new Vec3(0, 0, 1) : away.normalize();
        if (next.eat()) summonActor(mc, 5.5);
        worm = Sandworm.TYPE.get().create(mc.level);
        if (worm == null) return;
        worm.setId(-48003);
        worm.noCulling = true;
        worm.showPath = new WormPath(1, 200, 0); // all but straight up
        worm.show = REACH;
        place(next.eat() ? -80 : 0);
        mc.level.addEntity(worm);
        if (next.eat()) {
            play(SoundEvents.WARDEN_EMERGE, 0.6F);
        } else {
            play(SoundEvents.WARDEN_ROAR, 0.5F);
        }
    }

    // sunk 0: the head stands well clear of the ground
    private static void place(double sunk) {
        double y = spot.y + sunk;
        worm.xOld = worm.xo = spot.x;
        worm.zOld = worm.zo = spot.z;
        worm.yOld = worm.yo = worm.getY();
        worm.setPos(spot.x, y, spot.z);
    }

    private static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isPaused()) return;
        if (walking && (mc.player == null || !mc.player.isAlive()
                || mc.player.position().distanceToSqr(walkingTo) > 64 * 64)) silence();
        if (music != null && mc.getSoundManager().isActive(music)) mc.getMusicManager().stopPlaying();
        if (scene == null) return;
        if (mc.level == null || mc.player == null || !mc.player.isAlive()) {
            stop();
            return;
        }
        time++;
        if (!scene.eat()) { // the cutscene
            if (time >= Sandworm.SINK_END + 40) { // normally the swallow takes over before this
                stop();
                return;
            }
            cutscene(mc);
        } else {
            if (time >= EAT_END) {
                stop();
                return;
            }
            // up until the mouth (7.5 above the head point) is just under the hole, then back down
            double open = mouth.y - spot.y - worm.showPath.at(REACH)[1] - 1.1 * SandwormRenderer.SIZE;
            double gone = Mth.clamp((20 - time) / 20.0, 0, 1) + Mth.clamp((time - 250) / 20.0, 0, 1);
            if (worm != null) place(open - 60 * gone);
            if (time % 6 == 0 && time < 100) {
                play(SoundEvents.SAND_BREAK, 0.5F);
                ZombieBossAnimation.shake(1);
            }
            if (time == 40) play(SoundEvents.GENERIC_EAT, 0.5F);
            if (time >= TYPE) warning(mc);
            // one unbroken shot: you with the pick held out, and the ground opening at your feet
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            Vec3 side = new Vec3(-view.z, 0, view.x);
            double p = smooth(time / (double) EAT_END);
            if (time < DROP || actor == null) {
                aim(spot.add(view.scale(7 + 4 * p)).add(side.scale(10 - 2 * p)).add(0, 5 + 7 * p, 0),
                        spot.add(view.scale(2)).add(0, -1, 0), time == 1);
            } else { // over the edge, watching you go down
                aim(spot.add(view.scale(9)).add(side.scale(3)).add(0, 12, 0), actor.position(), false);
            }
        }
    }

    private static boolean cinema() {
        return scene != null;
    }

    // The music cuts out over the swallow, then the drop
    private static void warning(Minecraft mc) {
        if (time == TYPE) silence();
        if (time == BREAK) {
            music("devour_drop");
            walking = true;
            walkingTo = spot;
            ZombieBossAnimation.shake(3);
        }
    }

    // Five shots: its face, a circle round it, the dive, the empty sand, the treasure
    private static void cutscene(Minecraft mc) {
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        Vec3 side = new Vec3(-view.z, 0, view.x);
        if (worm != null && !worm.isRemoved()) {
            float yaw = (float) Math.toDegrees(Math.atan2(-view.x, view.z)) + Mth.sin(time * 0.06F) * 25;
            worm.yRotO = worm.getYRot(); // it sways as it looks for you
            worm.setYRot(yaw);
            place(-95 * smooth((time - 95) / 55.0));
            if (time >= 150) worm.discard();
        }
        if (time < 45) { // low and close, creeping in on the open mouth
            double p = smooth(time / 45.0);
            aim(spot.add(view.scale(48 - 16 * p)).add(side.scale(8)).add(0, 6, 0),
                    spot.add(0, 38 + 8 * p, 0), time == 1);
            if (time == 8) {
                play(SoundEvents.WARDEN_ROAR, 0.5F);
                play(SoundEvents.ENDER_DRAGON_GROWL, 0.5F);
            }
            if (time > 8 && time < 40) ZombieBossAnimation.shake(2);
        } else if (time < 95) { // sweeping round it while the sand storms
            double p = smooth((time - 45) / 50.0), turn = -1.2 + 2.4 * p;
            Vec3 out = view.scale(Math.cos(turn)).add(side.scale(Math.sin(turn)));
            aim(spot.add(out.scale(75 - 15 * p)).add(0, 14 + 30 * p, 0), spot.add(0, 30, 0), time == 45);
            ring(mc, 14 + (time % 20), 40);
            if (time % 12 == 0) play(SoundEvents.WARDEN_HEARTBEAT, 0.6F);
        } else if (time < 150) { // from the ground, following it down
            double p = smooth((time - 95) / 55.0);
            aim(spot.add(view.scale(38 - 8 * p)).add(side.scale(-14)).add(0, 3, 0),
                    spot.add(0, Math.max(1, 40 - 45 * p), 0), time == 95);
            ring(mc, 10 + (time - 95) * 0.6, 70);
            ZombieBossAnimation.shake(1 + (float) p * 2);
            if (time == 96) play(SoundEvents.WARDEN_DIG, 0.5F);
            if (time % 8 == 0) play(SoundEvents.SAND_BREAK, 0.5F);
            if (time == 140) {
                play(SoundEvents.GENERIC_EXPLODE.value(), 0.4F);
                ZombieBossAnimation.shake(4);
                ring(mc, 12, 400);
            }
        } else if (time < Sandworm.PILE_AT) { // silence, high above the scar it left
            double p = smooth((time - 150) / 20.0);
            aim(spot.add(view.scale(8)).add(0, 45 - 12 * p, 0), spot, time == 150);
            if (time == 156) play(SoundEvents.WARDEN_HEARTBEAT, 0.5F);
        } else if (time < WALK) { // the treasure, circling then drawing back
            double p = smooth((time - Sandworm.PILE_AT) / 70.0), turn = -0.9 + 1.5 * p;
            Vec3 out = view.scale(Math.cos(turn)).add(side.scale(Math.sin(turn)));
            aim(spot.add(out.scale(6 + 9 * p)).add(0, 3 + 5 * p, 0), spot.add(0, 1, 0), time == Sandworm.PILE_AT);
            if (time == Sandworm.PILE_AT) {
                play(SoundEvents.AMETHYST_BLOCK_CHIME, 0.6F);
                play(SoundEvents.BEACON_ACTIVATE, 0.7F);
            }
            var random = mc.level.random;
            for (int i = 0; i < (time == Sandworm.PILE_AT ? 150 : 3); i++) {
                mc.level.addAlwaysVisibleParticle(net.minecraft.core.particles.ParticleTypes.END_ROD, true,
                        spot.x + random.nextGaussian(), spot.y + 1 + random.nextDouble(), spot.z + random.nextGaussian(),
                        random.nextGaussian() * 0.04, 0.05, random.nextGaussian() * 0.04);
            }
        } else { // you walk up to it and draw your pickaxe
            if (time == WALK) {
                music("devour_walk");
                summonActor(mc, 14);
            }
            Vec3 side2 = new Vec3(-view.z, 0, view.x);
            double p = smooth((time - WALK) / (double) (DRAW - WALK));
            if (time < DRAW) { // behind the shoulder
                double far = 14 - 8.5 * p;
                aim(spot.add(view.scale(far + 4)).add(side2.scale(2)).add(0, 3, 0), spot.add(0, 1, 0), time == WALK);
            } else { // close on the hand and the pick
                aim(spot.add(view.scale(3)).add(side2.scale(3)).add(0, 2, 0), spot.add(view.scale(5.5)).add(0, 1.2, 0),
                        time == DRAW);
                if (time == DRAW) play(SoundEvents.ARMOR_EQUIP_DIAMOND.value(), 1);
            }
        }
    }

    // A copy of you to act the part: walks in from "from" blocks out to the edge of the treasure
    private static void summonActor(Minecraft mc, double from) {
        var real = mc.player;
        float facing = (float) Math.toDegrees(Math.atan2(view.x, -view.z));
        actor = new net.minecraft.client.player.RemotePlayer(mc.level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), real.getGameProfile().getName())) {
            @Override
            public net.minecraft.client.resources.PlayerSkin getSkin() {
                return real.getSkin();
            }

            @Override
            public boolean isModelPartShown(net.minecraft.world.entity.player.PlayerModelPart part) {
                return real.isModelPartShown(part);
            }

            @Override
            public void tick() {
                tickCount++;
                if (scene != null && scene.eat()) {
                    fall(this);
                    return;
                }
                boolean acting = scene != null;
                double p = acting ? Mth.clamp((time - WALK) / (double) (DRAW - WALK), 0, 1) : 1;
                Vec3 at = Sandworm.floor(level(), spot.add(view.scale(from + (5.5 - from) * p)));
                setPos(at.x, at.y, at.z);
                walkAnimation.update(p < 1 ? 0.8F : 0, 0.4F);
                if (acting && time >= DRAW) {
                    setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                            new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_PICKAXE));
                }
                // lifts the pick ready to swing, and holds it there
                swingingArm = net.minecraft.world.InteractionHand.MAIN_HAND;
                oAttackAnim = attackAnim;
                attackAnim = !acting ? 0.16F : 0.16F * Mth.clamp((time - DRAW - 6) / 8F, 0, 1);
                setXRot(20);
            }
        };
        actor.setId(-48010);
        if (from <= 5.5) { // already there, pick raised
            actor.swingingArm = net.minecraft.world.InteractionHand.MAIN_HAND;
            actor.attackAnim = actor.oAttackAnim = 0.16F;
            actor.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                    new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_PICKAXE));
        }
        actor.setPos(spot.x + view.x * from, spot.y, spot.z + view.z * from);
        actor.setYRot(facing);
        actor.yRotO = actor.yBodyRot = actor.yBodyRotO = actor.yHeadRot = actor.yHeadRotO = facing;
        mc.level.addEntity(actor);
    }

    // Steps up to the pile with the pick raised, then the sand goes and you drop into the mouth
    private static void fall(net.minecraft.client.player.RemotePlayer body) {
        Vec3 edge = spot.add(view.scale(3.5));
        if (time < DROP) {
            double p = smooth(time / (double) STEP);
            Vec3 at = spot.add(view.scale(5.5 - 2 * p));
            body.setPos(at.x, spot.y, at.z);
            body.walkAnimation.update(time < STEP ? 0.6F : 0, 0.4F);
            body.setXRot(35);
            return;
        }
        // sinking slowly while you fight it: every press drags you up a little
        double q = Mth.clamp((time - DROP) / (double) (LAST - DROP), 0, 1);
        Vec3 at = edge.lerp(mouth.add(0, 6, 0), q).add(0, presses * 0.25, 0);
        if (time >= LAST) { // out you climb, or down you go
            double end = smooth((time - LAST) / 20.0);
            Vec3 to = presses >= NEEDED ? spot.add(view.scale(19)) : mouth;
            at = at.lerp(to, end);
            if (end >= 1 && presses < NEEDED) body.discard();
        }
        body.setPos(at.x, at.y, at.z);
        body.walkAnimation.update(1.5F, 1); // arms and legs flailing
        body.oAttackAnim = body.attackAnim;
        body.attackAnim = (time % 8) / 8F;
        float turn = body.getYRot() + 14; // tumbling round
        body.setYRot(turn);
        body.yBodyRot = body.yHeadRot = turn;
        body.setXRot(-40);
        if (time == DROP) play(SoundEvents.PLAYER_HURT, 0.8F);
    }

    private static double smooth(double x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }

    // A wave of thrown sand this far out from the worm
    private static void ring(Minecraft mc, double radius, int count) {
        var sand = new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK,
                net.minecraft.world.level.block.Blocks.SAND.defaultBlockState());
        for (int i = 0; i < count; i++) {
            double angle = mc.level.random.nextDouble() * Math.PI * 2;
            mc.level.addAlwaysVisibleParticle(sand, true, spot.x + Math.cos(angle) * radius,
                    spot.y + 0.5, spot.z + Math.sin(angle) * radius, 0, 1.2, 0);
        }
    }

    // Black bars slide in, cuts dip through black, and a title closes the scene
    private static void bars(net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
        if (!cinema()) return;
        var g = event.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        float now = time + event.getPartialTick().getGameTimeDeltaPartialTick(false);
        int end = scene.eat() ? EAT_END : Sandworm.SINK_END;
        double in = scene.eat() ? smooth((end - now) / 12) : smooth(now / 15);
        int bar = (int) (h * 0.12 * in);
        g.fill(0, 0, w, bar, 0xFF000000);
        g.fill(0, h - bar, w, h, 0xFF000000);
        double dark = scene.eat() ? smooth((now - (end - 10)) / 10) : 0;
        if (!scene.eat()) {
            dark = Math.max(dark, 1 - smooth(now / 10));
            for (int cut : new int[] {45, 95, 150, Sandworm.PILE_AT, WALK, Sandworm.SINK_END}) {
                dark = Math.max(dark, 1 - Math.abs(now - cut) / 5);
            }
        }
        if (dark > 0) g.fill(0, 0, w, h, (int) (255 * Math.min(1, dark)) << 24);
        if (scene.eat() && time >= DROP) {
            var font = Minecraft.getInstance().font;
            String big = presses >= NEEDED ? "\u00a7aYOU BROKE FREE!"
                    : time >= LAST ? "\u00a7cSWALLOWED!" : "\u00a7eSPAM SPACE!";
            g.pose().pushPose();
            g.pose().translate(w / 2F, h * 0.68F, 0);
            g.pose().scale(2, 2, 1);
            g.drawCenteredString(font, big, 0, 0, 0xFFFFFFFF);
            g.pose().popPose();
            if (time < LAST && presses < NEEDED) {
                g.drawCenteredString(font, presses + " / " + NEEDED + "    " + (LAST - time + 19) / 20 + "s",
                        w / 2, (int) (h * 0.68F) + 22, 0xFFFFFFFF);
            }
        }
    }

    // Every block takes FALL ticks from letting go to the middle of the mouth. Treasure goes first
    private static void render(RenderLevelStageEvent event) {
        if (scene == null || !scene.eat() || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        float now = time + event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        Vec3 eye = event.getCamera().getPosition();
        for (int i = 0; i < scene.at().size(); i++) {
            BlockPos at = BlockPos.of(scene.at().get(i));
            Vec3 home = Vec3.atCenterOf(at);
            // 15,000 blocks is too many to draw: the treasure, the top layer and one in six below
            if (at.getY() < scene.spot().getY() - 1 && i % 6 != 0) continue;
            double wait = DROP;
            double p = Math.max(0, (now - wait) / Sandworm.FALL);
            if (p >= 1) continue;
            Vec3 here = home.lerp(mouth, p * p).add(0, Math.sin(p * Math.PI) * 2, 0);
            float size = (float) (1 - 0.6 * p);
            pose.pushPose();
            pose.translate(here.x - eye.x, here.y - eye.y, here.z - eye.z);
            pose.mulPose(Axis.YP.rotationDegrees((float) (p * 180)));
            pose.mulPose(Axis.XP.rotationDegrees((float) (p * 120)));
            pose.scale(size, size, size);
            pose.translate(-0.5, -0.5, -0.5);
            mc.getBlockRenderer().renderSingleBlock(Block.stateById(scene.blocks().get(i)), pose, buffers,
                    LevelRenderer.getLightColor(mc.level, BlockPos.containing(spot).above(2)),
                    OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
        buffers.endBatch();
    }

    private static void music(String name) {
        silence();
        music = new SimpleSoundInstance(ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, name),
                SoundSource.RECORDS, 1.0F, 1.0F, SoundInstance.createUnseededRandom(),
                false, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        Minecraft.getInstance().getSoundManager().play(music);
    }

    private static void silence() {
        if (music != null) Minecraft.getInstance().getSoundManager().stop(music);
        music = null;
        walking = false;
    }

    private static void stop() {
        Minecraft mc = Minecraft.getInstance();
        if (worm != null) worm.discard();
        worm = null;
        if (actor != null) actor.discard();
        actor = null;
        if (camera != null && mc.player != null) {
            mc.setCameraEntity(mc.player);
            mc.options.setCameraType(oldView);
        }
        camera = null;
        scene = null;
    }

    private static void aim(Vec3 from, Vec3 look, boolean cut) {
        Minecraft mc = Minecraft.getInstance();
        if (camera == null) {
            camera = new ArmorStand(EntityType.ARMOR_STAND, mc.level);
            cut = true;
        }
        Vec3 to = look.subtract(from);
        float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z)));
        double feet = from.y - camera.getEyeHeight();
        Vec3 old = camera.position();
        float oldYaw = camera.getYRot(), oldPitch = camera.getXRot();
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
        if (mc.getCameraEntity() != camera) mc.setCameraEntity(camera);
    }

    private static void play(SoundEvent sound, float pitch) {
        Minecraft mc = Minecraft.getInstance();
        mc.level.playLocalSound(mc.player.getX(), mc.player.getY(), mc.player.getZ(), sound, SoundSource.HOSTILE,
                2, pitch, false);
    }
}
