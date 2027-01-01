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
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

// An arching segmented body ending in a six petalled, toothed mouth
class SandwormRenderer extends EntityRenderer<Sandworm> {
    private static final ResourceLocation HIDE = texture("hide"), MOUTH = texture("mouth"),
            TOOTH = texture("tooth"), THROAT = texture("throat"), STALK = texture("stalk"), CLUB = texture("club"),
            VINE = texture("vine"), PETAL = texture("petal"), YELLOW = texture("yellow"), BAR = texture("bar"),
            BLOOM = texture("bloom"), BLOOM_EDGE = texture("bloom_edge"), BLOOM_IN = texture("bloom_in");

    private final ModelPart cube; // one block, centred; every piece is this, stretched
    private PoseStack pose;
    private MultiBufferSource buffer;
    private int light, overlay;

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

    // The body reaches far outside the hitbox
    @Override
    public boolean shouldRender(Sandworm worm, Frustum frustum, double x, double y, double z) {
        return true;
    }

    @Override
    public void render(Sandworm worm, float yaw, float partial, PoseStack poseStack, MultiBufferSource buffers,
            int packedLight) {
        int state = worm.state();
        if (worm.show < 0 && (state == Sandworm.TUNNEL || state == Sandworm.MARK || state == Sandworm.CINEMA)) return;
        pose = poseStack;
        buffer = buffers;
        light = packedLight;
        overlay = OverlayTexture.pack(OverlayTexture.u(0),
                OverlayTexture.v(worm.hurtTime > 0 || worm.deathTime > 0));

        if (worm.show >= 0) {
            leaping(worm, partial);
            return;
        }

        float t = worm.stateTime + partial, age = worm.tickCount + partial;
        // where the head is (z forward, y up), how far it is sunk, how wide the petals are
        float z = 2 + Mth.sin(age * 0.05F), y = 7 + Mth.sin(age * 0.09F) * 0.5F, sink = 0, open = 30;
        if (state == Sandworm.EMERGE) {
            sink = 14 * (1 - ease(t / 45));
        } else if (state == Sandworm.LUNGE) {
            float back = ease(t / 14), hit = ease((t - 16) / 6), rest = ease((t - 30) / 14);
            z = Mth.lerp(rest, Mth.lerp(hit, Mth.lerp(back, z, -1), 10), 2);
            y = Mth.lerp(rest, Mth.lerp(hit, Mth.lerp(back, y, 9.5F), 2), 7);
            open = Mth.lerp(back, 30, 5);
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
        if (state == Sandworm.LAUNCH || state == Sandworm.AMBUSH) {
            z = 8;
            y = 7;
            open = 0;
        } else if (state == Sandworm.LEAP) {
            float coil = ease(t / 8), out = ease((t - 8) / 8), rest = ease((t - 24) / 10);
            z = Mth.lerp(rest, Mth.lerp(out, Mth.lerp(coil, z, -1), 7), 2);
            y = Mth.lerp(rest, Mth.lerp(out, Mth.lerp(coil, y, 4), 7), 7);
            open = 30 - 30 * out * (1 - rest);
        } else if (state == Sandworm.CHARGE) {
            float low = ease(t / 14) * (1 - ease((t - 34) / 8));
            z = Mth.lerp(low, z, 8);
            y = Mth.lerp(low, y, 2.5F);
            open = 30 - 20 * low;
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
        pose.translate(0, -sink, 0);
        pose.mulPose(Axis.YP.rotationDegrees(-Mth.rotLerp(partial, worm.yBodyRotO, worm.yBodyRot)));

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
            tail(t);
            pose.popPose();
        }
        super.render(worm, yaw, partial, poseStack, buffers, packedLight);
    }

    // The whole length of it, porpoising in and out of the sand, for the entrance
    private void leaping(Sandworm worm, float partial) {
        float age = worm.tickCount + partial;
        float front = worm.show;
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-worm.getYRot()));
        for (int i = 44; i >= 0; i--) {
            float u = front - i * 1.1F;
            if (u < 0) continue;
            float width = 3.3F - i * 0.05F;
            pose.pushPose();
            pose.translate(0, arc(u), u);
            pose.mulPose(Axis.XP.rotation((float) Mth.atan2(1, slope(u))));
            if (i > 0) {
                box(HIDE, 0, 0, 0, width, 1.6F, width);
                pose.mulPose(Axis.YP.rotationDegrees(45));
                box(HIDE, 0, 0, 0, width * 0.98F, 1.4F, width * 0.98F);
                pose.mulPose(Axis.YP.rotationDegrees(-45));
                growths(i, width, 1.6F, age);
            } else {
                head(20);
                crown(age);
            }
            pose.popPose();
        }
        pose.popPose();
    }

    static float arc(float u) {
        return 18 * Mth.sin(u * (float) Math.PI / 30) - 3;
    }

    private static float slope(float u) {
        return 0.6F * (float) Math.PI * Mth.cos(u * (float) Math.PI / 30);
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
        for (int i = 0; i < 9; i++) {
            float width = 1.8F - i * 0.16F;
            box(HIDE, 0, -1.5F + 2.1F * up, 2 + i, width, width, 1.15F);
            if (i % 3 == 1) stalk(0, -1.5F + 2.1F * up, 2 + i, 0.4F, -0.2F + 2.1F * up, 2.3F + i);
            line(VINE, (i % 2 == 0 ? 1 : -1) * width * 0.6F, -1.5F + 2.1F * up, 1.5F + i,
                    (i % 2 == 0 ? -1 : 1) * width * 0.6F, -1.5F + 2.1F * up + width * 0.5F, 2.5F + i, 0.18F);
        }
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
        if (!event.getBossEvent().getName().getString().equals("The Overgrown Worm")) return;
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
