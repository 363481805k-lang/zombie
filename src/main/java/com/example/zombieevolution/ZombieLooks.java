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
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = ZombieEvolution.MODID, dist = Dist.CLIENT)
public class ZombieLooks {
    public ZombieLooks(IEventBus modBus) {
        ZombieCutsceneClient.init();
        ZombieVineRenderer.init();
        ZombieGraphics.init();
        ZombieDeathClient.init();
        modBus.addListener(this::addLayers);
        NeoForge.EVENT_BUS.addListener(this::distort);
        NeoForge.EVENT_BUS.addListener(this::bossBar);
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

    static boolean boss(LivingEntity zombie) {
        AttributeInstance size = zombie.getAttribute(Attributes.SCALE);
        return size != null && size.getModifier(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "boss")) != null;
    }

    // Replaces the Titan's normal boss bar with one overrun by vines
    private void bossBar(net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent.BossEventProgress event) {
        if (!event.getBossEvent().getName().getString().equals("The OverGrowth")) return;
        event.setCanceled(true);
        event.setIncrement(36);
        net.minecraft.client.gui.GuiGraphics g = event.getGuiGraphics();
        net.minecraft.client.gui.Font font = net.minecraft.client.Minecraft.getInstance().font;
        int x = event.getX(), y = event.getY(), width = 182;
        g.fill(x, y + 4, x + width, y + 9, 0xFF2A1418); // empty health
        g.fill(x, y + 4, x + (int) (width * event.getBossEvent().getProgress()), y + 9, 0xFF8E1430);
        // vine frame drawn over the health, with its window at (16, 13)
        g.blit(own("gui/bloom_bar"), x - 16, y - 9, 0, 0, 214, 32, 214, 32);
        g.drawCenteredString(font, event.getBossEvent().getName(), x + width / 2, y - 11, 0xFFD8E388);
        overgrow(g, x + width / 2, y - 11, font.width(event.getBossEvent().getName()));
    }

    // Vines creeping over most of the name, leaving gaps so it can still be made out
    private static void overgrow(net.minecraft.client.gui.GuiGraphics g, int middle, int top, int width) {
        g.pose().pushPose();
        g.pose().translate(0, 0, 1); // above the letters
        int left = middle - width / 2 - 5, right = middle + width / 2 + 5;
        for (int px = left; px < right; px++) { // two stems weaving across the word
            int a = top + 4 + (int) Math.round(Math.sin(px * 0.21) * 3);
            int b = top + 4 + (int) Math.round(Math.sin(px * 0.33 + 2.5) * 3);
            g.fill(px, a, px + 1, a + 2, 0xFF2F5A1E);
            g.fill(px, b, px + 1, b + 1, 0xFF4E8A2C);
        }
        int strand = 0;
        for (int px = left + 4; px < right - 3; px += 7, strand++) { // hanging tendrils and leaves
            int length = 5 + strand * 5 % 5;
            for (int i = 0; i < length; i++) {
                int sway = i / 2 % 2;
                g.fill(px + sway, top - 1 + i, px + sway + 1, top + i, 0xFF3D7024);
            }
            int leaf = top + strand * 3 % 6;
            g.fill(px - 2, leaf, px + 1, leaf + 2, 0xFF5E9E33);
            g.fill(px - 1, leaf - 1, px, leaf + 3, 0xFF5E9E33);
            if (strand % 4 == 1) g.fill(px, top + length - 1, px + 2, top + length + 1, 0xFFB03060); // a bud
        }
        g.pose().popPose();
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
        if (boss(zombie)) { // the Titan has its own model
            event.setCanceled(true);
            // Hides the big flame overlay drawn after this. Only the client's copy: he still burns on the server
            zombie.setSharedFlagOnFire(false);
            if (!zombie.isInvisible()) {
                BloomTitanModel.render(event.getPoseStack(), event.getMultiBufferSource(),
                        event.getPackedLight(), zombie, event.getPartialTick());
            }
            return;
        }
        if (!(event.getRenderer().getModel() instanceof HumanoidModel<?> model)) return;
        // Normal zombie shape, no swelling
        for (ModelPart part : new ModelPart[] {model.head, model.hat, model.body, model.rightArm,
                model.leftArm, model.rightLeg, model.leftLeg}) {
            scale(part, 1, 1);
        }

        // Set every time because all zombies share one model. A living overgrown zombie's arms and
        // left leg are drawn by Growths instead
        int s = stage(zombie); // day 0 is a plain zombie, stage 10 fully fungal
        boolean redrawn = s >= 10 && zombie.getType() == EntityType.ZOMBIE && zombie.deathTime == 0 && !zombie.isBaby()
                && ZombieGraphics.zombies() != ZombieGraphics.Detail.NORMAL;
        model.rightArm.visible = !redrawn;
        model.leftArm.visible = !redrawn;
        model.leftLeg.visible = !redrawn;
        boolean reskinned = s >= 10 && zombie.getType() == EntityType.ZOMBIE && zombie.deathTime == 0
                && ZombieGraphics.zombies() != ZombieGraphics.Detail.NORMAL;
        model.head.visible = !reskinned;
        model.body.visible = !reskinned;
        model.rightLeg.visible = !reskinned;

        model.head.zRot = 0; // shared model, so reset each time
        if (ZombieGraphics.zombies() == ZombieGraphics.Detail.NORMAL) { // a plain zombie
            model.hat.zRot = 0;
            return;
        }
        if (zombie.deathTime == 0 && s >= 5) animate(event, model, zombie);

        if (zombie.deathTime > 0 && !zombie.isBaby() && s >= 10) {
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
        float fall = Math.min(1.0F, (zombie.deathTime + partial) / 8.0F);
        ResourceLocation skin = skin(renderer, zombie);
        ModelPart[] upper = {model.head, model.body, model.rightArm, model.leftArm};
        ModelPart[] lower = {model.rightLeg, model.leftLeg};

        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(180 - Mth.rotLerp(partial, zombie.yBodyRotO, zombie.yBodyRot)));
        pose.scale(-1, -1, 1);
        pose.translate(0, -1.501F, 0);

        // Top half tips backward and drops to the ground
        pose.pushPose();
        pose.translate(0, 0.75F + 0.6F * fall - 0.7F * Mth.sin(fall * Mth.PI), 1.5F * fall); // flies back
        pose.mulPose(Axis.XP.rotationDegrees(-85 * fall));
        pose.translate(0, -0.75F, 0);
        halfBody(pose, buffers, light, skin, upper, ZombieGraphics.zombies() != ZombieGraphics.Detail.NORMAL);
        guts(pose, buffers, light, model.body, 12, 1); // spine hanging out below
        pose.popPose();

        // Legs topple forward
        pose.pushPose();
        pose.translate(0, 1.5F, -0.5F * fall); // legs kicked forward
        pose.mulPose(Axis.XP.rotationDegrees(70 * fall * fall));
        pose.translate(0, -1.5F, 0);
        halfBody(pose, buffers, light, skin, lower, ZombieGraphics.zombies() != ZombieGraphics.Detail.NORMAL);
        model.body.resetPose();
        guts(pose, buffers, light, model.body, 11, -1); // spine sticking up
        pose.popPose();

        pose.popPose();
    }

    private static void halfBody(PoseStack pose, MultiBufferSource buffers, int light,
                                 ResourceLocation skin, ModelPart[] parts, boolean torn) {
        VertexConsumer buffer = buffers.getBuffer(
                RenderType.entityCutoutNoCull(torn ? own("overgrown") : skin));
        for (ModelPart part : parts) {
            part.resetPose();
            part.visible = true;
            part.render(pose, buffer, light, OverlayTexture.NO_OVERLAY);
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
                box(pose, vein, light, none, body, xs[i] + wiggle, start + direction * k, (i % 2) - 0.5F, 0.6F, 1.2F, 0.6F);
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
        box(pose, buffer, light, overlay, parent, x, y, z, size, size, size);
    }

    private static void spike(PoseStack pose, VertexConsumer buffer, int light, int overlay,
                              ModelPart parent, float x, float y, float z, int length) {
        box(pose, buffer, light, overlay, parent, x, y, z, 1, 1, length);
    }

    private record Box(float x, float y, float z, float width, float height, float depth) { }

    // Building a box is slow and drawing it is quick, so each shape is built once and kept
    private static final java.util.Map<Box, ModelPart> BOXES = new java.util.LinkedHashMap<>(512, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<Box, ModelPart> eldest) {
            return size() > 8192;
        }
    };

    // Rounded to a sixteenth of a pixel, too little to see, so that moving boxes reuse shapes
    private static float snap(float value) {
        return Math.round(value * 16) / 16.0F;
    }

    private static void box(PoseStack pose, VertexConsumer buffer, int light, int overlay, ModelPart parent,
                            float x, float y, float z, float width, float height, float depth) {
        ModelPart part = BOXES.computeIfAbsent(
                new Box(snap(x), snap(y), snap(z), snap(width), snap(height), snap(depth)), b -> {
            MeshDefinition mesh = new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("growth", CubeListBuilder.create().texOffs(0, 0)
                    .addBox(b.x(), b.y(), b.z(), b.width(), b.height(), b.depth()), PartPose.ZERO);
            return LayerDefinition.create(mesh, 16, 16).bakeRoot();
        });
        pose.pushPose();
        if (parent != null) parent.translateAndRotate(pose);
        part.render(pose, buffer, light, overlay);
        pose.popPose();
    }

    // The overgrown look: toothed lilies, blossoms, thorny vines and bare bone
    private class Growths extends RenderLayer<Zombie, ZombieModel<Zombie>> {
        private PoseStack pose;
        private MultiBufferSource buffers;
        private int light, overlay;

        Growths(RenderLayerParent<Zombie, ZombieModel<Zombie>> parent) {
            super(parent);
        }

        // Asks for the buffer right before drawing with it
        private void cube(String texture, ModelPart parent, float x, float y, float z, float w, float h, float d) {
            box(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(own(texture))), light, overlay,
                    parent, x, y, z, w, h, d);
        }

        @Override
        public void render(PoseStack stack, MultiBufferSource source, int packed, Zombie zombie,
                           float limbSwing, float limbSwingAmount, float partialTick,
                           float age, float headYaw, float headPitch) {
            ZombieGraphics.Detail detail = ZombieGraphics.zombies();
            if (zombie.isInvisible() || detail == ZombieGraphics.Detail.NORMAL || zombie.deathTime > 0) return;
            pose = stack;
            buffers = source;
            light = packed;
            overlay = LivingEntityRenderer.getOverlayCoords(zombie, 0);
            boolean near = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()
                    .distanceToSqr(zombie.position()) < 32 * 32;
            boolean full = detail == ZombieGraphics.Detail.FULL;
            ZombieModel<Zombie> m = getParentModel();
            int s = stage(zombie);
            if (s == 0) return;
            if (s < 10) { // patches of fungus spread over the normal skin
                m.renderToBuffer(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(own("growth" + s))), light, overlay);
                if (zombie.isBaby()) return;
                if (s >= 4) lilies(m, near, full && s >= 7);
                if (near && s >= 6) vines(m);
                if (near && s >= 8) blossoms(m, full ? 1 : 2);
                return;
            }
            VertexConsumer skin = buffers.getBuffer(RenderType.entityCutoutNoCull(own("overgrown")));
            m.head.visible = m.body.visible = m.rightLeg.visible = true;
            m.renderToBuffer(pose, skin, light, overlay); // head, body and right leg
            m.head.visible = m.body.visible = m.rightLeg.visible = false;
            if (zombie.isBaby()) return;

            // Arms hang at his sides until he goes for someone (or has something to hold or wear)
            ModelPart right = m.rightArm, left = m.leftArm;
            float rx = right.xRot, ry = right.yRot, rz = right.zRot, lx = left.xRot, ly = left.yRot, lz = left.zRot;
            boolean relaxed = !zombie.isAggressive() && zombie.getMainHandItem().isEmpty()
                    && zombie.getOffhandItem().isEmpty()
                    && zombie.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty();
            if (relaxed) {
                right.xRot = Mth.cos(limbSwing * 0.66F) * limbSwingAmount * 0.6F;
                left.xRot = -right.xRot;
                right.yRot = left.yRot = 0;
                right.zRot = 0.08F;
                left.zRot = -0.08F;
            }
            right.visible = true;
            right.xScale = right.zScale = 1.15F;
            right.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(own("overgrown"))), light, overlay);
            right.xScale = right.zScale = 1;
            right.visible = false;
            bones(left, m.leftLeg);

            lilies(m, near, full);
            if (near) {
                vines(m);
                blossoms(m, full ? 1 : 2);
            }
            right.xRot = rx;
            right.yRot = ry;
            right.zRot = rz;
            left.xRot = lx;
            left.yRot = ly;
            left.zRot = lz;
        }

        // The left arm and shin are stripped to the bone
        private void bones(ModelPart arm, ModelPart leg) {
            cube("shirt", arm, -1.2F, -2.3F, -2.2F, 4.4F, 4, 4.4F);
            cube("bone", arm, 0.3F, 1.5F, -0.8F, 1.6F, 3.5F, 1.6F);
            cube("bone", arm, -0.2F, 4.6F, -1.2F, 2.6F, 1.4F, 2.4F);
            cube("bone", arm, -0.2F, 6, -0.5F, 0.8F, 3, 1);
            cube("bone", arm, 1.6F, 6, -0.5F, 0.8F, 3, 1);
            cube("bone", arm, -0.5F, 8.8F, -1.4F, 3.2F, 2.4F, 2.8F);
            cube("pants", leg, -2, 0, -2, 4, 5.5F, 4);
            cube("bone", leg, -1.6F, 5.5F, -1.6F, 3.2F, 1.8F, 3.2F);
            cube("bone", leg, -1.2F, 7.3F, -0.6F, 0.8F, 3.2F, 1.2F);
            cube("bone", leg, 0.4F, 7.3F, -0.6F, 0.8F, 3.2F, 1.2F);
            cube("bone", leg, -1.8F, 10.4F, -2.4F, 3.6F, 1.6F, 4.4F);
        }

        private void lilies(ZombieModel<Zombie> m, boolean near, boolean full) {
            lily(m.head, -3.8F, -7.4F, -3.8F, -0.5F, -0.3F, -1, 1.25F, near);
            lily(m.rightArm, -2.6F, 0, -2.4F, -0.7F, -0.4F, -1, 1.1F, near);
            lily(m.body, 1.4F, 5, -3, 0.1F, 0, -1, 1.1F, near);
            if (!full) return;
            lily(m.head, 4.4F, -4.5F, -1.5F, 1, 0, -0.6F, 0.85F, near);
            lily(m.leftLeg, 0.6F, 4.6F, -2.6F, 0.2F, 0, -1, 0.9F, near);
        }

        // A five-petalled mouth facing (dx, dy, dz), with teeth round its throat
        private void lily(ModelPart part, float x, float y, float z, float dx, float dy, float dz,
                          float size, boolean teeth) {
            pose.pushPose();
            part.translateAndRotate(pose);
            pose.translate(x / 16, y / 16, z / 16);
            pose.mulPose(Axis.YP.rotation((float) Math.atan2(-dx, -dz)));
            pose.mulPose(Axis.XP.rotation((float) Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
            pose.scale(size, size, size);
            for (int k = 0; k < 5; k++) {
                pose.pushPose();
                pose.mulPose(Axis.ZP.rotationDegrees(k * 72));
                pose.mulPose(Axis.XP.rotationDegrees(-30));
                cube("petal_pink", null, -1.4F, 0.6F, -0.2F, 2.8F, 2.8F, 0.5F);
                pose.translate(0, 3.3F / 16, 0);
                pose.mulPose(Axis.XP.rotationDegrees(55)); // the tips curl back
                cube("petal_pink", null, -0.8F, 0, -0.2F, 1.6F, 1.6F, 0.4F);
                pose.popPose();
            }
            cube("petal_red", null, -1.6F, -1.6F, -0.3F, 3.2F, 3.2F, 0.5F);
            cube("vein", null, -1, -1, -0.6F, 2, 2, 0.4F);
            if (teeth) for (int k = 0; k < 8; k++) {
                double a = k * Math.PI / 4;
                cube("pollen", null, (float) Math.cos(a) * 1.1F - 0.2F, (float) Math.sin(a) * 1.1F - 0.2F,
                        -1.5F, 0.4F, 0.4F, 1.1F);
            }
            pose.popPose();
        }

        // A lumpy thorny cord between two points on a body part
        private void vine(ModelPart part, float x0, float y0, float z0, float x1, float y1, float z1) {
            int steps = (int) Math.ceil(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)) / 0.9F);
            for (int i = 0; i <= steps; i++) {
                float t = (float) i / steps, wave = Mth.sin(i * 1.7F) * 0.3F;
                cube("thorn_vine", part, x0 + (x1 - x0) * t + wave - 0.6F, y0 + (y1 - y0) * t - 0.6F,
                        z0 + (z1 - z0) * t - 0.5F, 1.2F, 1.2F, 1);
            }
        }

        private void vines(ZombieModel<Zombie> m) {
            vine(m.body, -4, 0.5F, -2.3F, 4, 11, -2.3F);
            vine(m.body, 4, 2, -2.3F, -3.5F, 11.5F, -2.3F);
            vine(m.head, -4, -6, -4.2F, -1, -8, -4.2F);
            vine(m.head, 3, -8, -4.2F, 4.2F, -1, -4.2F);
            vine(m.rightArm, -3.2F, 3, -2.4F, 1, 7.5F, -2.4F);
            vine(m.leftArm, -0.3F, 3, -1.3F, 2.3F, 8, -1.3F);
            vine(m.rightLeg, 2, 0, -2.3F, -2, 9, -2.3F);
            vine(m.leftLeg, -1.8F, 6, -1.8F, 1.6F, 10.5F, -1.4F);
        }

        private void blossoms(ZombieModel<Zombie> m, int skip) {
            ModelPart[] parts = {m.head, m.body, m.rightLeg, m.head, m.body, m.rightArm, m.rightLeg,
                    m.leftArm, m.body, m.leftLeg, m.head, m.rightArm, m.rightLeg, m.body};
            float[][] at = {{2, -8.2F, -4.6F}, {0, 2, -3}, {0, 3, -2.8F}, {3.6F, -2.5F, -4.6F},
                    {-2, 7.5F, -3}, {-2, 6.5F, -2.7F}, {-1, 7, -2.8F}, {2.4F, 2.5F, -2.6F},
                    {-1.5F, 11, -3}, {0.5F, 9, -2.2F}, {1, -9.2F, 0}, {-3.6F, 9, -2.7F},
                    {0.5F, 10.5F, -2.8F}, {2.5F, 8.5F, -3}};
            for (int i = 0; i < parts.length; i += skip) {
                float x = at[i][0], y = at[i][1], z = at[i][2];
                cube("petal_pink", parts[i], x - 1.1F, y - 0.4F, z, 2.2F, 0.8F, 0.4F);
                cube("petal_pink", parts[i], x - 0.4F, y - 1.1F, z, 0.8F, 2.2F, 0.4F);
                cube("pollen", parts[i], x - 0.35F, y - 0.35F, z - 0.3F, 0.7F, 0.7F, 0.4F);
                if (i % 3 == 0) cube("stem", parts[i], x + 0.9F, y + 0.6F, z + 0.1F, 1.4F, 0.9F, 0.3F);
            }
        }
    }
}
