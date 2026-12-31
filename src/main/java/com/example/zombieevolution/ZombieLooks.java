package com.example.zombieevolution;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.ZombieModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.ZombieRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = ZombieEvolution.MODID, dist = Dist.CLIENT)
public class ZombieLooks {
    public ZombieLooks(IEventBus modBus) {
        modBus.addListener(this::addLayers);
        NeoForge.EVENT_BUS.addListener(this::distort);
        NeoForge.EVENT_BUS.addListener(this::endAnimation);
    }

    // The server syncs the health boost, so the stage can be read from it
    static int stage(LivingEntity zombie) {
        AttributeInstance health = zombie.getAttribute(Attributes.MAX_HEALTH);
        if (health == null) return 0;
        AttributeModifier boost = health.getModifier(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "health"));
        return boost == null ? 0 : (int) Math.min(10, Math.round((boost.amount() + 0.40) / 0.20));
    }

    static int variant(LivingEntity zombie) {
        AttributeInstance armor = zombie.getAttribute(Attributes.ARMOR);
        if (armor == null) return 0;
        AttributeModifier tag = armor.getModifier(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "variant"));
        return tag == null ? 0 : (int) Math.round(tag.amount() * 1000);
    }

    // 0 = none, 1 = right arm hangs, 2 = left arm hangs
    static int hanging(Zombie zombie) {
        if (zombie.getType() != EntityType.ZOMBIE || zombie.isBaby() || stage(zombie) < 3) return 0;
        return variant(zombie) % 3;
    }

    // Multiplies on top of the stage distortion
    private static void shape(HumanoidModel<?> m, int variant) {
        switch (variant) {
            case 1 -> { stretch(m.body, 1.4F, 1); stretch(m.rightArm, 1.3F, 1.1F); stretch(m.leftArm, 1.3F, 1.1F); } // brute
            case 2 -> { stretch(m.rightArm, 0.7F, 1.4F); stretch(m.leftArm, 0.7F, 1.4F); stretch(m.head, 0.85F, 1.2F); } // stalker
            case 3 -> { stretch(m.body, 1.6F, 1); stretch(m.head, 0.8F, 0.8F); } // bloated
            case 4 -> { stretch(m.head, 1.35F, 1.2F); stretch(m.body, 0.8F, 1); } // big head
            case 5 -> { stretch(m.rightLeg, 1.4F, 1); stretch(m.leftLeg, 0.7F, 1); } // uneven legs
            default -> { }
        }
        m.hat.xScale = m.head.xScale;
        m.hat.yScale = m.head.yScale;
        m.hat.zScale = m.head.zScale;
    }

    private static void stretch(ModelPart part, float width, float length) {
        part.xScale *= width;
        part.zScale *= width;
        part.yScale *= length;
    }

    private ZombieRenderer zombieRenderer;

    // Three movement styles: staggering, hunched lurching and violent twitching
    private void animate(RenderLivingEvent.Pre<?, ?> event, HumanoidModel<?> model, Zombie zombie) {
        float time = zombie.tickCount + event.getPartialTick() + zombie.getId() * 7;
        PoseStack pose = event.getPoseStack();
        float yaw = Mth.rotLerp(event.getPartialTick(), zombie.yBodyRotO, zombie.yBodyRot);
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-yaw)); // tilt relative to where it faces
        switch (Math.floorMod(zombie.getUUID().hashCode(), 3)) {
            case 0 -> {
                pose.mulPose(Axis.ZP.rotationDegrees(Mth.sin(time * 0.15F) * 9));
                model.head.zRot = 0.5F;
            }
            case 1 -> {
                pose.mulPose(Axis.XP.rotationDegrees(16 + Mth.sin(time * 0.3F) * 7));
                model.head.zRot = Mth.sin(time * 0.1F) * 0.3F;
            }
            default -> {
                boolean spasm = time % 40 < 8;
                if (spasm) pose.mulPose(Axis.ZP.rotationDegrees(Mth.sin(time * 2.5F) * 7));
                model.head.zRot = spasm ? Mth.sin(time * 3) * 0.7F : -0.35F;
            }
        }
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        model.hat.zRot = model.head.zRot;
        animating.add(zombie.getId());
    }

    private final java.util.Set<Integer> animating = new java.util.HashSet<>();

    private void endAnimation(RenderLivingEvent.Post<?, ?> event) {
        if (animating.remove(event.getEntity().getId())) event.getPoseStack().popPose();
    }

    private void addLayers(EntityRenderersEvent.AddLayers event) {
        ZombieRenderer renderer = event.getRenderer(EntityType.ZOMBIE);
        if (renderer != null) {
            zombieRenderer = renderer;
            renderer.addLayer(new Growths(renderer));
        }
    }

    // Lopsided body: swollen head, one huge arm, one withered arm
    private void distort(RenderLivingEvent.Pre<?, ?> event) {
        if (!(event.getEntity() instanceof Zombie zombie)) return;
        if (!(event.getRenderer().getModel() instanceof HumanoidModel<?> model)) return;
        float s = stage(zombie) / 10.0F;
        scale(model.head, 1 + 0.5F * s, 1 + 0.25F * s);
        scale(model.hat, 1 + 0.5F * s, 1 + 0.25F * s);
        scale(model.body, 1 + 0.35F * s, 1);
        scale(model.rightArm, 1 + 1.0F * s, 1 + 0.4F * s);
        scale(model.leftArm, 1 - 0.35F * s, 1 + 0.15F * s);

        scale(model.rightLeg, 1, 1);
        scale(model.leftLeg, 1, 1);
        shape(model, variant(zombie));

        // Seeded by the zombie's unique ID, so each one always looks the same
        java.util.Random r = new java.util.Random(zombie.getUUID().getLeastSignificantBits());
        for (ModelPart part : new ModelPart[] {model.head, model.body, model.rightArm,
                model.leftArm, model.rightLeg, model.leftLeg}) {
            stretch(part, 0.8F + r.nextFloat() * 0.45F, 0.85F + r.nextFloat() * 0.3F);
        }
        model.hat.xScale = model.head.xScale;
        model.hat.yScale = model.head.yScale;
        model.hat.zScale = model.head.zScale;

        // Set every time because all zombies share one model
        int hang = zombie.deathTime > 0 ? 0 : hanging(zombie);
        model.rightArm.visible = hang != 1;
        model.leftArm.visible = hang != 2;

        // Fade body warping in over the first 50 days
        float k = Math.min(1.0F, stage(zombie) / 5.0F);
        for (ModelPart part : new ModelPart[] {model.head, model.hat, model.body, model.rightArm,
                model.leftArm, model.rightLeg, model.leftLeg}) {
            part.xScale = 1 + (part.xScale - 1) * k;
            part.yScale = 1 + (part.yScale - 1) * k;
            part.zScale = 1 + (part.zScale - 1) * k;
        }
        model.head.zRot = 0; // shared model, so reset each time
        if (zombie.deathTime == 0 && stage(zombie) > 0) animate(event, model, zombie);

        if (zombie.deathTime > 0 && !zombie.isBaby()) {
            event.setCanceled(true); // replace the normal death with the split
            split(event, event.getRenderer(), model, zombie);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends LivingEntity> ResourceLocation skin(LivingEntityRenderer<T, ?> renderer,
                                                                 LivingEntity entity) {
        return renderer.getTextureLocation((T) entity);
    }

    private static ResourceLocation own(String name) {
        return ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "textures/" + name + ".png");
    }

    private void split(RenderLivingEvent.Pre<?, ?> event, LivingEntityRenderer<?, ?> renderer,
                       HumanoidModel<?> model, Zombie zombie) {
        PoseStack pose = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        float partial = event.getPartialTick();
        float fall = Math.min(1.0F, (zombie.deathTime + partial) / 14.0F);
        ResourceLocation skin = skin(renderer, zombie);
        ModelPart[] upper = {model.head, model.body, model.rightArm, model.leftArm};
        ModelPart[] lower = {model.rightLeg, model.leftLeg};

        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(180 - Mth.rotLerp(partial, zombie.yBodyRotO, zombie.yBodyRot)));
        pose.scale(-1, -1, 1);
        pose.translate(0, -1.501F, 0);

        // Top half tips backward and drops to the ground
        pose.pushPose();
        pose.translate(0, 0.75F + 0.6F * fall, 0.6F * fall);
        pose.mulPose(Axis.XP.rotationDegrees(-85 * fall));
        pose.translate(0, -0.75F, 0);
        halfBody(pose, buffers, light, skin, upper, stage(zombie) > 0);
        guts(pose, buffers, light, model.body, 12, 1); // spine hanging out below
        pose.popPose();

        // Legs topple forward
        pose.pushPose();
        pose.translate(0, 1.5F, 0);
        pose.mulPose(Axis.XP.rotationDegrees(70 * fall * fall));
        pose.translate(0, -1.5F, 0);
        halfBody(pose, buffers, light, skin, lower, stage(zombie) > 0);
        model.body.resetPose();
        guts(pose, buffers, light, model.body, 11, -1); // spine sticking up
        pose.popPose();

        pose.popPose();
    }

    private static void halfBody(PoseStack pose, MultiBufferSource buffers, int light,
                                 ResourceLocation skin, ModelPart[] parts, boolean torn) {
        for (ResourceLocation texture : new ResourceLocation[] {skin, torn ? own("torn") : skin}) {
            VertexConsumer buffer = buffers.getBuffer(RenderType.entityTranslucent(texture));
            for (ModelPart part : parts) {
                part.resetPose();
                part.render(pose, buffer, light, OverlayTexture.NO_OVERLAY);
            }
        }
    }

    // Vertebrae with ribs stubs and dangling veins; direction 1 is down, -1 is up
    private static void guts(PoseStack pose, MultiBufferSource buffers, int light,
                             ModelPart body, int start, int direction) {
        int none = OverlayTexture.NO_OVERLAY;
        VertexConsumer bone = buffers.getBuffer(RenderType.entityCutoutNoCull(own("bone")));
        for (int i = 0; i < 4; i++) {
            float y = start + direction * i * 1.5F;
            lump(pose, bone, light, none, body, -1, y, -1, 2);
            spike(pose, bone, light, none, body, -0.5F, y + 0.5F, 1, 2);
        }
        VertexConsumer vein = buffers.getBuffer(RenderType.entityCutoutNoCull(own("vein")));
        float[] xs = {-3.5F, -2.2F, 1.4F, 2.8F};
        for (int i = 0; i < xs.length; i++) {
            for (int k = 0; k < 4 + i % 2; k++) {
                float wiggle = (k % 2) * 0.5F;
                draw(pose, vein, light, none, body, CubeListBuilder.create().texOffs(0, 0)
                        .addBox(xs[i] + wiggle, start + direction * k, (i % 2) - 0.5F, 0.6F, 1.2F, 0.6F));
            }
        }
    }

    private static void scale(ModelPart part, float width, float length) {
        part.xScale = width;
        part.zScale = width;
        part.yScale = length;
    }

    private static void lump(PoseStack pose, VertexConsumer buffer, int light, int overlay,
                             ModelPart parent, float x, float y, float z, int size) {
        draw(pose, buffer, light, overlay, parent,
                CubeListBuilder.create().texOffs(0, 0).addBox(x, y, z, size, size, size));
    }

    private static void spike(PoseStack pose, VertexConsumer buffer, int light, int overlay,
                              ModelPart parent, float x, float y, float z, int length) {
        draw(pose, buffer, light, overlay, parent,
                CubeListBuilder.create().texOffs(0, 0).addBox(x, y, z, 1, 1, length));
    }

    private static void box(PoseStack pose, VertexConsumer buffer, int light, int overlay, ModelPart parent,
                            float x, float y, float z, float width, float height, float depth) {
        draw(pose, buffer, light, overlay, parent,
                CubeListBuilder.create().texOffs(0, 0).addBox(x, y, z, width, height, depth));
    }

    private static void draw(PoseStack pose, VertexConsumer buffer, int light, int overlay,
                             ModelPart parent, CubeListBuilder cube) {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("growth", cube, PartPose.ZERO);
        pose.pushPose();
        parent.translateAndRotate(pose);
        LayerDefinition.create(mesh, 16, 16).bakeRoot().render(pose, buffer, light, overlay);
        pose.popPose();
    }

    // Wounds, rot and (from day 50) red eyes
    private class Growths extends RenderLayer<Zombie, ZombieModel<Zombie>> {
        Growths(RenderLayerParent<Zombie, ZombieModel<Zombie>> parent) {
            super(parent);
        }

        // An arm hanging low on an exposed bone, swinging loosely
        private void dangle(PoseStack pose, MultiBufferSource buffers, int light, Zombie zombie,
                            ModelPart arm, int side, float age) {
            float x = arm.x, y = arm.y, z = arm.z, rx = arm.xRot, ry = arm.yRot, rz = arm.zRot;
            arm.visible = true;
            arm.xRot = 0;
            arm.yRot = 0;
            arm.zRot = 0;
            spike(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(own("bone"))), light,
                    OverlayTexture.NO_OVERLAY, arm, side * 0.5F - 0.5F, -1, -0.5F, 1);
            draw(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(own("bone"))), light,
                    OverlayTexture.NO_OVERLAY, arm, CubeListBuilder.create().texOffs(0, 0)
                            .addBox(side * 0.5F - 0.5F, -1, -0.5F, 1, 7, 1));
            arm.y = y + 7;
            arm.x = x + side;
            arm.xRot = Mth.sin(age * 0.15F) * 0.35F;
            arm.zRot = -side * 0.15F;
            for (ResourceLocation texture : new ResourceLocation[] {
                    ZombieLooks.skin(ZombieLooks.this.zombieRenderer, zombie), own("torn")}) {
                arm.render(pose, buffers.getBuffer(RenderType.entityTranslucent(texture)),
                        light, OverlayTexture.NO_OVERLAY);
            }
            arm.x = x; arm.y = y; arm.z = z;
            arm.xRot = rx; arm.yRot = ry; arm.zRot = rz;
            arm.visible = false;
        }

        // One new horror every 10 days. Stage 0 adds nothing
        private void gore(PoseStack pose, MultiBufferSource buffers, int light, Zombie zombie, float age) {
            int s = stage(zombie);
            if (s == 0) return;
            ZombieModel<Zombie> m = getParentModel();
            int none = LivingEntityRenderer.getOverlayCoords(zombie, 0);
            // Ask for each buffer right before drawing with it
            VertexConsumer vein = buffers.getBuffer(RenderType.entityCutoutNoCull(own("vein")));
            box(pose, vein, light, none, m.head, -3, -2.5F, -4.3F, 6, s >= 2 ? 3 : 1, 0.4F); // day 10: mouth
            if (s >= 4) for (int i = 0; i < Math.min(s + 1, 9); i++) {                    // day 40: guts
                box(pose, vein, light, none, m.body, -2 + Mth.sin(age * 0.1F + i) * 0.4F + (i % 3), 7 + i, -3, 1.6F, 1.6F, 1.2F);
            }
            if (s >= 6) for (int i = 0; i < 5; i++) {                                     // day 60: tongue
                box(pose, vein, light, none, m.head, -0.8F + Mth.sin(age * 0.2F + i * 0.7F) * 0.4F, 0.6F + i * 1.1F, -5.2F, 1.6F, 1.3F, 0.5F);
            }
            if (s >= 7) box(pose, vein, light, none, m.head, -0.3F, -9.4F, -3.2F, 0.6F, 2, 6.4F);
            VertexConsumer flesh = buffers.getBuffer(RenderType.entityCutoutNoCull(own("flesh")));
            box(pose, flesh, light, none, m.body, -3, 6, -2.4F, 6, 4, 0.5F);              // day 10: torn belly
            if (s >= 2) box(pose, flesh, light, none, m.head, -3, 1.2F, -4.8F, 6, 1.2F, 3); // day 20: hanging jaw
            if (s >= 7) box(pose, flesh, light, none, m.head, -2, -9.2F, -3, 4, 1.4F, 6);   // day 70: brain
            java.util.Random r = new java.util.Random(zombie.getUUID().getMostSignificantBits());
            ModelPart[] spots = {m.head, m.body, m.rightArm, m.leftArm, m.rightLeg, m.leftLeg};
            for (int i = 0; i < Math.min(s, 20); i++) {                                   // more tumors each stage
                ModelPart part = spots[r.nextInt(spots.length)];
                float x = -3 + r.nextFloat() * 4;
                float y = (part == m.head ? -8 : 0) + r.nextFloat() * 7;
                float z = r.nextBoolean() ? -3 : 1.5F;
                float size = 0.8F + r.nextFloat() * 2;
                if (part.visible) box(pose, flesh, light, none, part, x, y, z, size, size, size);
            }
            if (s < 2) return;
            VertexConsumer bone = buffers.getBuffer(RenderType.entityCutoutNoCull(own("bone")));
            for (int i = 0; i < 5; i++) {                                                 // day 20: teeth
                box(pose, bone, light, none, m.head, -2.6F + i * 1.2F, -2.5F, -4.7F, 0.6F, 1.4F, 0.5F);
                box(pose, bone, light, none, m.head, -2.6F + i * 1.2F, 0.1F, -4.7F, 0.6F, 1.2F, 0.5F);
            }
            if (s >= 3) box(pose, bone, light, none, m.head, 1, -6, -5, 2.4F, 2.4F, 1);     // day 30: bulging eye
            if (s >= 5) for (int i = 0; i < 3; i++) {                                     // day 50: broken ribs
                box(pose, bone, light, none, m.body, -5 + i, 2 + i * 2, -3.5F, 4, 0.7F, 1);
            }
            if (s >= 8) for (int i = 0; i < 4; i++) {                                     // day 80: ribcage and spine
                for (int side : new int[] {-1, 1}) {
                    box(pose, bone, light, none, m.body, side * 2.8F - 0.4F, 1.5F + i * 2, -4.5F, 0.8F, 0.8F, 2.5F);
                    box(pose, bone, light, none, m.body, side * 1.8F - 1, 1.5F + i * 2, -4.5F, 2, 0.8F, 0.8F);
                }
                box(pose, bone, light, none, m.body, -0.8F, 0.5F + i * 2.6F, 1.8F, 1.6F, 1.6F, 2.4F);
            }
            if (s >= 9) for (int i = 0; i < 3; i++) {                                     // day 90: claws
                if (m.rightArm.visible) box(pose, bone, light, none, m.rightArm, -2.8F + i * 1.4F, 9.5F, -1.5F, 0.6F, s - 5, 0.6F);
                if (m.leftArm.visible) box(pose, bone, light, none, m.leftArm, -0.6F + i * 1.2F, 9.5F, -1.5F, 0.6F, s - 5, 0.6F);
            }
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, Zombie zombie,
                           float limbSwing, float limbSwingAmount, float partialTick,
                           float age, float headYaw, float headPitch) {
            int stage = stage(zombie);
            if (zombie.isInvisible()) return;
            if (!zombie.isBaby()) gore(pose, buffers, light, zombie, age);
            if (stage > 0) {
                getParentModel().renderToBuffer(pose,
                        buffers.getBuffer(RenderType.entityTranslucent(own("stage" + stage))),
                        light, LivingEntityRenderer.getOverlayCoords(zombie, 0));
            }

            int hang = hanging(zombie);
            if (hang != 0 && zombie.deathTime == 0) {
                dangle(pose, buffers, light, zombie, hang == 1 ? getParentModel().rightArm
                        : getParentModel().leftArm, hang == 1 ? -1 : 1, age);
            }
            int variant = variant(zombie);

            // 3D tumors and bone spikes that follow the body parts
            VertexConsumer flesh = buffers.getBuffer(RenderType.entityCutoutNoCull(
                    ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "textures/flesh.png")));
            ZombieModel<Zombie> m = getParentModel();
            int overlay = LivingEntityRenderer.getOverlayCoords(zombie, 0);
            if (stage >= 2) lump(pose, flesh, light, overlay, m.head, 2, -8, -3, 3);
            if (stage >= 3 && hang != 1) lump(pose, flesh, light, overlay, m.rightArm, -4, -3, -2, 4);
            if (stage >= 4) lump(pose, flesh, light, overlay, m.body, -4, 0, 1, 4);
            if (stage >= 6) lump(pose, flesh, light, overlay, m.head, -6, -5, -1, 3);
            if (stage >= 8 && hang != 1) lump(pose, flesh, light, overlay, m.rightArm, -4, 4, -3, 3);
            if (stage >= 3 && variant == 3) lump(pose, flesh, light, overlay, m.body, -3, 5, -4, 5);   // gut sac
            if (stage >= 3 && variant == 4) lump(pose, flesh, light, overlay, m.head, 3, -10, -2, 5);   // second skull growth
            if (stage >= 3 && variant == 5) lump(pose, flesh, light, overlay, m.body, -3, -2, 1, 6);    // hunch
            // Spine spikes, one more every two stages
            for (int i = 0; i < stage / 2; i++) {
                spike(pose, flesh, light, overlay, m.body, -0.5F, 1 + i * 2.2F, 2, 2 + stage / 3);
            }
        }
    }
}
