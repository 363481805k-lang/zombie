package com.example.zombieevolution;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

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
            SAND = ResourceLocation.withDefaultNamespace("textures/block/sand.png");

    private final ModelPart cube; // one block, centred; every piece is this, stretched
    private PoseStack pose;
    private MultiBufferSource buffer;
    private int light, overlay;
    private static final float SIZE = 1.7F; // how big the whole beast is drawn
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
        return worm.level().getBrightness(net.minecraft.world.level.LightLayer.SKY, pos.above(14));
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

        if (worm.show >= 0) { // the cutscene's dive, from where the entity was put
            body(worm.showPath, worm.show, -worm.getYRot(), worm.tickCount + partial);
            return;
        }
        float[] spec = Sandworm.dive(state);
        if (worm.deathTime == 0) effects(worm, state, worm.stateTime + partial, worm.tickCount + partial);
        if (state == Sandworm.TUNNEL || state == Sandworm.MARK) return;
        if (spec != null && worm.deathTime == 0) {
            float time = worm.stateTime + partial;
            if (time >= spec[0]) {
                Vec3 a = worm.from(), way = worm.goal().subtract(a);
                WormPath path = Sandworm.path(a, worm.goal(), spec[2]);
                float s = (path.length() + WormPath.BODY) * Math.min(1, (time - spec[0]) / spec[1]);
                at(a);
                body(path, s, (float) Math.toDegrees(Math.atan2(way.x, way.z)), worm.tickCount + partial);
                pose.popPose();
                return;
            }
            if (worm.buried()) return; // still under the sand
        }

        float t = worm.stateTime + partial, age = worm.tickCount + partial;
        // where the head is (z forward, y up), how far it is sunk, how wide the petals are
        float z = 2 + Mth.sin(age * 0.05F), y = 7 + Mth.sin(age * 0.09F) * 0.5F, sink = 0, open = 30;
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
            y -= up * 2;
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
            z = 3 + 4 * dip - 2 * flick;
            y = 9 - 6 * dip + 2 * flick;
            open = 35 - 25 * dip + 35 * flick;
        } else if (state == Sandworm.SPORES) {
            float up = ease(t / 14) * (1 - ease((t - 26) / 10));
            z -= 2 * up;
            y += 3 * up;
            open = 30 + up * (15 + 8 * Mth.sin(age));
        } else if (state == Sandworm.SNARE) {
            float down = ease((t - 12) / 8) * (1 - ease((t - 24) / 8));
            z = Mth.lerp(down, z, 6);
            y = Mth.lerp(down, y, 2);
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

        // curve from under the sand (0), through the top of the arch (1), to the head (2)
        float z0 = -5, y0 = -3, z1 = -4, y1 = 11;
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
            pose.scale(SIZE, SIZE, SIZE);
            tail(t);
            pose.popPose();
        }
        super.render(worm, yaw, partial, poseStack, buffers, packedLight);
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
        int parts = 15;
        float gap = WormPath.BODY / parts;
        for (int i = parts; i >= 0; i--) {
            float[] p = path.at(s - i * gap);
            if (p[1] < -12) continue; // well under the sand
            pose.pushPose();
            pose.translate(0, p[1], p[0]);
            pose.mulPose(Axis.XP.rotation((float) Mth.atan2(p[2], p[3])));
            if (i == 0) {
                pose.scale(SIZE, SIZE, SIZE);
                head(12 + 8 * Mth.sin(age * 0.3F));
                crown(age);
            } else {
                float width = 5.0F - i * 0.19F + Mth.sin(age * 0.3F - i) * 0.12F;
                box(HIDE, 0, 0, 0, width, gap * 1.3F, width);
                pose.mulPose(Axis.YP.rotationDegrees(45));
                box(HIDE, 0, 0, 0, width * 0.98F, gap * 1.15F, width * 0.98F);
                box(VINE, 0, gap * 0.45F, 0, width * 1.12F, 0.3F, width * 1.12F);
                pose.mulPose(Axis.YP.rotationDegrees(-45));
                thorn(0, 0, -width * 0.5F, -90, 1.9F - i * 0.07F);
                thorn(0, 0, width * 0.46F, 90, 0.9F);
                pose.scale(SIZE, SIZE, SIZE);
                growths(i, width / SIZE, gap / SIZE, age);
                if (i == parts) { // the tail ends in a barbed bud
                    pose.translate(0, -1.2F, 0);
                    mace(0.8F);
                }
            }
            pose.popPose();
        }
        pose.popPose();
    }

    // ---- attack models ----

    private void effects(Sandworm worm, int state, float t, float age) {
        float[] spec = Sandworm.dive(state);
        if (spec != null) {
            Vec3 goal = worm.goal();
            WormPath path = Sandworm.path(worm.from(), goal, spec[2]);
            float impact = spec[0] + spec[1] * path.length() / (path.length() + WormPath.BODY);
            if (t < impact) telegraph(goal, spec[3], t / impact, age);
            else shockwave(goal, spec[3], t - impact);
            if (t >= spec[0]) shockwave(worm.from(), 5, t - spec[0]);
        } else if (state == Sandworm.MARK) {
            telegraph(worm.goal(), Sandworm.CIRCLE + 1, t / 60, age);
        } else if (state == Sandworm.TUNNEL) { // a ring of barbs ploughing through the sand
            at(worm.position());
            for (int i = 0; i < 7; i++) {
                float a = age * 0.25F + i * 0.9F, r = 1.2F + i % 3;
                thorn(Mth.cos(a) * r, -0.3F + Mth.sin(age * 0.5F + i) * 0.4F, Mth.sin(a) * r, 0, 2.2F);
            }
            pose.popPose();
        } else if (state == Sandworm.ERUPT) {
            shockwave(worm.position(), 9, t - 3);
        } else if (state == Sandworm.REST) {
            sandThrow(worm, t, age);
        } else if (state == Sandworm.SPRAY) {
            if (t >= 12 && t <= 40) spray(worm, t);
        } else if (state == Sandworm.SPORES) {
            for (int i = 0; i < 8 && t < 34; i++) {
                float a = age * 0.12F + i * 0.785F, r = 6 + t * 0.15F;
                at(worm.position().add(Mth.cos(a) * r, 5 + t * 0.25F + Mth.sin(age * 0.2F + i) * 1.5F, Mth.sin(a) * r));
                pod(0.5F + Math.min(t, 20) / 20F, age * 6 + i * 40);
                pose.popPose();
            }
        } else if (state == Sandworm.SNARE) {
            for (Vec3 mark : worm.marks()) {
                if (t < 20) telegraph(mark, 3, t / 20, age);
                else if (t < 34) snare(mark, ease((t - 19) / 4) * (1 - ease((t - 28) / 6)), ease((t - 22) / 3));
            }
        } else if (state == Sandworm.MORTAR) {
            Vec3 mouth = worm.position().add(0, 13, 0);
            for (Vec3 mark : worm.marks()) {
                if (t < 30) {
                    telegraph(mark, 4, t / 30, age);
                    double p = t / 30;
                    at(mouth.lerp(mark, p).add(0, Math.sin(p * Math.PI) * 14, 0));
                    pod(1.4F, age * 14);
                    pose.popPose();
                } else {
                    shockwave(mark, 4, t - 30);
                }
            }
        }
    }

    // Clods arcing out to each mark, then a column of sand and barbs bursting up there
    private void sandThrow(Sandworm worm, float t, float age) {
        if (t < Sandworm.AIM) return;
        float cycle = t % Sandworm.THROW, since = (t - Sandworm.BURST) % Sandworm.THROW;
        Vec3 mouth = worm.position().add(Vec3.directionFromRotation(0, worm.getYRot()).scale(6)).add(0, 12, 0);
        for (Vec3 mark : worm.marks()) {
            if (cycle >= Sandworm.AIM && cycle < Sandworm.BURST) {
                float p = (cycle - Sandworm.AIM) / (Sandworm.BURST - Sandworm.AIM);
                telegraph(mark, 3, p, age);
                for (int i = 0; i < 6; i++) { // a clod trailing grit
                    float q = p - i * 0.045F;
                    if (q < 0) continue;
                    at(mouth.lerp(mark, q).add(0, Math.sin(q * Math.PI) * 9, 0));
                    pose.mulPose(Axis.YP.rotationDegrees(age * 25 + i * 50));
                    pose.mulPose(Axis.XP.rotationDegrees(age * 18 + i * 70));
                    float size = 1.5F - i * 0.2F;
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
                shockwave(mark, 3.5F, since);
            }
        }
    }

    // A turning crown of barbs round the target, with inner petals closing in as the blow arrives
    private void telegraph(Vec3 where, float radius, float progress, float age) {
        at(where);
        int count = (int) (radius * 3);
        for (int i = 0; i < count; i++) {
            float a = age * 0.04F + i * Mth.TWO_PI / count;
            thorn(Mth.cos(a) * radius, 0, Mth.sin(a) * radius, 0, 0.9F + 0.5F * progress);
        }
        float inner = radius * (1 - Mth.clamp(progress, 0, 1));
        for (int i = 0; i < 12; i++) {
            float a = -age * 0.1F + i * Mth.TWO_PI / 12;
            box(i % 2 == 0 ? BLOOM : BLOOM_EDGE, Mth.cos(a) * inner, 0.15F, Mth.sin(a) * inner, 0.9F, 0.15F, 0.9F);
        }
        pose.popPose();
    }

    // Two rings of giant thorns bursting outward from an impact, then sinking away
    private void shockwave(Vec3 where, float radius, float t) {
        if (t < 0 || t > 22) return;
        at(where);
        for (int ring = 0; ring < 2; ring++) {
            float local = t - ring * 3;
            if (local < 0) continue;
            float out = radius * (0.45F + 0.55F * ring) * ease(local / 5);
            float up = ease(local / 4) * (1 - ease((local - 10) / 9));
            int count = 12 + ring * 8;
            for (int i = 0; i < count; i++) {
                float a = i * Mth.TWO_PI / count + ring * 0.2F;
                pose.pushPose();
                pose.translate(Mth.cos(a) * out, 0, Mth.sin(a) * out);
                pose.mulPose(Axis.YP.rotation(-a));
                pose.mulPose(Axis.ZP.rotationDegrees(-28)); // leaning away from the blast
                thorn(0, 0, 0, 0, up * (i % 2 == 0 ? 4.2F : 2.6F));
                pose.popPose();
            }
        }
        pose.popPose();
    }

    // A square thorn in three steps, pointing up, or tipped about x
    private void thorn(float x, float y, float z, float tip, float length) {
        if (length < 0.05F) return;
        pose.pushPose();
        pose.translate(x, y, z);
        pose.mulPose(Axis.XP.rotationDegrees(tip));
        float thick = length * 0.24F;
        box(VINE, 0, length * 0.2F, 0, thick, length * 0.4F, thick);
        box(STALK, 0, length * 0.55F, 0, thick * 0.65F, length * 0.35F, thick * 0.65F);
        box(TOOTH, 0, length * 0.85F, 0, thick * 0.35F, length * 0.3F, thick * 0.35F);
        pose.popPose();
    }

    // A swollen seed bomb: glowing core, petals wrapped round it and barbs sticking out
    private void pod(float size, float spin) {
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(spin));
        pose.mulPose(Axis.XP.rotationDegrees(spin * 0.7F));
        pose.scale(size, size, size);
        box(YELLOW, 0, 0, 0, 1.1F, 1.1F, 1.1F);
        pose.mulPose(Axis.YP.rotationDegrees(45));
        box(CLUB, 0, 0, 0, 1.0F, 1.3F, 1.0F);
        for (int i = 0; i < 4; i++) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(i * 90));
            box(BLOOM, 0, -0.2F, 0.75F, 0.8F, 1.1F, 0.18F);
            thorn(0, 0.2F, 0.7F, 70, 1.1F);
            pose.popPose();
        }
        thorn(0, 0.6F, 0, 0, 1.0F);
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

    // A thorned vine as thick as a man, rearing out of the ground and snapping shut with a toothed bud
    private void snare(Vec3 where, float grown, float snap) {
        if (grown <= 0) return;
        at(where);
        for (int side = 0; side < 3; side++) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(side * 120));
            float x = 0, y = 0, z = 2.4F;
            for (int i = 1; i <= 7; i++) {
                float ny = i * 0.95F * grown, nz = 2.4F - 2.2F * (i / 7F) * (i / 7F) * (0.4F + 0.6F * snap)
                        + Mth.sin(i / 7F * Mth.PI) * 0.9F;
                line(VINE, x, y, z, x, ny, nz, 0.8F - i * 0.07F);
                thorn(0, ny, nz + 0.3F, 65, 0.9F * grown);
                y = ny;
                z = nz;
            }
            box(BLOOM, x, y, z, 1.1F, 0.8F, 1.1F);
            for (int tooth = -1; tooth <= 1; tooth++) {
                thorn(tooth * 0.35F, y, z - 0.5F, -110 + 40 * snap, 0.8F);
            }
            pose.popPose();
        }
        pose.popPose();
    }

    // Barbed seed globs streaming out of the mouth in a widening cone
    private void spray(Sandworm worm, float t) {
        Vec3 ahead = Vec3.directionFromRotation(0, worm.getYRot()), side = new Vec3(-ahead.z, 0, ahead.x);
        Vec3 mouth = worm.position().add(ahead.scale(5)).add(0, 10, 0);
        for (int i = 0; i < 26; i++) {
            float p = ((t * 0.09F + i * 0.618F) % 1);
            float wide = Mth.sin(i * 12.9F) * 6 * p, high = Mth.cos(i * 7.3F) * 2 * p;
            at(mouth.add(ahead.scale(p * 22)).add(side.scale(wide)).add(0, -9 * p * p + high, 0));
            pod(0.35F + p * 0.45F, t * 20 + i * 30);
            pose.popPose();
        }
    }

    // +y points out of the mouth: a great blossom whose heart is a ring of fangs
    private void head(float open) {
        box(VINE, 0, -0.2F, 0, 3.2F, 1.0F, 3.2F);
        box(BLOOM_IN, 0, 0.5F, 0, 2.7F, 0.3F, 2.7F);
        box(THROAT, 0, 0.68F, 0, 1.9F, 0.12F, 1.9F);
        fangs(16, 1.1F, 0.85F, -28);
        fangs(12, 0.75F, 0.55F, -12);
        for (int i = 0; i < 6; i++) {
            // green sepals behind, wide outer petals, then the fleshy inner ones that work as lips
            petal(i * 60 + 30, open - 14, 0.1F, VINE, VINE, new float[] {0.9F, 1.2F, 0.6F, 0.2F}, false);
            petal(i * 60, open, 0.45F, BLOOM, BLOOM_EDGE, new float[] {1.5F, 2.5F, 3.0F, 2.6F, 1.7F, 0.7F}, false);
            petal(i * 60 + 30, open + 14, 0.75F, BLOOM_IN, BLOOM, new float[] {1.0F, 1.4F, 1.1F, 0.5F}, true);
            stamen(i * 60 + 12, open);
        }
    }

    private void fangs(int count, float radius, float length, float lean) {
        for (int i = 0; i < count; i++) {
            pose.pushPose();
            pose.mulPose(Axis.YP.rotationDegrees(i * 360F / count));
            pose.translate(0, 0.75F, radius);
            pose.mulPose(Axis.XP.rotationDegrees(lean));
            box(TOOTH, 0, length * 0.3F, 0, 0.15F, length, 0.15F);
            box(TOOTH, 0, length * 0.9F, 0, 0.08F, length * 0.35F, 0.08F);
            pose.popPose();
        }
    }

    // Built in short lengths that curl, so it cups like a real petal
    private void petal(float turn, float open, float height, ResourceLocation face, ResourceLocation tip,
            float[] widths, boolean toothed) {
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(turn));
        pose.translate(0, height, 1.1F);
        pose.mulPose(Axis.XP.rotationDegrees(-open));
        for (int i = 0; i < widths.length; i++) {
            if (i > 2) pose.mulPose(Axis.XP.rotationDegrees(9)); // the tips fold back
            box(i >= widths.length - 2 ? tip : face, 0, 0, 0.32F, widths[i], 0.18F, 0.68F);
            if (toothed) {
                for (float side : new float[] {-0.45F, 0.45F}) {
                    box(TOOTH, side * widths[i], 0.28F, 0.32F, 0.1F, 0.4F, 0.1F);
                }
            }
            pose.translate(0, 0, 0.62F);
        }
        pose.popPose();
    }

    private void stamen(float turn, float open) {
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(turn));
        float lift = (float) Math.toRadians(open + 25);
        float out = 1.2F + Mth.cos(lift) * 1.5F, up = 0.6F + Mth.sin(lift) * 1.5F;
        line(BLOOM_EDGE, 0, 0.6F, 1.2F, 0, up, out, 0.08F);
        box(YELLOW, 0, up, out, 0.26F, 0.26F, 0.26F);
        pose.popPose();
    }

    // Four vines wind up the body, cordyceps burst from the back, and a flower here and there
    private void growths(int i, float width, float length, float age) {
        for (int v = 0; v < 4; v++) {
            float a = i * 0.75F + v * 1.571F, b = a + 0.75F, r = width * 0.76F;
            line(VINE, Mth.cos(a) * r, -length * 0.4F, Mth.sin(a) * r,
                    Mth.cos(b) * r, length * 0.4F, Mth.sin(b) * r, 0.32F);
            if ((i + v) % 2 == 0) box(VINE, Mth.cos(a) * r * 1.08F, 0, Mth.sin(a) * r * 1.08F, 0.8F, 0.16F, 0.6F);
        }
        float sway = Mth.sin(age * 0.08F + i) * 0.15F;
        if (i % 2 == 1) {
            float side = (i % 4 == 1 ? 1 : -1) * width * 0.3F;
            stalk(side, 0, -width * 0.5F, side * 1.4F + sway, 0.4F, -width * 0.5F - 1.1F - (i % 3) * 0.4F);
            stalk(side * 0.4F, 0.2F, -width * 0.5F, side * 0.2F, 0.7F + sway, -width * 0.5F - 0.7F);
        }
        if (i % 4 == 2) flower((i % 8 == 2 ? 1 : -1) * width * 0.84F, 0, -width * 0.25F);
        if (i % 3 == 0) { // loose hanging strand
            float x = (i % 2 == 0 ? 1 : -1) * width * 0.6F;
            line(VINE, x, 0, 0.3F, x * 1.1F + sway, -0.8F, 2.1F, 0.16F);
        }
    }

    private void stalk(float x, float y, float z, float tx, float ty, float tz) {
        float mx = (x + tx) / 2, my = (y + ty) / 2 + 0.35F, mz = (z + tz) / 2;
        line(STALK, x, y, z, mx, my, mz, 0.24F);
        line(STALK, mx, my, mz, tx, ty, tz, 0.17F);
        line(CLUB, tx, ty, tz, tx + (tx - mx) * 0.6F, ty + (ty - my) * 0.6F, tz + (tz - mz) * 0.6F, 0.4F);
    }

    private void flower(float x, float y, float z) {
        for (int p = 0; p < 4; p++) {
            box(PETAL, x + (p < 2 ? (p * 2 - 1) * 0.28F : 0), y + (p >= 2 ? (p * 2 - 5) * 0.28F : 0), z,
                    0.34F, 0.34F, 0.14F);
        }
        box(YELLOW, x, y, z, 0.24F, 0.24F, 0.3F);
    }

    // The fungus has taken the head: a fan of tall stalks behind the petals
    private void crown(float age) {
        for (int i = 0; i < 7; i++) {
            float a = (float) Math.PI * (1.1F + i * 0.133F), sway = Mth.sin(age * 0.07F + i * 2) * 0.2F;
            float tall = i % 2 == 0 ? 3.4F : 2.5F;
            stalk(Mth.cos(a) * 1.5F, -0.2F, Mth.sin(a) * 1.5F,
                    Mth.cos(a) * tall + sway, -0.6F + (i % 3) * 0.3F, Mth.sin(a) * tall);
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

    private static void bossBar(net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent.BossEventProgress event) {
        if (!event.getBossEvent().getName().getString().equals("The Bloom Worm")) return;
        event.setCanceled(true);
        event.setIncrement(44);
        var g = event.getGuiGraphics();
        var font = net.minecraft.client.Minecraft.getInstance().font;
        int x = event.getX(), y = event.getY() + 6, full = 182;
        float health = event.getBossEvent().getProgress();
        int filled = (int) (full * health);
        boolean sporing = health < 0.4F;
        long time = net.minecraft.Util.getMillis();
        g.fill(x, y, x + full, y + 8, 0xFF1C0F0A);
        g.fillGradient(x, y, x + filled, y + 8, sporing ? 0xFFFFB238 : 0xFFD8512E, sporing ? 0xFFB2500E : 0xFF6E1420);
        if (filled > 6) { // a glint running along the health
            int glint = (int) (time / 12 % filled);
            g.fill(x + glint, y, x + Math.min(glint + 4, filled), y + 8, 0x55FFF0C0);
        }
        g.blit(BAR, x - 22, y - 20, 0, 0, 226, 44, 226, 44);
        if (sporing) { // spores drifting off the bar
            for (int i = 0; i < 18; i++) {
                int px = x + (i * 41 + (int) (time / 90)) % full;
                int py = y + 6 - (int) ((time / 60 + i * 7) % 18);
                g.fill(px, py, px + 2, py + 2, 0xCCFF9A20);
            }
        }
        g.pose().pushPose();
        g.pose().translate(0, 0, 1);
        g.drawCenteredString(font, event.getBossEvent().getName(), x + full / 2, y - 15, sporing ? 0xFFFFB848 : 0xFFE6F08C);
        g.pose().popPose();
    }

    private void box(ResourceLocation texture, float x, float y, float z, float w, float h, float d) {
        pose.pushPose();
        pose.translate(x, y, z);
        pose.scale(w, h, d);
        cube.render(pose, buffer.getBuffer(RenderType.entityCutoutNoCull(texture)), light, overlay);
        pose.popPose();
    }

    private static float ease(float x) {
        x = Mth.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }
}
