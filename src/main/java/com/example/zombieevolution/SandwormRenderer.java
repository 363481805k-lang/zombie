package com.example.zombieevolution;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import java.util.List;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

// The Bloom Worm and everything its attacks throw around. A segmented body ending in a toothed blossom
class SandwormRenderer extends EntityRenderer<Sandworm> {
    private static final ResourceLocation HIDE = texture("hide"), MOUTH = texture("mouth"),
            TOOTH = texture("tooth"), THROAT = texture("throat"), STALK = texture("stalk"), CLUB = texture("club"),
            VINE = texture("vine"), PETAL = texture("petal"), YELLOW = texture("yellow"), BAR = texture("bar"),
            BLOOM = texture("bloom"), BLOOM_EDGE = texture("bloom_edge"), BLOOM_IN = texture("bloom_in"),
            SAND = ResourceLocation.withDefaultNamespace("textures/block/sand.png"),
            ROCK = ResourceLocation.withDefaultNamespace("textures/block/sandstone.png"),
            ACID = ResourceLocation.withDefaultNamespace("textures/block/lime_concrete_powder.png"),
            SLIME = ResourceLocation.withDefaultNamespace("textures/block/slime_block.png"),
            EMBER = ResourceLocation.withDefaultNamespace("textures/block/orange_concrete_powder.png");

    private final ModelPart cube; // one block, centred; every piece is this, stretched
    private PoseStack pose;
    private MultiBufferSource buffer;
    private int light, overlay;
    private int tint = -1; // darkens the body as it burns
    private float burnt; // 0 healthy, 1 charred black
    private static final float SIZE = 6.8F, TAIL_SIZE = 4; // how big the whole beast is drawn
    private double originX, originY, originZ; // where the pose started, for drawing at world positions

    private SandwormRenderer(EntityRendererProvider.Context context) {
        super(context);
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("cube",
                CubeListBuilder.create().texOffs(0, 0).addBox(-8, -8, -8, 16, 16, 16), PartPose.ZERO);
        cube = LayerDefinition.create(mesh, 64, 32).bakeRoot().getChild("cube");
    }

    static void register(IEventBus modBus) {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(SandwormRenderer::bossBar);
        SandwormIntro.register();
        modBus.addListener((EntityRenderersEvent.RegisterRenderers event) ->
                event.registerEntityRenderer(Sandworm.TYPE.get(), SandwormRenderer::new));
    }

    private static ResourceLocation texture(String name) {
        return ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "textures/sandworm/" + name + ".png");
    }

    @Override
    public ResourceLocation getTextureLocation(Sandworm worm) {
        return HIDE;
    }

    // Lit from well above the ground, so it does not turn black while its head is buried
    @Override
    protected int getSkyLightLevel(Sandworm worm, net.minecraft.core.BlockPos pos) {
        return worm.level().getBrightness(net.minecraft.world.level.LightLayer.SKY, pos.above(50));
    }

    @Override
    protected int getBlockLightLevel(Sandworm worm, net.minecraft.core.BlockPos pos) {
        return worm.level().getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos.above(2));
    }

    // The body reaches far outside the hitbox
    @Override
    public boolean shouldRender(Sandworm worm, Frustum frustum, double x, double y, double z) {
        return true;
    }

    @Override
    public void render(Sandworm worm, float yaw, float partial, PoseStack poseStack, MultiBufferSource buffers,
            int packedLight) {
        int state = worm.state();
        if (worm.show < 0 && state == Sandworm.CINEMA) return;
        pose = poseStack;
        buffer = buffers;
        light = packedLight;
        overlay = OverlayTexture.pack(OverlayTexture.u(0),
                OverlayTexture.v(worm.hurtTime > 0 || worm.deathTime > 0));
        originX = Mth.lerp(partial, worm.xOld, worm.getX());
        originY = Mth.lerp(partial, worm.yOld, worm.getY());
        originZ = Mth.lerp(partial, worm.zOld, worm.getZ());

        tint = -1; // effects keep their colour; the body chars below half health
        burnt = 0;
        float hurt = worm.getId() < 0 ? 0 : Mth.clamp((0.5F - worm.getHealth() / worm.getMaxHealth()) / 0.35F, 0, 1);

        if (worm.show >= 0) { // the cutscene's dive, from where the entity was put
            WormPath path = worm.showPath;
            float age = worm.tickCount + partial;
            float[] end = path.at(path.length());
            Vec3 start = worm.position(), ahead = Vec3.directionFromRotation(0, worm.getYRot());
            Vec3 landing = start.add(ahead.scale(end[0])).add(0, end[1], 0);
            breach(start, worm.show / 4, 1.3F);
            if (worm.show < WormPath.BODY) collar(start, age, 1.3F);
            if (worm.show >= path.length()) {
                breach(landing, (worm.show - path.length()) / 4, 1.5F);
                collar(landing, age, 1.4F);
            }
            body(path, worm.show, -worm.getYRot(), age);
            return;
        }
        float[] spec = Sandworm.dive(state);
        if (worm.deathTime == 0) effects(worm, state, worm.stateTime + partial, worm.tickCount + partial);
        if (state == Sandworm.TUNNEL || state == Sandworm.MARK) return;
        char_(hurt);
        if (spec != null && worm.deathTime == 0) {
            float time = worm.stateTime + partial;
            if (time >= spec[0]) {
                Vec3 a = worm.from(), way = worm.goal().subtract(a);
                WormPath path = Sandworm.path(a, worm.goal(), spec[2]);
                float s = (path.length() + WormPath.BODY) * Math.min(1, (time - spec[0]) / spec[1]);
                at(a);
                body(path, s, (float) Math.toDegrees(Math.atan2(way.x, way.z)), worm.tickCount + partial);
                pose.popPose();
                char_(0);
                return;
            }
            if (worm.buried()) return; // still under the sand
        }

        float t = worm.stateTime + partial, age = worm.tickCount + partial;
        // where the head is (z forward, y up), how far it is sunk, how wide the petals are
        // In a fight the head stays down on the sand; only the cutscene's rears right up
        boolean tall = worm.getId() < 0;
        float base = tall ? 2 : 4, arch = tall ? 11 : 8;
        float z = base + Mth.sin(age * 0.05F) * 0.4F, y = (tall ? 7 : 3.2F) + Mth.sin(age * 0.09F) * 0.3F;
        float sink = 0, open = 30;
        if (state == Sandworm.EMERGE) {
            sink = 14 * (1 - ease(t / 45));
        } else if (spec != null && worm.deathTime == 0) { // the warning before a dive: it pulls itself under
            float down = ease(t / Math.min(spec[0], 16));
            sink = 15 * down;
            open = 30 + 55 * down;
        } else if (state == Sandworm.RISE) {
            sink = 14 * (1 - ease(t / 18));
            open = 30 + 50 * (1 - ease(t / 22));
        } else if (state == Sandworm.SPRAY) {
            float up = ease(t / 12) * (1 - ease((t - 35) / 10));
            z += up;
            y -= up * 0.8F;
            open = 30 - 25 * up;
        } else if (state == Sandworm.BURROW) {
            sink = 15 * ease(t / 30);
            open = 30 + 55 * ease(t / 12);
        } else if (state == Sandworm.ERUPT) {
            sink = 14 * (1 - ease(t / 8));
            float settle = ease((t - 14) / 16);
            z = Mth.lerp(settle, 0, z);
            y = Mth.lerp(settle, 11, y);
            open = 0;
        }
        if (state == Sandworm.REST) { // head high; it dips to scoop the sand, then flicks it
            float c = (t % Sandworm.THROW) / Sandworm.THROW;
            float dip = ease((c - 0.1F) / 0.3F) * (1 - ease((c - 0.42F) / 0.12F));
            float flick = ease((c - 0.42F) / 0.12F) * (1 - ease((c - 0.6F) / 0.3F));
            z = 4 + 3 * dip - 2 * flick;
            y = 3.2F - 1.2F * dip + 2.5F * flick;
            open = 35 - 25 * dip + 35 * flick;
        } else if (state == Sandworm.SPORES) {
            float up = ease(t / 14) * (1 - ease((t - 26) / 10));
            z -= 2 * up;
            y += 3 * up;
            open = 30 + up * (15 + 8 * Mth.sin(age));
        } else if (state == Sandworm.SNARE) {
            float down = ease((t - 12) / 8) * (1 - ease((t - 24) / 8));
            z = Mth.lerp(down, z, 6);
            y = Mth.lerp(down, y, 2.2F);
        } else if (state == Sandworm.MORTAR) {
            float up = ease(t / 10) * (1 - ease((t - 30) / 10));
            y += 2 * up;
            z -= up;
            open = 30 + 15 * up;
        }

        if (worm.deathTime > 0) {
            float d = ease((worm.deathTime + partial) / 60);
            y = Mth.lerp(ease(d * 2), y, 2);
            z = Mth.lerp(ease(d * 2), z, 8);
            sink = d * d * 5;
        }

        pose.pushPose();
        pose.translate(0, -sink * SIZE, 0);
        pose.mulPose(Axis.YP.rotationDegrees(-Mth.rotLerp(partial, worm.yBodyRotO, worm.yBodyRot)));
        pose.scale(SIZE, SIZE, SIZE);
        pose.translate(0, 0, -base); // keeps the head over its hitbox

        // curve from under the sand (0), through the top of the arch (1), to the head (2)
        float z0 = -5, y0 = -3, z1 = -4, y1 = arch;
        int parts = 14;
        for (int i = 0; i < parts; i++) {
            float s = (i + 0.5F) / parts, r = 1 - s;
            float pz = r * r * z0 + 2 * r * s * z1 + s * s * z, py = r * r * y0 + 2 * r * s * y1 + s * s * y;
            float dz = 2 * r * (z1 - z0) + 2 * s * (z - z1), dy = 2 * r * (y1 - y0) + 2 * s * (y - y1);
            float length = Mth.sqrt(dz * dz + dy * dy) / parts * 1.35F;
            float width = 2.4F + s * 0.8F + Mth.sin(age * 0.2F - i) * 0.08F;
            pose.pushPose();
            pose.translate(0, py, pz);
            pose.mulPose(Axis.XP.rotation((float) Mth.atan2(dz, dy)));
            box(HIDE, 0, 0, 0, width, length, width);
            pose.mulPose(Axis.YP.rotationDegrees(45));
            box(HIDE, 0, 0, 0, width * 0.98F, length * 0.9F, width * 0.98F);
            box(HIDE, 0, length * 0.4F, 0, width * 1.1F, 0.2F, width * 1.1F); // ridge
            cracks(width * 1.03F, length, i);
            pose.popPose();
            pose.pushPose(); // growths on this segment; -z is the back
            pose.translate(0, py, pz);
            pose.mulPose(Axis.XP.rotation((float) Mth.atan2(dz, dy)));
            growths(i, width, length, age);
            pose.popPose();
        }

        pose.translate(0, y, z);
        pose.mulPose(Axis.XP.rotation((float) Mth.atan2(z - z1, y - y1)));
        head(open);
        crown(age);
        pose.popPose();
        if (state == Sandworm.TAIL) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(-Mth.rotLerp(partial, worm.yBodyRotO, worm.yBodyRot)));
            pose.scale(TAIL_SIZE, TAIL_SIZE, TAIL_SIZE);
            tail(t);
            pose.popPose();
        }
        char_(0);
        super.render(worm, yaw, partial, poseStack, buffers, packedLight);
    }

    // Soot spreading over it: everything drawn from here is darker, browner
    private void char_(float amount) {
        burnt = amount;
        tint = 0xFF000000 | (int) Mth.lerp(amount, 255, 62) << 16 | (int) Mth.lerp(amount, 255, 44) << 8
                | (int) Mth.lerp(amount, 255, 40);
    }

    // Glowing splits in the burnt hide, flickering
    private void cracks(float width, float length, int seed) {
        if (burnt < 0.15F) return;
        float flicker = 0.7F + 0.3F * Mth.sin(net.minecraft.Util.getMillis() / 130F + seed * 1.7F);
        for (int i = 0; i < 3; i++) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(seed * 47 + i * 120));
            pose.translate(0, (i - 1) * length * 0.22F, width * 0.5F);
            pose.mulPose(Axis.ZP.rotationDegrees((seed + i) % 2 == 0 ? 35 : -40));
            glow(EMBER, 0, 0, 0, width * 0.05F * flicker, length * 0.5F * burnt, width * 0.03F);
            pose.popPose();
        }
    }

    // Moves the pose to a place in the world; always paired with popPose
    private void at(Vec3 where) {
        pose.pushPose();
        pose.translate(where.x - originX, where.y - originY, where.z - originZ);
    }

    // The entire animal strung out along its dive: head, fifteen segments and a barbed tail
    private void body(WormPath path, float s, float yaw, float age) {
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        int parts = 30;
        float gap = WormPath.BODY / parts;
        for (int i = parts; i >= 0; i--) {
            float[] p = path.at(s - i * gap);
            if (p[1] < -30) continue; // well under the sand
            pose.pushPose();
            pose.translate(0, p[1], p[0]);
            pose.mulPose(Axis.XP.rotation((float) Mth.atan2(p[2], p[3])));
            if (i == 0) {
                pose.scale(SIZE, SIZE, SIZE);
                head(12 + 8 * Mth.sin(age * 0.3F));
                crown(age);
            } else {
                float width = 20 - i * 0.38F + Mth.sin(age * 0.35F - i * 0.7F) * 0.7F; // it ripples as it goes
                box(HIDE, 0, 0, 0, width, gap * 1.3F, width);
                for (int turn = 1; turn < 4; turn++) { // four squares at angles make it round
                    pose.mulPose(Axis.YP.rotationDegrees(22.5F));
                    box(HIDE, 0, 0, 0, width * 0.985F, gap * (1.3F - turn * 0.06F), width * 0.985F);
                }
                pose.mulPose(Axis.YP.rotationDegrees(-67.5F));
                box(VINE, 0, gap * 0.45F, 0, width * 1.1F, 0.9F, width * 1.1F);
                box(STALK, 0, 0, width * 0.47F, width * 0.5F, gap * 0.8F, width * 0.14F); // belly plate
                thorn(0, 0, -width * 0.5F, -90, (i % 2 == 0 ? 8.5F : 5) - i * 0.15F);
                thorn(0, 0, width * 0.46F, 90, 3.5F);
                cracks(width * 1.03F, gap, i);
                pose.scale(SIZE, SIZE, SIZE);
                growths(i, width / SIZE, gap / SIZE, age);
                if (i == parts) { // the tail ends in a barbed bud
                    pose.translate(0, -1.2F, 0);
                    mace(0.8F);
                }
            }
            pose.popPose();
            if (p[1] > 6 && i % 2 == 0) shed(p[0], p[1], age, i);
        }
        pose.popPose();
    }

    // ---- the head and what grows on the hide ----

    // The toothed blossom on the end of the neck; +y is forward, open is how far the petals spread, in degrees
    private void head(float open) {
        box(HIDE, 0, 0.3F, 0, 3.5F, 1.4F, 3.5F);
        box(VINE, 0, 0.85F, 0, 3.75F, 0.35F, 3.75F);
        box(MOUTH, 0, 1.05F, 0, 3.0F, 0.15F, 3.0F);
        box(THROAT, 0, 1.15F, 0, 1.7F, 0.1F, 1.7F);
        for (int i = 0; i < 16; i++) { // two rings of teeth, leaning in
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(i * 22.5F));
            thorn(0, 1.05F, 1.35F, -18, 0.9F);
            if (i % 2 == 0) thorn(0, 1.1F, 0.8F, -30, 0.55F);
            pose.popPose();
        }
        for (int i = 0; i < 6; i++) { // petals, hinged at the rim
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(i * 60));
            pose.translate(0, 0.9F, 1.7F);
            pose.mulPose(Axis.XP.rotationDegrees(open - 20));
            box(PETAL, 0, 1.0F, 0, 1.8F, 2.0F, 0.3F);
            box(BLOOM_IN, 0, 0.95F, -0.17F, 1.2F, 1.7F, 0.08F);
            box(BLOOM_EDGE, 0, 2.25F, 0, 1.2F, 0.7F, 0.24F);
            thorn(0, 2.5F, 0, 0, 0.8F);
            pose.popPose();
        }
    }

    // Swaying stalks with glowing tips, set round the back of the head
    private void crown(float age) {
        for (int i = 0; i < 9; i++) {
            float sway = Mth.sin(age * 0.12F + i * 1.3F) * 0.2F;
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(i * 40));
            line(STALK, 0, 0.2F, 1.6F, sway, -0.2F, 2.6F, 0.25F);
            line(STALK, sway, -0.2F, 2.6F, sway * 2, 0.4F, 3.1F, 0.18F);
            box(CLUB, sway * 2, 0.5F, 3.15F, 0.5F, 0.5F, 0.5F);
            glow(YELLOW, sway * 2, 0.8F, 3.15F, 0.18F, 0.18F, 0.18F);
            pose.popPose();
        }
    }

    // Barbs and little blooms along the back (-z) of one body segment
    private void growths(int i, float width, float length, float age) {
        float back = -width * 0.5F;
        if (i % 3 == 0) {
            float pulse = 1 + 0.1F * Mth.sin(age * 0.15F + i);
            box(VINE, 0, 0, back, width * 0.3F, length * 0.5F, 0.2F);
            box(BLOOM, 0, 0, back - 0.15F, 0.8F * pulse, 0.35F * pulse, 0.2F);
            box(BLOOM, 0, 0, back - 0.16F, 0.35F * pulse, 0.8F * pulse, 0.2F);
            glow(YELLOW, 0, 0, back - 0.3F, 0.25F, 0.25F, 0.15F);
        } else {
            thorn(0, 0, back, -90, 0.7F + (i % 2) * 0.3F);
        }
        for (int side = -1; side <= 1; side += 2) { // small nubs down the flanks
            box(STALK, side * width * 0.5F, 0, 0, 0.25F, length * 0.4F, 0.25F);
            box(CLUB, side * width * 0.57F, length * 0.2F, 0, 0.25F, 0.25F, 0.25F);
        }
    }

    // ---- attack models ----

    private void effects(Sandworm worm, int state, float t, float age) {
        List<Vec3> wall = worm.wall(); // thorns thrown across your path
        for (int i = 0; i < wall.size(); i++) {
            float up = ease((worm.tickCount - worm.wallBorn - Math.abs(i - 6)) / 6F);
            at(wall.get(i));
            thorn(0, -0.5F, 0, 8 * Mth.sin(i * 2.4F), (i % 2 == 0 ? 10 : 7.5F) * up);
            thorn(1.4F, -0.5F, 0.8F, 22, 4.5F * up);
            thorn(-1.3F, -0.5F, -0.9F, -24, 5 * up);
            box(ROCK, 0, 0.2F, 0, 3.8F * up, 0.8F, 3.8F * up);
            pose.popPose();
        }
        float[] spec = Sandworm.dive(state);
        if (spec != null) {
            Vec3 goal = worm.goal();
            WormPath path = Sandworm.path(worm.from(), goal, spec[2]);
            float impact = spec[0] + spec[1] * path.length() / (path.length() + WormPath.BODY);
            Vec3 start = worm.from();
            float perTick = (path.length() + WormPath.BODY) / spec[1]; // blocks of worm that go by each tick
            float passing = WormPath.BODY / perTick; // how long the whole body takes to get through a hole
            if (t < spec[0]) rumble(start, t / spec[0], age);
            else {
                breach(start, t - spec[0], 1);
                if (t - spec[0] < passing) collar(start, age, 1);
            }
            if (t < impact) telegraph(goal, spec[3], t / impact, age);
            else {
                shockwave(goal, spec[3], t - impact);
                breach(goal, t - impact, 1.25F);
                if (t - impact < passing) collar(goal, age, 1.2F);
            }
        } else if (state == Sandworm.MARK) {
            telegraph(worm.goal(), Sandworm.CIRCLE + 1, t / 60, age);
        } else if (state == Sandworm.TUNNEL) { // a heaving mound and barbs ploughing through the sand
            rumble(worm.position(), 0.6F + 0.3F * Mth.sin(age * 0.6F), age);
            at(worm.position());
            for (int i = 0; i < 7; i++) {
                float a = age * 0.25F + i * 0.9F, r = 1.2F + i % 3;
                thorn(Mth.cos(a) * r * 4, -1 + Mth.sin(age * 0.5F + i) * 1.5F, Mth.sin(a) * r * 4, 0, 8);
            }
            pose.popPose();
        } else if (state == Sandworm.ERUPT) {
            shockwave(worm.position(), 9, t - 3);
        } else if (state == Sandworm.RISE) {
            if (t < 8) rumble(worm.position(), t / 8, age);
            breach(worm.position(), t - 4, 1.2F);
            if (t > 4 && t < 22) collar(worm.position(), age, 1.2F);
        } else if (state == Sandworm.BURROW) {
            collar(worm.position(), age, 1.1F);
            breach(worm.position(), t - 6, 0.8F);
        } else if (state == Sandworm.REST) {
            crater(worm.position(), 1, 1.1F);
            sandThrow(worm, t, age);
        } else if (state == Sandworm.SPRAY) {
            Vec3 mouth = worm.position().add(Vec3.directionFromRotation(0, worm.getYRot()).scale(9)).add(0, 20, 0);
            if (t < 14) charge(mouth, t / 14, age); // it gathers before it pours
            if (t >= 12 && t <= 40) spray(worm, t);
        } else if (state == Sandworm.TAIL) {
            if (t >= 12 && t <= 32) sweepTrail(worm, t);
        } else if (state == Sandworm.SPORES) {
            for (int i = 0; i < 8 && t < 34; i++) {
                float a = age * 0.12F + i * 0.785F, r = 14 + t * 0.4F;
                at(worm.position().add(Mth.cos(a) * r, 12 + t * 0.5F + Mth.sin(age * 0.2F + i) * 1.5F, Mth.sin(a) * r));
                pod(1.2F + Math.min(t, 20) / 10F, age * 6 + i * 40);
                pose.popPose();
            }
        } else if (state == Sandworm.SNARE) {
            for (Vec3 mark : worm.marks()) {
                if (t < 20) {
                    telegraph(mark, 5, t / 20, age);
                    rumble(mark, t / 20 * 0.5F, age);
                }
                else if (t < 34) snare(mark, ease((t - 19) / 4) * (1 - ease((t - 28) / 6)), ease((t - 22) / 3));
            }
        } else if (state == Sandworm.MORTAR) {
            Vec3 mouth = worm.position().add(0, 26, 0);
            if (t < 10) charge(mouth, t / 10, age);
            for (Vec3 mark : worm.marks()) {
                if (t < 30) {
                    telegraph(mark, 6, t / 30, age);
                    double p = t / 30;
                    at(mouth.lerp(mark, p).add(0, Math.sin(p * Math.PI) * 24, 0));
                    pod(3.2F, age * 14);
                    pose.popPose();
                } else {
                    shockwave(mark, 6, t - 30);
                }
            }
        }
    }

    // Clods arcing out to each mark, then a column of sand and barbs bursting up there
    private void sandThrow(Sandworm worm, float t, float age) {
        if (t < Sandworm.AIM) return;
        float cycle = t % Sandworm.THROW, since = (t - Sandworm.BURST) % Sandworm.THROW;
        Vec3 mouth = worm.position().add(Vec3.directionFromRotation(0, worm.getYRot()).scale(10)).add(0, 22, 0);
        for (Vec3 mark : worm.marks()) {
            if (cycle >= Sandworm.AIM && cycle < Sandworm.BURST) {
                float p = (cycle - Sandworm.AIM) / (Sandworm.BURST - Sandworm.AIM);
                telegraph(mark, 4.5F, p, age);
                for (int i = 0; i < 6; i++) { // a clod trailing grit
                    float q = p - i * 0.045F;
                    if (q < 0) continue;
                    at(mouth.lerp(mark, q).add(0, Math.sin(q * Math.PI) * 9, 0));
                    pose.mulPose(Axis.YP.rotationDegrees(age * 25 + i * 50));
                    pose.mulPose(Axis.XP.rotationDegrees(age * 18 + i * 70));
                    float size = 3.2F - i * 0.4F;
                    box(SAND, 0, 0, 0, size, size, size);
                    pose.popPose();
                }
            } else if (t >= Sandworm.BURST && since < 12) {
                float up = ease(since / 3) * (1 - ease((since - 6) / 6));
                at(mark);
                for (int i = 0; i < 7; i++) {
                    pose.pushPose();
                    pose.translate(0, i * 1.1F * up, 0);
                    pose.mulPose(Axis.YP.rotationDegrees(age * 30 + i * 40));
                    float wide = (2.4F - i * 0.25F) * up;
                    box(SAND, 0, 0, 0, wide, 1.2F * up, wide);
                    pose.popPose();
                }
                pose.popPose();
                shockwave(mark, 4.5F, since);
            }
        }
    }

    // Loose sand: never sooted, however burnt the worm is
    private void grain(ResourceLocation texture, float x, float y, float z, float size, float spin) {
        if (size < 0.05F) return;
        int colour = tint;
        tint = -1;
        pose.pushPose();
        pose.translate(x, y, z);
        pose.mulPose(Axis.XP.rotationDegrees(spin));
        pose.mulPose(Axis.ZP.rotationDegrees(spin * 0.7F));
        box(texture, 0, 0, 0, size, size, size);
        pose.popPose();
        tint = colour;
    }

    // Sand pouring off the body in falling curtains
    private void shed(float along, float height, float age, int seed) {
        for (int k = 0; k < 6; k++) {
            float fall = (age * 0.045F + k / 6F + seed * 0.137F) % 1;
            float side = (k % 2 == 0 ? 1 : -1) * (7 + (seed + k) % 4);
            float y = height - 4 - fall * fall * 22;
            if (y > 0) grain(SAND, side, y, along + Mth.sin(seed * 3 + k * 5) * 3, 1.4F * (1 - fall), age * 14 + k * 60);
        }
    }

    private static void rumbleScreen(Vec3 where, float amount) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player != null && player.distanceToSqr(where) < 90 * 90) ZombieBossAnimation.shake(amount);
    }

    // A ring of broken ground tipped up round a dark hole
    private void crater(Vec3 where, float raised, float size) {
        if (raised <= 0.02F) return;
        at(where);
        box(THROAT, 0, 0.08F, 0, 15 * size * raised, 0.1F, 15 * size * raised);
        pose.mulPose(Axis.YP.rotationDegrees(45));
        box(THROAT, 0, 0.1F, 0, 15 * size * raised, 0.1F, 15 * size * raised);
        for (int i = 0; i < 18; i++) {
            float a = i * Mth.TWO_PI / 18, far = (11.5F + (i * 7 % 5) * 0.5F) * size;
            pose.pushPose();
            pose.translate(Mth.cos(a) * far, 0, Mth.sin(a) * far);
            pose.mulPose(Axis.YP.rotation(-a));
            pose.mulPose(Axis.ZP.rotationDegrees(-38 - (i % 3) * 9));
            float high = (2.5F + (i * 5 % 4)) * size * raised;
            box(i % 3 == 0 ? ROCK : SAND, 0, high * 0.35F, 0, 1.6F * size, high, 3.8F * size);
            pose.popPose();
        }
        pose.popPose();
    }

    // The warning: the ground swells, splits with light and the pebbles jump
    private void rumble(Vec3 where, float p, float age) {
        p = Mth.clamp(p, 0, 1);
        at(where);
        for (int i = 0; i < 10; i++) {
            float a = i * Mth.TWO_PI / 10 + 0.3F;
            pose.pushPose();
            pose.mulPose(Axis.YP.rotation(-a));
            glow(EMBER, 6 * p, 0.12F, 0, 11 * p, 0.12F, 0.45F); // fissures
            pose.translate(5, 0, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(16 * p + Mth.sin(age * 1.9F + i) * 4 * p));
            box(i % 2 == 0 ? SAND : ROCK, 0, 0.6F * p, 0, 6, 1.4F * p, 3.2F);
            pose.popPose();
        }
        for (int i = 0; i < 14; i++) {
            float hop = Math.abs(Mth.sin(age * 0.55F + i * 2.3F)) * 4 * p;
            float a = i * 2.4F, far = 3 + (i % 5) * 2;
            grain(ROCK, Mth.cos(a) * far, hop, Mth.sin(a) * far, 0.5F + (i % 3) * 0.3F, age * 20 + i * 40);
        }
        pose.popPose();
        rumbleScreen(where, 0.25F + 0.5F * p);
    }

    // The ground bursting: a column of sand, boulders, a rolling ring of dust and the crater left behind
    private void breach(Vec3 where, float t, float size) {
        if (t < 0 || t > 55) return;
        crater(where, ease(t / 4) * (1 - ease((t - 38) / 16)), size);
        at(where);
        if (t < 24) { // the column
            float up = ease(t / 7), gone = ease((t - 10) / 14);
            for (int i = 0; i < 11; i++) {
                float wide = (13 - i * 0.6F) * size * (1 - gone);
                if (wide < 0.3F) continue;
                pose.pushPose();
                pose.translate(Mth.sin(i * 2.1F + t * 0.3F) * 1.6F, i * 3.2F * up * size, Mth.cos(i * 1.7F + t * 0.3F) * 1.6F);
                pose.mulPose(Axis.YP.rotationDegrees(i * 37 + t * 14));
                // open in the middle, so the worm shows through it
                for (int side = 0; side < 4; side++) {
                    box(SAND, wide * 0.55F, 0, 0, wide * 0.28F, 3 * size * (1 - gone), wide * 0.5F);
                    pose.mulPose(Axis.YP.rotationDegrees(90));
                }
                pose.popPose();
            }
        }
        for (int i = 0; i < 28; i++) { // boulders
            float a = i * 2.4F, speed = (0.45F + (i % 5) * 0.2F) * size;
            float high = (1.4F + (i % 4) * 0.45F) * size * t - 0.07F * t * t;
            if (high < -1) continue;
            grain(i % 3 == 0 ? ROCK : SAND, Mth.cos(a) * (7 + speed * t), high, Mth.sin(a) * (7 + speed * t),
                    (1 + (i % 4) * 0.7F) * size, t * 17 + i * 50);
        }
        for (int i = 0; i < 32 && t < 30; i++) { // dust rolling outward
            float a = i * Mth.TWO_PI / 32, far = (9 + 26 * ease(t / 26)) * size;
            float puff = (3.4F + (i % 3)) * (1 - ease((t - 8) / 22)) * size;
            grain(SAND, Mth.cos(a) * far, puff * 0.4F, Mth.sin(a) * far, puff, t * 6 + i * 31);
        }
        pose.popPose();
        if (t < 10) rumbleScreen(where, 3 * size * (1 - t / 10));
    }

    // Sand boiling up round the body where it passes through the ground
    private void collar(Vec3 where, float age, float size) {
        at(where);
        for (int i = 0; i < 22; i++) {
            float a = i * Mth.TWO_PI / 22 + Mth.sin(age * 0.07F);
            for (int k = 0; k < 3; k++) {
                float p = (age * 0.09F + i * 0.31F + k / 3F) % 1;
                float far = (9 + 6 * p) * size;
                grain(k == 2 ? ROCK : SAND, Mth.cos(a) * far, Mth.sin(p * Mth.PI) * (5 + i % 4 * 1.6F) * size,
                        Mth.sin(a) * far, (2.6F - 1.8F * p) * size, age * 11 + i * 20);
            }
        }
        pose.popPose();
    }

    // Light and motes drawn into a swelling ball at the mouth
    private void charge(Vec3 where, float p, float age) {
        p = Mth.clamp(p, 0, 1);
        at(where);
        pose.mulPose(Axis.YP.rotationDegrees(age * 23));
        pose.mulPose(Axis.XP.rotationDegrees(age * 17));
        float size = 7 * p * (1 + 0.08F * Mth.sin(age * 2));
        glow(ACID, 0, 0, 0, size, size, size);
        pose.mulPose(Axis.ZP.rotationDegrees(45));
        pose.mulPose(Axis.YP.rotationDegrees(45));
        glow(SLIME, 0, 0, 0, size * 1.05F, size * 0.7F, size * 1.05F);
        for (int i = 0; i < 18; i++) {
            float q = 1 - (age * 0.08F + i * 0.137F) % 1, far = 4 + q * 12;
            float a = i * 2.4F, b = i * 1.3F;
            glow(i % 2 == 0 ? ACID : YELLOW, Mth.cos(a) * Mth.cos(b) * far, Mth.sin(b) * far,
                    Mth.sin(a) * Mth.cos(b) * far, 1.1F * (1 - q * 0.6F), 1.1F * (1 - q * 0.6F), 1.1F * (1 - q * 0.6F));
        }
        pose.popPose();
    }

    // The arc the tail cuts: a fading blade of light with sand torn up under it
    private void sweepTrail(Sandworm worm, float t) {
        at(worm.position());
        pose.mulPose(Axis.YP.rotationDegrees(-worm.getYRot()));
        for (int i = 0; i < 20; i++) {
            float past = t - i * 0.35F;
            if (past < 12) break;
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(Sandworm.tailAngle(past)));
            float fade = 1 - i / 20F;
            glow(BLOOM_EDGE, 0, 2.6F, 38, 5 * fade, 0.25F, 22 * fade);
            grain(SAND, Mth.sin(i * 5) * 2, 1 + i * 0.25F, 44, 3 * fade, t * 20 + i * 40);
            grain(ROCK, Mth.cos(i * 3) * 3, 0.6F + i * 0.4F, 30, 2 * fade, t * 25 + i * 70);
            pose.popPose();
        }
        pose.popPose();
    }

    // Draws at full brightness, for the things that glow
    private void glow(ResourceLocation texture, float x, float y, float z, float w, float h, float d) {
        int normal = light, colour = tint;
        light = net.minecraft.client.renderer.LightTexture.FULL_BRIGHT;
        tint = -1;
        box(texture, x, y, z, w, h, d);
        light = normal;
        tint = colour;
    }

    // Turning rings of barbs and light round the target, with petals closing in as the blow arrives
    private void telegraph(Vec3 where, float radius, float progress, float age) {
        progress = Mth.clamp(progress, 0, 1);
        at(where);
        int count = (int) (radius * 3);
        for (int i = 0; i < count; i++) {
            float a = age * 0.04F + i * Mth.TWO_PI / count;
            pose.pushPose();
            pose.translate(Mth.cos(a) * radius, 0, Mth.sin(a) * radius);
            pose.mulPose(Axis.YP.rotation(-a));
            glow(YELLOW, 0, 0.12F, 0, 0.35F, 0.2F, radius * Mth.TWO_PI / count * 0.7F);
            if (i % 2 == 0) thorn(0, 0, 0, 0, 1 + 1.6F * progress);
            pose.popPose();
        }
        float inner = radius * (1 - progress);
        for (int i = 0; i < 16; i++) {
            float a = -age * 0.1F + i * Mth.TWO_PI / 16;
            pose.pushPose();
            pose.translate(Mth.cos(a) * inner, 0.2F, Mth.sin(a) * inner);
            pose.mulPose(Axis.YP.rotation(-a));
            box(i % 2 == 0 ? BLOOM : BLOOM_EDGE, 0, 0, 0, 2.2F, 0.2F, 1.1F);
            box(BLOOM_IN, -1.3F, 0.05F, 0, 0.8F, 0.2F, 0.6F);
            pose.popPose();
        }
        for (int i = 0; i < 4; i++) { // cracks spreading from the middle
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(i * 90 + 45));
            glow(CLUB, 0, 0.08F, radius * progress / 2, 0.3F, 0.1F, radius * progress);
            pose.popPose();
        }
        pose.popPose();
    }

    // An impact: rings of giant thorns, slabs of ground heaved up and rubble thrown out
    private void shockwave(Vec3 where, float radius, float t) {
        if (t < 0 || t > 30) return;
        at(where);
        for (int ring = 0; ring < 3; ring++) {
            float local = t - ring * 3;
            if (local < 0) continue;
            float out = radius * (0.35F + 0.35F * ring) * ease(local / 5);
            float up = ease(local / 4) * (1 - ease((local - 14) / 10));
            int count = 9 + ring * 7;
            for (int i = 0; i < count; i++) {
                float a = i * Mth.TWO_PI / count + ring * 0.2F;
                pose.pushPose();
                pose.translate(Mth.cos(a) * out, 0, Mth.sin(a) * out);
                pose.mulPose(Axis.YP.rotation(-a));
                pose.mulPose(Axis.ZP.rotationDegrees(-28)); // leaning away from the blast
                thorn(0, -0.3F, 0, 0, up * radius * (i % 2 == 0 ? 0.55F : 0.34F));
                if (ring == 1) box(ROCK, 0.6F, 0.4F * up, 0, radius * 0.16F * up, radius * 0.07F, radius * 0.24F * up);
                pose.popPose();
            }
        }
        for (int i = 0; i < 14 && t < 22; i++) {
            float a = i * 2.4F, far = radius * (0.3F + (i % 5) * 0.2F) * t / 14;
            float high = (0.8F + (i % 3) * 0.35F) * t - 0.075F * t * t;
            pose.pushPose();
            pose.translate(Mth.cos(a) * far, Math.max(0, high), Mth.sin(a) * far);
            pose.mulPose(Axis.XP.rotationDegrees(t * 21 + i * 40));
            pose.mulPose(Axis.ZP.rotationDegrees(t * 13 + i * 70));
            float size = 0.7F + (i % 4) * 0.35F;
            box(i % 2 == 0 ? ROCK : SAND, 0, 0, 0, size, size, size);
            pose.popPose();
        }
        pose.popPose();
    }

    // A curved thorn that tapers to a fang, with two side barbs; points up, or tipped about x
    private void thorn(float x, float y, float z, float tip, float length) {
        if (length < 0.05F) return;
        pose.pushPose();
        pose.translate(x, y, z);
        pose.mulPose(Axis.XP.rotationDegrees(tip));
        float thick = length * 0.24F;
        for (int i = 0; i < 4; i++) {
            ResourceLocation skin = i < 2 ? VINE : i == 2 ? STALK : TOOTH;
            float wide = thick * (1 - i * 0.23F);
            box(skin, 0, length * 0.14F, 0, wide, length * 0.3F, wide);
            if (i == 1 && length > 2) {
                for (int side = -1; side <= 1; side += 2) {
                    line(TOOTH, side * wide * 0.4F, length * 0.1F, 0, side * wide * 1.6F, length * 0.26F, 0, wide * 0.25F);
                }
            }
            pose.translate(0, length * 0.25F, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(7));
        }
        pose.popPose();
    }

    // A seed bomb: a burning core inside two turning shells of petals, bristling with spikes
    private void pod(float size, float spin) {
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(spin));
        pose.mulPose(Axis.XP.rotationDegrees(spin * 0.7F));
        pose.scale(size, size, size);
        glow(ACID, 0, 0, 0, 0.9F, 0.9F, 0.9F);
        pose.mulPose(Axis.YP.rotationDegrees(45));
        glow(YELLOW, 0, 0, 0, 0.7F, 1.15F, 0.7F);
        box(CLUB, 0, 0, 0, 1.1F, 0.5F, 1.1F);
        for (int i = 0; i < 6; i++) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(i * 60));
            box(BLOOM, 0, -0.35F, 0.75F, 0.65F, 0.7F, 0.16F);
            box(BLOOM_EDGE, 0, 0.25F, 0.68F, 0.4F, 0.55F, 0.14F);
            thorn(0, 0, 0.7F, i % 2 == 0 ? 60 : 120, 1.1F);
            pose.popPose();
        }
        thorn(0, 0.55F, 0, 0, 1.1F);
        thorn(0, -0.55F, 0, 180, 1.1F);
        pose.popPose();
    }

    private void mace(float size) {
        pod(size * 2.2F, 45);
        for (int i = 0; i < 6; i++) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(i * 60));
            thorn(0, 0, size, 90, size * 3);
            pose.popPose();
        }
    }

    // Three thorned vines thick as trunks, rearing up and closing their toothed jaws over the spot
    private void snare(Vec3 where, float grown, float snap) {
        if (grown <= 0) return;
        at(where);
        for (int side = 0; side < 3; side++) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(side * 120));
            float y = 0, z = 5;
            for (int i = 1; i <= 12; i++) {
                float p = i / 12F, ny = p * 13 * grown;
                float nz = 5 - 4.5F * p * p * (0.4F + 0.6F * snap) + Mth.sin(p * Mth.PI) * 2;
                float wide = 1.9F - p * 1.1F;
                line(VINE, 0, y, z, 0, ny, nz, wide);
                line(STALK, wide * 0.4F, y, z, -wide * 0.4F, ny, nz, wide * 0.3F);
                if (i % 2 == 0) thorn(0, ny, nz + wide * 0.4F, 65, 2 * grown);
                y = ny;
                z = nz;
            }
            pose.translate(0, y, z);
            for (int jaw = -1; jaw <= 1; jaw += 2) {
                pose.pushPose();
                pose.mulPose(Axis.XP.rotationDegrees(-70 + jaw * 48 * (1 - snap)));
                box(BLOOM, 0, 1.4F, jaw * 0.35F, 2.6F, 2.8F, 0.6F);
                box(BLOOM_IN, 0, 1.3F, jaw * 0.08F, 2.2F, 2.4F, 0.2F);
                for (int tooth = -2; tooth <= 2; tooth++) {
                    thorn(tooth * 0.5F, 2.6F, jaw * 0.2F, -jaw * 55, 1.2F);
                }
                pose.popPose();
            }
            pose.popPose();
        }
        pose.popPose();
    }

    // A torrent of glowing acid from the mouth, splashing into boiling pools
    private void spray(Sandworm worm, float t) {
        Vec3 ahead = Vec3.directionFromRotation(0, worm.getYRot()), side = new Vec3(-ahead.z, 0, ahead.x);
        Vec3 mouth = worm.position().add(ahead.scale(9)).add(0, 20, 0);
        float flow = ease((t - 12) / 5) * (1 - ease((t - 34) / 6));
        for (int stream = 0; stream < 5; stream++) {
            Vec3 land = worm.position().add(ahead.scale(46 - (stream % 2) * 12))
                    .add(side.scale((stream - 2) * 9 + Mth.sin(t * 0.25F + stream) * 3));
            Vec3 last = mouth;
            for (int i = 1; i <= 14; i++) {
                double p = i / 14.0;
                Vec3 next = mouth.lerp(land, p).add(0, Math.sin(p * Math.PI) * 5, 0);
                float wide = (float) (1.2 + p * 2.2) * flow * (1 + 0.25F * Mth.sin(i * 1.7F - t * 1.9F));
                at(Vec3.ZERO.add(originX, originY, originZ));
                int normal = light;
                light = net.minecraft.client.renderer.LightTexture.FULL_BRIGHT;
                line(ACID, (float) (last.x - originX), (float) (last.y - originY), (float) (last.z - originZ),
                        (float) (next.x - originX), (float) (next.y - originY), (float) (next.z - originZ), wide);
                light = normal;
                pose.popPose();
                at(next.add(side.scale(Mth.sin(i * 5 + t) * wide * 0.8F)).add(0, Mth.cos(i * 3 + t) * wide * 0.7F, 0));
                glow(SLIME, 0, 0, 0, wide * 0.6F, wide * 0.6F, wide * 0.6F);
                pose.popPose();
                last = next;
            }
            at(land);
            float pool = 7 * ease((t - 14) / 10);
            glow(SLIME, 0, 0.15F + stream * 0.02F, 0, pool, 0.25F, pool);
            pose.mulPose(Axis.YP.rotationDegrees(45));
            glow(ACID, 0, 0.1F + stream * 0.02F, 0, pool * 0.9F, 0.2F, pool * 0.9F);
            for (int i = 0; i < 6; i++) { // bubbles
                float p = (t * 0.11F + i * 0.37F + stream) % 1;
                glow(SLIME, Mth.cos(i * 2.1F) * pool * 0.4F, p * 2.2F, Mth.sin(i * 2.1F) * pool * 0.4F,
                        1 - p, 1 - p, 1 - p);
            }
            pose.popPose();
        }
    }

    private void tail(float t) {
        float up = ease(t / 12) * (1 - ease((t - 32) / 8));
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(Sandworm.tailAngle(t)));
        for (int i = 0; i < 10; i++) {
            float width = 2.0F - i * 0.13F, y = -1.8F + 2.4F * up;
            box(HIDE, 0, y, 1.5F + i, width, width, 1.15F);
            box(VINE, 0, y, 2 + i, width * 1.12F, width * 1.12F, 0.18F);
            thorn(0, y + width * 0.45F, 1.5F + i, 0, 1.2F - i * 0.06F);
        }
        pose.translate(0, -1.8F + 2.4F * up, 11.2F);
        mace(0.9F);
        pose.popPose();
    }

    // A square beam from one point to another
    private void line(ResourceLocation texture, float ax, float ay, float az, float bx, float by, float bz, float thick) {
        org.joml.Vector3f along = new org.joml.Vector3f(bx - ax, by - ay, bz - az);
        float length = along.length();
        pose.pushPose();
        pose.translate((ax + bx) / 2, (ay + by) / 2, (az + bz) / 2);
        pose.mulPose(new org.joml.Quaternionf().rotationTo(new org.joml.Vector3f(0, 1, 0), along.normalize()));
        box(texture, 0, 0, 0, thick, length, thick);
        pose.popPose();
    }

    private static float ghost, shown; // the pale trail behind fresh damage, and the health last frame
    private static long barTime, struckAt;

    private static void bossBar(net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent.BossEventProgress event) {
        if (!event.getBossEvent().getName().getString().equals("The Bloom Worm")) return;
        event.setCanceled(true);
        event.setIncrement(56);
        var g = event.getGuiGraphics();
        var font = net.minecraft.client.Minecraft.getInstance().font;
        float health = event.getBossEvent().getProgress();
        long time = net.minecraft.Util.getMillis();
        if (health < shown - 0.001F) struckAt = time;
        shown = health;
        float passed = Math.min(time - barTime, 100) / 1000F;
        barTime = time;
        ghost = time - struckAt < 500 ? Math.max(ghost, health) : Math.max(health, ghost - passed * 0.35F);

        boolean angry = health < 0.5F, sporing = health < 0.4F;
        int centre = event.getX() + 91, top = event.getY() - 2;
        if (time - struckAt < 160) centre += (time / 30 & 1) == 0 ? 2 : -2; // it jolts when hit
        int full = 176, x = centre - full / 2, y = top + 18;
        int filled = Mth.ceil(full * health);
        int light = sporing ? 0xFFFFC040 : angry ? 0xFFFF6A30 : 0xFFE85A44;
        int dark = sporing ? 0xFF9A4206 : angry ? 0xFF8A0C14 : 0xFF6A1224;

        g.fill(x, y, x + full, y + 12, 0xFF1C0F0A);
        g.fill(x, y, x + Mth.ceil(full * ghost), y + 12, 0xFFFFE8AA);
        g.fillGradient(x, y, x + filled, y + 12, light, dark);
        g.fill(x, y + 1, x + filled, y + 2, 0x66FFFFFF); // wet shine
        for (int i = 3; i < filled - 3; i += 3) { // veins pulsing through it
            int vein = y + 6 + Math.round(Mth.sin(i * 0.11F - time / 260F) * 3);
            g.fill(x + i, vein, x + i + 3, vein + 1, 0x55200008);
        }
        if (filled > 8) {
            int glint = (int) (time / 10 % filled);
            g.fill(x + glint, y, x + Math.min(glint + 6, filled), y + 12, 0x44FFF0C0);
        }
        for (int i = 1; i < 8; i++) g.fill(x + i * 22, y, x + i * 22 + 1, y + 12, 0xB0140806);
        if (angry) { // a heartbeat, quicker as it weakens
            int beat = (int) (45 + 45 * Mth.sin(time / (sporing ? 90F : 150F)));
            g.fill(x, y, x + filled, y + 12, beat << 24 | 0xFFD060);
        }
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        g.blit(BAR, centre - 128, top, 0, 0, 256, 48, 256, 48);
        if (angry) { // embers rising off it
            for (int i = 0; i < 22; i++) {
                int px = x + (i * 41 + (int) (time / 90)) % full;
                int py = y + 12 - (int) ((time / 55 + i * 7) % 26);
                g.fill(px, py, px + 2, py + 2, sporing ? 0xCCFFB020 : 0xAAFF4A20);
            }
        }
        g.pose().pushPose();
        g.pose().translate(0, 0, 1);
        g.drawCenteredString(font, event.getBossEvent().getName().copy()
                .withStyle(net.minecraft.ChatFormatting.BOLD), centre, top, sporing ? 0xFFFFB848 : 0xFFFFECB0);
        g.drawCenteredString(font, sporing ? "SPORING" : angry ? "ENRAGED" : "Devourer of the dunes",
                centre, top + 38, angry ? light : 0xFFC8B088);
        g.pose().popPose();
    }

    private void box(ResourceLocation texture, float x, float y, float z, float w, float h, float d) {
        pose.pushPose();
        pose.translate(x, y, z);
        pose.scale(w, h, d);
        cube.render(pose, buffer.getBuffer(RenderType.entityCutoutNoCull(texture)), light, overlay, tint);
        pose.popPose();
    }

    private static float ease(float x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }
}
