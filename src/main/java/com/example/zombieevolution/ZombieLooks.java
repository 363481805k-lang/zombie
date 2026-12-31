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
    }

    // The server syncs the health boost, so the stage can be read from it
    static int stage(LivingEntity zombie) {
        AttributeInstance health = zombie.getAttribute(Attributes.MAX_HEALTH);
        if (health == null) return 0;
        AttributeModifier boost = health.getModifier(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "health"));
        return boost == null ? 0 : (int) Math.min(10, Math.round(boost.amount() / 0.20));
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
        if (zombie.getType() != EntityType.ZOMBIE || zombie.isBaby()) return 0;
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

        // Set every time because all zombies share one model
        int hang = zombie.deathTime > 0 ? 0 : hanging(zombie);
        model.rightArm.visible = hang != 1;
        model.leftArm.visible = hang != 2;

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
        halfBody(pose, buffers, light, skin, upper);
        guts(pose, buffers, light, model.body, 12, 1); // spine hanging out below
        pose.popPose();

        // Legs topple forward
        pose.pushPose();
        pose.translate(0, 1.5F, 0);
        pose.mulPose(Axis.XP.rotationDegrees(70 * fall * fall));
        pose.translate(0, -1.5F, 0);
        halfBody(pose, buffers, light, skin, lower);
        model.body.resetPose();
        guts(pose, buffers, light, model.body, 11, -1); // spine sticking up
        pose.popPose();

        pose.popPose();
    }

    private static void halfBody(PoseStack pose, MultiBufferSource buffers, int light,
                                 ResourceLocation skin, ModelPart[] parts) {
        for (ResourceLocation texture : new ResourceLocation[] {skin, own("torn")}) {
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

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, Zombie zombie,
                           float limbSwing, float limbSwingAmount, float partialTick,
                           float age, float headYaw, float headPitch) {
            int stage = stage(zombie);
            if (stage == 0 || zombie.isInvisible()) return;
            ResourceLocation texture = ResourceLocation.fromNamespaceAndPath(
                    ZombieEvolution.MODID, "textures/stage" + stage + ".png");
            getParentModel().renderToBuffer(pose,
                    buffers.getBuffer(RenderType.entityTranslucent(texture)),
                    light, LivingEntityRenderer.getOverlayCoords(zombie, 0));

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
            if (variant == 3) lump(pose, flesh, light, overlay, m.body, -3, 5, -4, 5);   // gut sac
            if (variant == 4) lump(pose, flesh, light, overlay, m.head, 3, -10, -2, 5);   // second skull growth
            if (variant == 5) lump(pose, flesh, light, overlay, m.body, -3, -2, 1, 6);    // hunch
            // Spine spikes, one more every two stages
            for (int i = 0; i < stage / 2; i++) {
                spike(pose, flesh, light, overlay, m.body, -0.5F, 1 + i * 2.2F, 2, 2 + stage / 3);
            }
        }
    }
}
