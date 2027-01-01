package com.example.zombieevolution;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.monster.Zombie;

// The Bloom Titan: rose head, open ribcage, vine body and long claws
public class BloomTitanModel {
    private static final String[] MATERIALS = {"bark", "moss", "bone", "flesh", "petal", "heart", "leaf", "tooth", "tip", "vine", "pollen"};
    // Model height is 44.64 units; this makes it exactly 6 blocks at the Titan's normal size
    private static final float VISUAL = 96.0F / 44.64F / ZombieBoss.SIZE;
    private static ModelPart[] roots; // one copy of the skeleton for each texture

    private static CubeListBuilder cubes(int material, float[][] boxes) {
        CubeListBuilder list = CubeListBuilder.create();
        for (float[] b : boxes) {
            if ((int) b[0] == material) list.texOffs(0, 0).addBox(b[1], b[2], b[3], b[4], b[5], b[6]);
        }
        return list;
    }

    private static ModelPart build(int material) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        PartDefinition legR = root.addOrReplaceChild("legR", cubes(material, new float[][] {{0.000f, -1.500f, 0.000f, -1.500f, 3.000f, 6.000f, 3.000f}, {1.000f, -1.700f, 0.000f, -1.700f, 3.400f, 1.600f, 3.400f}, {0.000f, -1.200f, 5.200f, -1.900f, 2.400f, 1.800f, 1.000f}, {3.000f, -0.800f, 2.000f, -1.650f, 1.200f, 2.600f, 0.300f}}),
                PartPose.offsetAndRotation(-2.200f, 12.000f, 0.000f, 0.000f, 0.000f, 0.000f));
        PartDefinition shinR = legR.addOrReplaceChild("shinR", cubes(material, new float[][] {{0.000f, -1.300f, 0.000f, -1.300f, 2.600f, 5.000f, 2.600f}, {1.000f, -1.500f, 3.600f, -1.500f, 3.000f, 1.000f, 3.000f}, {0.000f, -2.200f, 4.800f, -2.800f, 1.000f, 1.200f, 2.400f}, {0.000f, -2.000f, 5.300f, -3.700f, 0.600f, 0.700f, 1.000f}, {0.000f, -0.400f, 4.800f, -3.200f, 1.000f, 1.200f, 2.400f}, {0.000f, -0.200f, 5.300f, -4.100f, 0.600f, 0.700f, 1.000f}, {0.000f, 1.300f, 4.800f, -2.600f, 1.000f, 1.200f, 2.400f}, {0.000f, 1.500f, 5.300f, -3.500f, 0.600f, 0.700f, 1.000f}, {0.000f, 1.400f, 4.800f, 0.900f, 1.000f, 1.200f, 2.400f}, {0.000f, 1.600f, 5.300f, 3.100f, 0.600f, 0.700f, 1.000f}, {0.000f, -2.400f, 4.800f, 0.800f, 1.000f, 1.200f, 2.400f}, {0.000f, -2.200f, 5.300f, 3.000f, 0.600f, 0.700f, 1.000f}}),
                PartPose.offsetAndRotation(0.000f, 6.000f, 0.000f, 0.000f, 0.000f, 0.000f));
        PartDefinition legvineR = legR.addOrReplaceChild("legvineR", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 9.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(-1.600f, 0.000f, -0.600f, 0.000f, 0.000f, 0.100f));
        PartDefinition legL = root.addOrReplaceChild("legL", cubes(material, new float[][] {{0.000f, -1.500f, 0.000f, -1.500f, 3.000f, 6.000f, 3.000f}, {1.000f, -1.700f, 0.000f, -1.700f, 3.400f, 1.600f, 3.400f}, {0.000f, -1.200f, 5.200f, -1.900f, 2.400f, 1.800f, 1.000f}, {3.000f, -0.800f, 2.000f, -1.650f, 1.200f, 2.600f, 0.300f}}),
                PartPose.offsetAndRotation(2.200f, 12.000f, 0.000f, 0.000f, 0.000f, 0.000f));
        PartDefinition shinL = legL.addOrReplaceChild("shinL", cubes(material, new float[][] {{0.000f, -1.300f, 0.000f, -1.300f, 2.600f, 5.000f, 2.600f}, {1.000f, -1.500f, 3.600f, -1.500f, 3.000f, 1.000f, 3.000f}, {0.000f, -2.200f, 4.800f, -2.800f, 1.000f, 1.200f, 2.400f}, {0.000f, -2.000f, 5.300f, -3.700f, 0.600f, 0.700f, 1.000f}, {0.000f, -0.400f, 4.800f, -3.200f, 1.000f, 1.200f, 2.400f}, {0.000f, -0.200f, 5.300f, -4.100f, 0.600f, 0.700f, 1.000f}, {0.000f, 1.300f, 4.800f, -2.600f, 1.000f, 1.200f, 2.400f}, {0.000f, 1.500f, 5.300f, -3.500f, 0.600f, 0.700f, 1.000f}, {0.000f, 1.400f, 4.800f, 0.900f, 1.000f, 1.200f, 2.400f}, {0.000f, 1.600f, 5.300f, 3.100f, 0.600f, 0.700f, 1.000f}, {0.000f, -2.400f, 4.800f, 0.800f, 1.000f, 1.200f, 2.400f}, {0.000f, -2.200f, 5.300f, 3.000f, 0.600f, 0.700f, 1.000f}}),
                PartPose.offsetAndRotation(0.000f, 6.000f, 0.000f, 0.000f, 0.000f, 0.000f));
        PartDefinition legvineL = legL.addOrReplaceChild("legvineL", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 9.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(1.600f, 0.000f, -0.600f, 0.000f, 0.000f, -0.100f));
        PartDefinition torso = root.addOrReplaceChild("torso", cubes(material, new float[][] {{0.000f, -4.000f, -2.000f, -2.000f, 8.000f, 3.000f, 4.000f}, {1.000f, -4.300f, -2.300f, -2.300f, 8.600f, 1.000f, 4.600f}, {1.000f, -4.300f, 0.000f, -2.400f, 0.900f, 2.500f, 0.500f}, {0.000f, -3.000f, 0.000f, -2.400f, 0.900f, 5.500f, 0.500f}, {1.000f, -1.600f, 0.000f, -2.400f, 0.900f, 4.500f, 0.500f}, {0.000f, 1.000f, 0.000f, -2.400f, 0.900f, 3.500f, 0.500f}, {1.000f, 2.400f, 0.000f, -2.400f, 0.900f, 2.500f, 0.500f}, {0.000f, 3.400f, 0.000f, -2.400f, 0.900f, 5.500f, 0.500f}, {0.000f, -4.000f, -7.000f, 0.000f, 2.000f, 6.000f, 2.400f}, {0.000f, -4.000f, -6.500f, -1.200f, 1.200f, 5.000f, 1.400f}, {0.000f, -3.900f, -6.500f, -1.700f, 1.100f, 0.600f, 0.800f}, {0.000f, -3.900f, -4.700f, -1.700f, 1.100f, 0.600f, 0.800f}, {0.000f, -3.900f, -2.900f, -1.700f, 1.100f, 0.600f, 0.800f}, {0.000f, 2.000f, -7.000f, 0.000f, 2.000f, 6.000f, 2.400f}, {0.000f, 2.800f, -6.500f, -1.200f, 1.200f, 5.000f, 1.400f}, {0.000f, 2.700f, -6.500f, -1.700f, 1.100f, 0.600f, 0.800f}, {0.000f, 2.700f, -4.700f, -1.700f, 1.100f, 0.600f, 0.800f}, {0.000f, 2.700f, -2.900f, -1.700f, 1.100f, 0.600f, 0.800f}, {5.000f, -2.000f, -6.000f, -1.600f, 2.200f, 1.300f, 1.400f}, {3.000f, -0.400f, -4.800f, -1.900f, 2.400f, 1.300f, 1.400f}, {5.000f, -2.200f, -3.400f, -1.600f, 2.000f, 1.300f, 1.400f}, {3.000f, 0.000f, -2.600f, -1.900f, 2.000f, 1.300f, 1.400f}, {3.000f, -0.600f, -2.000f, -2.400f, 0.900f, 3.500f, 0.700f}, {3.000f, 0.500f, -2.400f, -2.000f, 0.600f, 5.000f, 0.600f}, {5.000f, -1.400f, -1.500f, -2.000f, 0.600f, 4.000f, 0.600f}, {2.000f, -0.900f, -8.200f, 0.800f, 1.800f, 0.700f, 1.400f}, {2.000f, -0.350f, -8.200f, 2.100f, 0.700f, 0.500f, 0.900f}, {2.000f, -0.900f, -7.150f, 0.800f, 1.800f, 0.700f, 1.400f}, {2.000f, -0.350f, -7.150f, 2.100f, 0.700f, 0.500f, 0.900f}, {2.000f, -0.900f, -6.100f, 0.800f, 1.800f, 0.700f, 1.400f}, {2.000f, -0.350f, -6.100f, 2.100f, 0.700f, 0.500f, 0.900f}, {2.000f, -0.900f, -5.050f, 0.800f, 1.800f, 0.700f, 1.400f}, {2.000f, -0.350f, -5.050f, 2.100f, 0.700f, 0.500f, 0.900f}, {2.000f, -0.900f, -4.000f, 0.800f, 1.800f, 0.700f, 1.400f}, {2.000f, -0.350f, -4.000f, 2.100f, 0.700f, 0.500f, 0.900f}, {2.000f, -0.900f, -2.950f, 0.800f, 1.800f, 0.700f, 1.400f}, {2.000f, -0.350f, -2.950f, 2.100f, 0.700f, 0.500f, 0.900f}, {2.000f, -0.900f, -1.900f, 0.800f, 1.800f, 0.700f, 1.400f}, {2.000f, -0.350f, -1.900f, 2.100f, 0.700f, 0.500f, 0.900f}, {2.000f, -0.900f, -0.850f, 0.800f, 1.800f, 0.700f, 1.400f}, {2.000f, -0.350f, -0.850f, 2.100f, 0.700f, 0.500f, 0.900f}, {0.000f, -5.000f, -15.000f, 0.200f, 10.000f, 8.000f, 3.000f}, {3.000f, -4.000f, -14.000f, -0.400f, 8.000f, 7.000f, 0.600f}, {2.000f, -2.200f, -14.000f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, -4.200f, -13.700f, -1.800f, 2.000f, 0.650f, 0.900f}, {2.000f, -5.100f, -13.200f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, 0.400f, -14.000f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, 2.200f, -13.700f, -1.800f, 2.000f, 0.650f, 0.900f}, {2.000f, 4.200f, -13.200f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, -2.200f, -12.550f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, -3.920f, -12.250f, -1.800f, 1.720f, 0.650f, 0.900f}, {2.000f, -4.820f, -11.750f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, 0.400f, -12.550f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, 2.200f, -12.250f, -1.800f, 1.720f, 0.650f, 0.900f}, {2.000f, 3.920f, -11.750f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, -2.200f, -11.100f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, -3.640f, -10.800f, -1.800f, 1.440f, 0.650f, 0.900f}, {2.000f, -4.540f, -10.300f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, 0.400f, -11.100f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, 2.200f, -10.800f, -1.800f, 1.440f, 0.650f, 0.900f}, {2.000f, 3.640f, -10.300f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, -2.200f, -9.650f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, -3.360f, -9.350f, -1.800f, 1.160f, 0.650f, 0.900f}, {2.000f, -4.260f, -8.850f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, 0.400f, -9.650f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, 2.200f, -9.350f, -1.800f, 1.160f, 0.650f, 0.900f}, {2.000f, 3.360f, -8.850f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, -2.200f, -8.200f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, -3.080f, -7.900f, -1.800f, 0.880f, 0.650f, 0.900f}, {2.000f, -3.980f, -7.400f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, 0.400f, -8.200f, -2.200f, 1.800f, 0.650f, 0.900f}, {2.000f, 2.200f, -7.900f, -1.800f, 0.880f, 0.650f, 0.900f}, {2.000f, 3.080f, -7.400f, -1.100f, 0.900f, 0.650f, 0.900f}, {2.000f, -0.550f, -14.400f, -2.600f, 1.100f, 0.900f, 0.800f}, {2.000f, -0.550f, -13.250f, -2.600f, 1.100f, 0.900f, 0.800f}, {2.000f, -0.550f, -12.100f, -2.600f, 1.100f, 0.900f, 0.800f}, {2.000f, -0.550f, -10.950f, -2.600f, 1.100f, 0.900f, 0.800f}, {2.000f, -0.550f, -9.800f, -2.600f, 1.100f, 0.900f, 0.800f}, {2.000f, -0.550f, -8.650f, -2.600f, 1.100f, 0.900f, 0.800f}, {2.000f, -4.400f, -15.300f, -1.400f, 3.800f, 0.700f, 1.000f}, {2.000f, 0.600f, -15.300f, -1.400f, 3.800f, 0.700f, 1.000f}, {1.000f, -7.600f, -16.000f, -2.000f, 5.000f, 2.400f, 5.000f}, {1.000f, -7.000f, -16.700f, -1.400f, 3.600f, 0.800f, 3.600f}, {0.000f, -6.600f, -13.800f, -1.600f, 2.400f, 3.000f, 3.200f}, {0.000f, -7.000f, -18.000f, 0.600f, 0.500f, 2.400f, 0.500f}, {7.000f, -6.950f, -18.700f, 0.650f, 0.400f, 0.800f, 0.400f}, {0.000f, -5.400f, -17.000f, 0.600f, 0.500f, 2.400f, 0.500f}, {7.000f, -5.350f, -17.700f, 0.650f, 0.400f, 0.800f, 0.400f}, {0.000f, -3.800f, -18.000f, 0.600f, 0.500f, 2.400f, 0.500f}, {7.000f, -3.750f, -18.700f, 0.650f, 0.400f, 0.800f, 0.400f}, {6.000f, -7.300f, -16.900f, -2.600f, 2.600f, 0.500f, 2.400f}, {6.000f, -5.200f, -16.400f, 1.400f, 2.400f, 0.500f, 2.400f}, {1.000f, 2.600f, -16.000f, -2.000f, 5.000f, 2.400f, 5.000f}, {1.000f, 3.200f, -16.700f, -1.400f, 3.600f, 0.800f, 3.600f}, {0.000f, 3.600f, -13.800f, -1.600f, 2.400f, 3.000f, 3.200f}, {0.000f, 3.200f, -18.000f, 0.600f, 0.500f, 2.400f, 0.500f}, {7.000f, 3.250f, -18.700f, 0.650f, 0.400f, 0.800f, 0.400f}, {0.000f, 4.800f, -17.000f, 0.600f, 0.500f, 2.400f, 0.500f}, {7.000f, 4.850f, -17.700f, 0.650f, 0.400f, 0.800f, 0.400f}, {0.000f, 6.400f, -18.000f, 0.600f, 0.500f, 2.400f, 0.500f}, {7.000f, 6.450f, -18.700f, 0.650f, 0.400f, 0.800f, 0.400f}, {6.000f, 2.900f, -16.900f, -2.600f, 2.600f, 0.500f, 2.400f}, {6.000f, 5.000f, -16.400f, 1.400f, 2.400f, 0.500f, 2.400f}, {0.000f, -1.500f, -17.500f, -0.500f, 3.000f, 4.000f, 3.000f}, {9.000f, -1.700f, -16.600f, -0.700f, 3.400f, 0.500f, 3.400f}, {9.000f, -1.700f, -15.200f, -0.700f, 3.400f, 0.500f, 3.400f}}),
                PartPose.offsetAndRotation(0.000f, 12.000f, 0.000f, 0.140f, 0.000f, 0.000f));
        PartDefinition beat = torso.addOrReplaceChild("beat", cubes(material, new float[][] {{5.000f, -1.300f, -1.400f, -0.700f, 2.600f, 2.800f, 1.200f}, {3.000f, -0.300f, -2.400f, -0.400f, 0.700f, 1.200f, 0.600f}}),
                PartPose.offsetAndRotation(1.400f, -11.500f, -1.000f, 0.000f, 0.000f, 0.000f));
        PartDefinition tvine0 = torso.addOrReplaceChild("tvine0", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 11.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 8.200f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(-4.800f, -14.000f, -2.300f, 0.000f, 0.000f, -0.750f));
        PartDefinition tvine1 = torso.addOrReplaceChild("tvine1", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 9.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(4.600f, -13.000f, -2.400f, 0.000f, 0.000f, 0.600f));
        PartDefinition tvine2 = torso.addOrReplaceChild("tvine2", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 8.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(-4.000f, -6.000f, -2.200f, 0.000f, 0.000f, -1.150f));
        PartDefinition tvine3 = torso.addOrReplaceChild("tvine3", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 10.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 8.200f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(3.800f, -8.000f, 2.600f, 0.000f, 0.000f, 0.200f));
        PartDefinition tvine4 = torso.addOrReplaceChild("tvine4", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 12.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 8.200f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(-3.000f, -14.000f, 3.400f, 0.000f, 0.000f, -0.200f));
        PartDefinition tvine5 = torso.addOrReplaceChild("tvine5", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 13.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 8.200f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 10.500f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(1.000f, -15.000f, 3.400f, 0.000f, 0.000f, 0.100f));
        PartDefinition tvine6 = torso.addOrReplaceChild("tvine6", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 8.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, -1.500f, 5.900f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(-6.000f, -14.000f, 0.500f, 0.000f, 0.000f, 0.050f));
        PartDefinition tvine7 = torso.addOrReplaceChild("tvine7", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 7.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(6.000f, -14.000f, 1.000f, 0.000f, 0.000f, -0.050f));
        PartDefinition head = torso.addOrReplaceChild("head", cubes(material, new float[][] {{0.000f, -3.000f, -5.000f, -2.000f, 6.000f, 5.000f, 4.500f}, {3.000f, -2.600f, -3.000f, -2.500f, 5.200f, 3.000f, 0.600f}, {0.000f, -2.800f, 0.000f, -2.700f, 5.600f, 0.900f, 2.200f}, {0.000f, -3.300f, -3.600f, -2.600f, 0.800f, 4.000f, 1.000f}, {0.000f, 2.500f, -3.600f, -2.600f, 0.800f, 4.000f, 1.000f}, {0.000f, -3.000f, -3.800f, -2.800f, 6.000f, 0.800f, 1.000f}, {5.000f, -1.000f, -0.900f, -3.000f, 2.000f, 0.900f, 0.900f}, {3.000f, -0.600f, -0.200f, -3.300f, 1.200f, 2.000f, 0.500f}, {7.000f, -2.500f, -3.000f, -3.000f, 0.350f, 1.600f, 0.400f}, {7.000f, -2.350f, -1.300f, -3.000f, 0.350f, 1.300f, 0.400f}, {7.000f, -1.850f, -3.000f, -3.000f, 0.350f, 0.800f, 0.400f}, {7.000f, -1.700f, -0.600f, -3.000f, 0.350f, 0.600f, 0.400f}, {7.000f, -1.200f, -3.000f, -3.000f, 0.350f, 1.100f, 0.400f}, {7.000f, -1.050f, -0.900f, -3.000f, 0.350f, 0.900f, 0.400f}, {7.000f, -0.550f, -3.000f, -3.000f, 0.350f, 0.700f, 0.400f}, {7.000f, -0.400f, -0.500f, -3.000f, 0.350f, 0.500f, 0.400f}, {7.000f, 0.100f, -3.000f, -3.000f, 0.350f, 0.700f, 0.400f}, {7.000f, 0.250f, -0.500f, -3.000f, 0.350f, 0.500f, 0.400f}, {7.000f, 0.750f, -3.000f, -3.000f, 0.350f, 1.100f, 0.400f}, {7.000f, 0.900f, -0.900f, -3.000f, 0.350f, 0.900f, 0.400f}, {7.000f, 1.400f, -3.000f, -3.000f, 0.350f, 0.800f, 0.400f}, {7.000f, 1.550f, -0.600f, -3.000f, 0.350f, 0.600f, 0.400f}, {7.000f, 2.050f, -3.000f, -3.000f, 0.350f, 1.600f, 0.400f}, {7.000f, 2.200f, -1.300f, -3.000f, 0.350f, 1.300f, 0.400f}, {0.000f, -4.000f, -8.000f, 1.000f, 0.600f, 5.000f, 0.600f}, {0.000f, 3.600f, -9.000f, 0.500f, 0.600f, 6.000f, 0.600f}, {0.000f, -6.000f, -7.000f, 1.000f, 3.000f, 0.500f, 0.600f}, {0.000f, 3.500f, -6.000f, 1.500f, 3.500f, 0.500f, 0.600f}, {0.000f, -5.000f, -9.000f, 1.000f, 0.500f, 2.500f, 0.600f}, {0.000f, 4.000f, -10.500f, 0.500f, 0.500f, 2.000f, 0.600f}, {0.000f, 5.500f, -8.000f, 1.500f, 0.500f, 2.500f, 0.600f}, {0.000f, -2.000f, -12.000f, 2.000f, 0.500f, 4.000f, 0.600f}}),
                PartPose.offsetAndRotation(0.000f, -16.500f, 0.000f, -0.100f, 0.000f, 0.000f));
        PartDefinition leafy0 = head.addOrReplaceChild("leafy0", cubes(material, new float[][] {{6.000f, -2.200f, -1.000f, 0.000f, 4.400f, 2.000f, 0.400f}, {6.000f, -1.200f, -1.700f, 0.000f, 2.400f, 3.400f, 0.400f}, {6.000f, -2.900f, -0.400f, 0.000f, 0.800f, 0.800f, 0.400f}, {9.000f, -2.400f, -0.150f, -0.150f, 4.800f, 0.300f, 0.300f}}),
                PartPose.offsetAndRotation(-4.000f, -2.500f, 0.000f, 0.200f, 0.000f, 0.350f));
        PartDefinition leafy1 = head.addOrReplaceChild("leafy1", cubes(material, new float[][] {{6.000f, -2.200f, -1.000f, 0.000f, 4.400f, 2.000f, 0.400f}, {6.000f, -1.200f, -1.700f, 0.000f, 2.400f, 3.400f, 0.400f}, {6.000f, -2.900f, -0.400f, 0.000f, 0.800f, 0.800f, 0.400f}, {9.000f, -2.400f, -0.150f, -0.150f, 4.800f, 0.300f, 0.300f}}),
                PartPose.offsetAndRotation(4.000f, -3.500f, 0.000f, 0.200f, 0.000f, -0.450f));
        PartDefinition leafy2 = head.addOrReplaceChild("leafy2", cubes(material, new float[][] {{6.000f, -2.200f, -1.000f, 0.000f, 4.400f, 2.000f, 0.400f}, {6.000f, -1.200f, -1.700f, 0.000f, 2.400f, 3.400f, 0.400f}, {6.000f, -2.900f, -0.400f, 0.000f, 0.800f, 0.800f, 0.400f}, {9.000f, -2.400f, -0.150f, -0.150f, 4.800f, 0.300f, 0.300f}}),
                PartPose.offsetAndRotation(-5.000f, -6.000f, 1.000f, 0.200f, 0.000f, -0.300f));
        PartDefinition leafy3 = head.addOrReplaceChild("leafy3", cubes(material, new float[][] {{6.000f, -2.200f, -1.000f, 0.000f, 4.400f, 2.000f, 0.400f}, {6.000f, -1.200f, -1.700f, 0.000f, 2.400f, 3.400f, 0.400f}, {6.000f, -2.900f, -0.400f, 0.000f, 0.800f, 0.800f, 0.400f}, {9.000f, -2.400f, -0.150f, -0.150f, 4.800f, 0.300f, 0.300f}}),
                PartPose.offsetAndRotation(5.000f, -7.000f, 1.000f, 0.200f, 0.000f, 0.400f));
        PartDefinition leafy4 = head.addOrReplaceChild("leafy4", cubes(material, new float[][] {{6.000f, -2.200f, -1.000f, 0.000f, 4.400f, 2.000f, 0.400f}, {6.000f, -1.200f, -1.700f, 0.000f, 2.400f, 3.400f, 0.400f}, {6.000f, -2.900f, -0.400f, 0.000f, 0.800f, 0.800f, 0.400f}, {9.000f, -2.400f, -0.150f, -0.150f, 4.800f, 0.300f, 0.300f}}),
                PartPose.offsetAndRotation(0.000f, -9.500f, 2.500f, 0.200f, 0.000f, 0.000f));
        PartDefinition leafy5 = head.addOrReplaceChild("leafy5", cubes(material, new float[][] {{6.000f, -2.200f, -1.000f, 0.000f, 4.400f, 2.000f, 0.400f}, {6.000f, -1.200f, -1.700f, 0.000f, 2.400f, 3.400f, 0.400f}, {6.000f, -2.900f, -0.400f, 0.000f, 0.800f, 0.800f, 0.400f}, {9.000f, -2.400f, -0.150f, -0.150f, 4.800f, 0.300f, 0.300f}}),
                PartPose.offsetAndRotation(-4.000f, -9.000f, 1.500f, 0.200f, 0.000f, 0.700f));
        PartDefinition leafy6 = head.addOrReplaceChild("leafy6", cubes(material, new float[][] {{6.000f, -2.200f, -1.000f, 0.000f, 4.400f, 2.000f, 0.400f}, {6.000f, -1.200f, -1.700f, 0.000f, 2.400f, 3.400f, 0.400f}, {6.000f, -2.900f, -0.400f, 0.000f, 0.800f, 0.800f, 0.400f}, {9.000f, -2.400f, -0.150f, -0.150f, 4.800f, 0.300f, 0.300f}}),
                PartPose.offsetAndRotation(4.000f, -9.000f, 1.500f, 0.200f, 0.000f, -0.700f));
        PartDefinition hair0 = head.addOrReplaceChild("hair0", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 7.000f, 0.600f}}),
                PartPose.offsetAndRotation(-3.200f, -3.000f, 1.800f, 0.100f, 0.000f, -0.160f));
        PartDefinition hair1 = head.addOrReplaceChild("hair1", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 5.000f, 0.600f}}),
                PartPose.offsetAndRotation(3.000f, -3.000f, 1.800f, 0.100f, 0.000f, 0.150f));
        PartDefinition hair2 = head.addOrReplaceChild("hair2", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 4.000f, 0.600f}}),
                PartPose.offsetAndRotation(-2.000f, -3.000f, 1.800f, 0.100f, 0.000f, -0.100f));
        PartDefinition rose = head.addOrReplaceChild("rose", cubes(material, new float[][] {{5.000f, -1.200f, -3.000f, -1.200f, 2.400f, 2.400f, 2.400f}, {1.000f, -2.000f, -0.800f, -2.000f, 4.000f, 1.600f, 4.000f}, {6.000f, 2.200f, -0.200f, -0.800f, 1.600f, 0.400f, 1.600f}, {8.000f, 0.400f, -3.800f, -0.200f, 0.400f, 1.000f, 0.400f}, {6.000f, 0.127f, -0.200f, 2.053f, 1.600f, 0.400f, 1.600f}, {8.000f, -0.015f, -3.800f, 0.371f, 0.400f, 1.000f, 0.400f}, {6.000f, -3.227f, -0.200f, 0.963f, 1.600f, 0.400f, 1.600f}, {8.000f, -0.685f, -3.800f, 0.153f, 0.400f, 1.000f, 0.400f}, {6.000f, -3.227f, -0.200f, -2.563f, 1.600f, 0.400f, 1.600f}, {8.000f, -0.685f, -3.800f, -0.553f, 0.400f, 1.000f, 0.400f}, {6.000f, 0.127f, -0.200f, -3.653f, 1.600f, 0.400f, 1.600f}, {8.000f, -0.015f, -3.800f, -0.771f, 0.400f, 1.000f, 0.400f}}),
                PartPose.offsetAndRotation(0.000f, -6.000f, -0.800f, 1.150f, 0.000f, 0.000f));
        PartDefinition petal0_0 = rose.addOrReplaceChild("petal0_0", cubes(material, new float[][] {{5.000f, -0.660f, -1.440f, -1.100f, 1.320f, 1.440f, 0.550f}, {5.000f, -1.100f, -3.600f, -1.150f, 2.200f, 2.232f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.600f, 0.000f, 0.050f, 0.000f, 0.000f));
        PartDefinition curl0_0 = petal0_0.addOrReplaceChild("curl0_0", cubes(material, new float[][] {{8.000f, -0.924f, -0.900f, -0.050f, 1.848f, 1.000f, 0.550f}, {8.000f, -0.484f, -1.400f, -0.100f, 0.968f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -3.600f, -1.100f, 0.500f, 0.000f, 0.000f));
        PartDefinition petal0_1 = rose.addOrReplaceChild("petal0_1", cubes(material, new float[][] {{5.000f, -0.660f, -1.440f, -1.100f, 1.320f, 1.440f, 0.550f}, {5.000f, -1.100f, -3.600f, -1.150f, 2.200f, 2.232f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.600f, 0.000f, 0.050f, 1.571f, 0.000f));
        PartDefinition curl0_1 = petal0_1.addOrReplaceChild("curl0_1", cubes(material, new float[][] {{8.000f, -0.924f, -0.900f, -0.050f, 1.848f, 1.000f, 0.550f}, {8.000f, -0.484f, -1.400f, -0.100f, 0.968f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -3.600f, -1.100f, 0.500f, 0.000f, 0.000f));
        PartDefinition petal0_2 = rose.addOrReplaceChild("petal0_2", cubes(material, new float[][] {{5.000f, -0.660f, -1.440f, -1.100f, 1.320f, 1.440f, 0.550f}, {5.000f, -1.100f, -3.600f, -1.150f, 2.200f, 2.232f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.600f, 0.000f, 0.050f, 3.142f, 0.000f));
        PartDefinition curl0_2 = petal0_2.addOrReplaceChild("curl0_2", cubes(material, new float[][] {{8.000f, -0.924f, -0.900f, -0.050f, 1.848f, 1.000f, 0.550f}, {8.000f, -0.484f, -1.400f, -0.100f, 0.968f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -3.600f, -1.100f, 0.500f, 0.000f, 0.000f));
        PartDefinition petal0_3 = rose.addOrReplaceChild("petal0_3", cubes(material, new float[][] {{5.000f, -0.660f, -1.440f, -1.100f, 1.320f, 1.440f, 0.550f}, {5.000f, -1.100f, -3.600f, -1.150f, 2.200f, 2.232f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.600f, 0.000f, 0.050f, 4.712f, 0.000f));
        PartDefinition curl0_3 = petal0_3.addOrReplaceChild("curl0_3", cubes(material, new float[][] {{8.000f, -0.924f, -0.900f, -0.050f, 1.848f, 1.000f, 0.550f}, {8.000f, -0.484f, -1.400f, -0.100f, 0.968f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -3.600f, -1.100f, 0.500f, 0.000f, 0.000f));
        PartDefinition petal1_0 = rose.addOrReplaceChild("petal1_0", cubes(material, new float[][] {{4.000f, -0.960f, -1.600f, -1.800f, 1.920f, 1.600f, 0.550f}, {4.000f, -1.600f, -4.000f, -1.850f, 3.200f, 2.480f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.400f, 0.000f, 0.350f, 0.550f, 0.000f));
        PartDefinition curl1_0 = petal1_0.addOrReplaceChild("curl1_0", cubes(material, new float[][] {{8.000f, -1.344f, -0.900f, -0.050f, 2.688f, 1.000f, 0.550f}, {8.000f, -0.704f, -1.400f, -0.100f, 1.408f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.000f, -1.800f, 0.620f, 0.000f, 0.000f));
        PartDefinition petal1_1 = rose.addOrReplaceChild("petal1_1", cubes(material, new float[][] {{4.000f, -0.960f, -1.600f, -1.800f, 1.920f, 1.600f, 0.550f}, {4.000f, -1.600f, -4.000f, -1.850f, 3.200f, 2.480f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.400f, 0.000f, 0.350f, 1.807f, 0.000f));
        PartDefinition curl1_1 = petal1_1.addOrReplaceChild("curl1_1", cubes(material, new float[][] {{8.000f, -1.344f, -0.900f, -0.050f, 2.688f, 1.000f, 0.550f}, {8.000f, -0.704f, -1.400f, -0.100f, 1.408f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.000f, -1.800f, 0.620f, 0.000f, 0.000f));
        PartDefinition petal1_2 = rose.addOrReplaceChild("petal1_2", cubes(material, new float[][] {{4.000f, -0.960f, -1.600f, -1.800f, 1.920f, 1.600f, 0.550f}, {4.000f, -1.600f, -4.000f, -1.850f, 3.200f, 2.480f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.400f, 0.000f, 0.350f, 3.063f, 0.000f));
        PartDefinition curl1_2 = petal1_2.addOrReplaceChild("curl1_2", cubes(material, new float[][] {{8.000f, -1.344f, -0.900f, -0.050f, 2.688f, 1.000f, 0.550f}, {8.000f, -0.704f, -1.400f, -0.100f, 1.408f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.000f, -1.800f, 0.620f, 0.000f, 0.000f));
        PartDefinition petal1_3 = rose.addOrReplaceChild("petal1_3", cubes(material, new float[][] {{4.000f, -0.960f, -1.600f, -1.800f, 1.920f, 1.600f, 0.550f}, {4.000f, -1.600f, -4.000f, -1.850f, 3.200f, 2.480f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.400f, 0.000f, 0.350f, 4.320f, 0.000f));
        PartDefinition curl1_3 = petal1_3.addOrReplaceChild("curl1_3", cubes(material, new float[][] {{8.000f, -1.344f, -0.900f, -0.050f, 2.688f, 1.000f, 0.550f}, {8.000f, -0.704f, -1.400f, -0.100f, 1.408f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.000f, -1.800f, 0.620f, 0.000f, 0.000f));
        PartDefinition petal1_4 = rose.addOrReplaceChild("petal1_4", cubes(material, new float[][] {{4.000f, -0.960f, -1.600f, -1.800f, 1.920f, 1.600f, 0.550f}, {4.000f, -1.600f, -4.000f, -1.850f, 3.200f, 2.480f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.400f, 0.000f, 0.350f, 5.577f, 0.000f));
        PartDefinition curl1_4 = petal1_4.addOrReplaceChild("curl1_4", cubes(material, new float[][] {{8.000f, -1.344f, -0.900f, -0.050f, 2.688f, 1.000f, 0.550f}, {8.000f, -0.704f, -1.400f, -0.100f, 1.408f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.000f, -1.800f, 0.620f, 0.000f, 0.000f));
        PartDefinition petal2_0 = rose.addOrReplaceChild("petal2_0", cubes(material, new float[][] {{4.000f, -1.140f, -1.680f, -2.400f, 2.280f, 1.680f, 0.550f}, {4.000f, -1.900f, -4.200f, -2.450f, 3.800f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.200f, 0.000f, 0.680f, 1.100f, 0.000f));
        PartDefinition curl2_0 = petal2_0.addOrReplaceChild("curl2_0", cubes(material, new float[][] {{8.000f, -1.596f, -0.900f, -0.050f, 3.192f, 1.000f, 0.550f}, {8.000f, -0.836f, -1.400f, -0.100f, 1.672f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.400f, 0.740f, 0.000f, 0.000f));
        PartDefinition petal2_1 = rose.addOrReplaceChild("petal2_1", cubes(material, new float[][] {{4.000f, -1.140f, -1.680f, -2.400f, 2.280f, 1.680f, 0.550f}, {4.000f, -1.900f, -4.200f, -2.450f, 3.800f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.200f, 0.000f, 0.680f, 2.147f, 0.000f));
        PartDefinition curl2_1 = petal2_1.addOrReplaceChild("curl2_1", cubes(material, new float[][] {{8.000f, -1.596f, -0.900f, -0.050f, 3.192f, 1.000f, 0.550f}, {8.000f, -0.836f, -1.400f, -0.100f, 1.672f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.400f, 0.740f, 0.000f, 0.000f));
        PartDefinition petal2_2 = rose.addOrReplaceChild("petal2_2", cubes(material, new float[][] {{4.000f, -1.140f, -1.680f, -2.400f, 2.280f, 1.680f, 0.550f}, {4.000f, -1.900f, -4.200f, -2.450f, 3.800f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.200f, 0.000f, 0.680f, 3.194f, 0.000f));
        PartDefinition curl2_2 = petal2_2.addOrReplaceChild("curl2_2", cubes(material, new float[][] {{8.000f, -1.596f, -0.900f, -0.050f, 3.192f, 1.000f, 0.550f}, {8.000f, -0.836f, -1.400f, -0.100f, 1.672f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.400f, 0.740f, 0.000f, 0.000f));
        PartDefinition petal2_3 = rose.addOrReplaceChild("petal2_3", cubes(material, new float[][] {{4.000f, -1.140f, -1.680f, -2.400f, 2.280f, 1.680f, 0.550f}, {4.000f, -1.900f, -4.200f, -2.450f, 3.800f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.200f, 0.000f, 0.680f, 4.242f, 0.000f));
        PartDefinition curl2_3 = petal2_3.addOrReplaceChild("curl2_3", cubes(material, new float[][] {{8.000f, -1.596f, -0.900f, -0.050f, 3.192f, 1.000f, 0.550f}, {8.000f, -0.836f, -1.400f, -0.100f, 1.672f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.400f, 0.740f, 0.000f, 0.000f));
        PartDefinition petal2_4 = rose.addOrReplaceChild("petal2_4", cubes(material, new float[][] {{4.000f, -1.140f, -1.680f, -2.400f, 2.280f, 1.680f, 0.550f}, {4.000f, -1.900f, -4.200f, -2.450f, 3.800f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.200f, 0.000f, 0.680f, 5.289f, 0.000f));
        PartDefinition curl2_4 = petal2_4.addOrReplaceChild("curl2_4", cubes(material, new float[][] {{8.000f, -1.596f, -0.900f, -0.050f, 3.192f, 1.000f, 0.550f}, {8.000f, -0.836f, -1.400f, -0.100f, 1.672f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.400f, 0.740f, 0.000f, 0.000f));
        PartDefinition petal2_5 = rose.addOrReplaceChild("petal2_5", cubes(material, new float[][] {{4.000f, -1.140f, -1.680f, -2.400f, 2.280f, 1.680f, 0.550f}, {4.000f, -1.900f, -4.200f, -2.450f, 3.800f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.200f, 0.000f, 0.680f, 6.336f, 0.000f));
        PartDefinition curl2_5 = petal2_5.addOrReplaceChild("curl2_5", cubes(material, new float[][] {{8.000f, -1.596f, -0.900f, -0.050f, 3.192f, 1.000f, 0.550f}, {8.000f, -0.836f, -1.400f, -0.100f, 1.672f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.400f, 0.740f, 0.000f, 0.000f));
        PartDefinition petal3_0 = rose.addOrReplaceChild("petal3_0", cubes(material, new float[][] {{4.000f, -1.200f, -1.680f, -2.900f, 2.400f, 1.680f, 0.550f}, {4.000f, -2.000f, -4.200f, -2.950f, 4.000f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.000f, 0.000f, 1.080f, 1.650f, 0.000f));
        PartDefinition curl3_0 = petal3_0.addOrReplaceChild("curl3_0", cubes(material, new float[][] {{8.000f, -1.680f, -0.900f, -0.050f, 3.360f, 1.000f, 0.550f}, {8.000f, -0.880f, -1.400f, -0.100f, 1.760f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.900f, 0.860f, 0.000f, 0.000f));
        PartDefinition petal3_1 = rose.addOrReplaceChild("petal3_1", cubes(material, new float[][] {{4.000f, -1.200f, -1.680f, -2.900f, 2.400f, 1.680f, 0.550f}, {4.000f, -2.000f, -4.200f, -2.950f, 4.000f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.000f, 0.000f, 1.080f, 2.548f, 0.000f));
        PartDefinition curl3_1 = petal3_1.addOrReplaceChild("curl3_1", cubes(material, new float[][] {{8.000f, -1.680f, -0.900f, -0.050f, 3.360f, 1.000f, 0.550f}, {8.000f, -0.880f, -1.400f, -0.100f, 1.760f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.900f, 0.860f, 0.000f, 0.000f));
        PartDefinition petal3_2 = rose.addOrReplaceChild("petal3_2", cubes(material, new float[][] {{4.000f, -1.200f, -1.680f, -2.900f, 2.400f, 1.680f, 0.550f}, {4.000f, -2.000f, -4.200f, -2.950f, 4.000f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.000f, 0.000f, 1.080f, 3.445f, 0.000f));
        PartDefinition curl3_2 = petal3_2.addOrReplaceChild("curl3_2", cubes(material, new float[][] {{8.000f, -1.680f, -0.900f, -0.050f, 3.360f, 1.000f, 0.550f}, {8.000f, -0.880f, -1.400f, -0.100f, 1.760f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.900f, 0.860f, 0.000f, 0.000f));
        PartDefinition petal3_3 = rose.addOrReplaceChild("petal3_3", cubes(material, new float[][] {{4.000f, -1.200f, -1.680f, -2.900f, 2.400f, 1.680f, 0.550f}, {4.000f, -2.000f, -4.200f, -2.950f, 4.000f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.000f, 0.000f, 1.080f, 4.343f, 0.000f));
        PartDefinition curl3_3 = petal3_3.addOrReplaceChild("curl3_3", cubes(material, new float[][] {{8.000f, -1.680f, -0.900f, -0.050f, 3.360f, 1.000f, 0.550f}, {8.000f, -0.880f, -1.400f, -0.100f, 1.760f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.900f, 0.860f, 0.000f, 0.000f));
        PartDefinition petal3_4 = rose.addOrReplaceChild("petal3_4", cubes(material, new float[][] {{4.000f, -1.200f, -1.680f, -2.900f, 2.400f, 1.680f, 0.550f}, {4.000f, -2.000f, -4.200f, -2.950f, 4.000f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.000f, 0.000f, 1.080f, 5.240f, 0.000f));
        PartDefinition curl3_4 = petal3_4.addOrReplaceChild("curl3_4", cubes(material, new float[][] {{8.000f, -1.680f, -0.900f, -0.050f, 3.360f, 1.000f, 0.550f}, {8.000f, -0.880f, -1.400f, -0.100f, 1.760f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.900f, 0.860f, 0.000f, 0.000f));
        PartDefinition petal3_5 = rose.addOrReplaceChild("petal3_5", cubes(material, new float[][] {{4.000f, -1.200f, -1.680f, -2.900f, 2.400f, 1.680f, 0.550f}, {4.000f, -2.000f, -4.200f, -2.950f, 4.000f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.000f, 0.000f, 1.080f, 6.138f, 0.000f));
        PartDefinition curl3_5 = petal3_5.addOrReplaceChild("curl3_5", cubes(material, new float[][] {{8.000f, -1.680f, -0.900f, -0.050f, 3.360f, 1.000f, 0.550f}, {8.000f, -0.880f, -1.400f, -0.100f, 1.760f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.900f, 0.860f, 0.000f, 0.000f));
        PartDefinition petal3_6 = rose.addOrReplaceChild("petal3_6", cubes(material, new float[][] {{4.000f, -1.200f, -1.680f, -2.900f, 2.400f, 1.680f, 0.550f}, {4.000f, -2.000f, -4.200f, -2.950f, 4.000f, 2.604f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -0.000f, 0.000f, 1.080f, 7.036f, 0.000f));
        PartDefinition curl3_6 = petal3_6.addOrReplaceChild("curl3_6", cubes(material, new float[][] {{8.000f, -1.680f, -0.900f, -0.050f, 3.360f, 1.000f, 0.550f}, {8.000f, -0.880f, -1.400f, -0.100f, 1.760f, 0.600f, 0.550f}}),
                PartPose.offsetAndRotation(0.000f, -4.200f, -2.900f, 0.860f, 0.000f, 0.000f));
        PartDefinition armR = torso.addOrReplaceChild("armR", cubes(material, new float[][] {{0.000f, -1.000f, -1.000f, -1.000f, 2.000f, 9.000f, 2.000f}, {1.000f, -1.300f, 0.000f, -1.300f, 2.600f, 2.500f, 2.600f}, {3.000f, -0.500f, 3.500f, -1.150f, 1.000f, 3.000f, 0.300f}, {2.000f, -0.600f, 7.000f, -0.600f, 1.200f, 1.600f, 1.600f}, {9.000f, -1.200f, 2.800f, -1.200f, 2.400f, 0.400f, 2.400f}, {9.000f, -1.200f, 4.700f, -1.200f, 2.400f, 0.400f, 2.400f}, {9.000f, -1.200f, 6.600f, -1.200f, 2.400f, 0.400f, 2.400f}}),
                PartPose.offsetAndRotation(-6.000f, -13.500f, 0.500f, 0.000f, 0.000f, 0.220f));
        PartDefinition avineR = armR.addOrReplaceChild("avineR", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 7.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(-1.300f, 1.000f, 0.000f, 0.000f, 0.000f, -0.120f));
        PartDefinition foreR = armR.addOrReplaceChild("foreR", cubes(material, new float[][] {{3.000f, -0.900f, 0.000f, -0.900f, 1.800f, 9.000f, 1.800f}, {0.000f, -1.150f, 1.000f, -1.150f, 2.300f, 1.000f, 2.300f}, {0.000f, -1.150f, 5.000f, -1.150f, 2.300f, 0.800f, 2.300f}, {3.000f, -1.400f, 8.400f, -0.900f, 2.800f, 1.900f, 1.800f}, {2.000f, -0.300f, 2.200f, -1.100f, 0.600f, 2.600f, 0.300f}, {5.000f, -0.600f, 6.000f, -1.050f, 0.400f, 2.600f, 0.300f}, {5.000f, 0.300f, 3.500f, -1.050f, 0.300f, 3.000f, 0.300f}, {3.000f, -0.800f, 7.000f, 0.700f, 0.300f, 4.000f, 0.300f}, {3.000f, 0.400f, 8.000f, 0.700f, 0.300f, 4.000f, 0.300f}}),
                PartPose.offsetAndRotation(0.000f, 8.000f, 0.000f, -0.250f, 0.000f, -0.050f));
        PartDefinition fingerR0 = foreR.addOrReplaceChild("fingerR0", cubes(material, new float[][] {{0.000f, -0.300f, 0.000f, -0.400f, 0.600f, 2.400f, 0.700f}}),
                PartPose.offsetAndRotation(-1.100f, 10.000f, -0.300f, -0.100f, 0.000f, 0.120f));
        PartDefinition nailR0 = fingerR0.addOrReplaceChild("nailR0", cubes(material, new float[][] {{0.000f, -0.250f, 0.000f, -0.300f, 0.500f, 1.400f, 0.500f}, {7.000f, -0.180f, 1.300f, -0.350f, 0.360f, 1.200f, 0.360f}}),
                PartPose.offsetAndRotation(0.000f, 2.300f, 0.000f, -0.450f, 0.000f, 0.000f));
        PartDefinition fingerR1 = foreR.addOrReplaceChild("fingerR1", cubes(material, new float[][] {{0.000f, -0.300f, 0.000f, -0.400f, 0.600f, 2.400f, 0.700f}}),
                PartPose.offsetAndRotation(0.000f, 10.000f, -0.300f, -0.100f, 0.000f, 0.000f));
        PartDefinition nailR1 = fingerR1.addOrReplaceChild("nailR1", cubes(material, new float[][] {{0.000f, -0.250f, 0.000f, -0.300f, 0.500f, 1.400f, 0.500f}, {7.000f, -0.180f, 1.300f, -0.350f, 0.360f, 1.500f, 0.360f}}),
                PartPose.offsetAndRotation(0.000f, 2.300f, 0.000f, -0.450f, 0.000f, 0.000f));
        PartDefinition fingerR2 = foreR.addOrReplaceChild("fingerR2", cubes(material, new float[][] {{0.000f, -0.300f, 0.000f, -0.400f, 0.600f, 2.400f, 0.700f}}),
                PartPose.offsetAndRotation(1.100f, 10.000f, -0.300f, -0.100f, 0.000f, -0.120f));
        PartDefinition nailR2 = fingerR2.addOrReplaceChild("nailR2", cubes(material, new float[][] {{0.000f, -0.250f, 0.000f, -0.300f, 0.500f, 1.400f, 0.500f}, {7.000f, -0.180f, 1.300f, -0.350f, 0.360f, 1.200f, 0.360f}}),
                PartPose.offsetAndRotation(0.000f, 2.300f, 0.000f, -0.450f, 0.000f, 0.000f));
        PartDefinition thumbR = foreR.addOrReplaceChild("thumbR", cubes(material, new float[][] {{0.000f, -0.300f, 0.000f, -0.300f, 0.600f, 2.000f, 0.600f}, {7.000f, -0.180f, 1.900f, -0.300f, 0.360f, 1.200f, 0.360f}}),
                PartPose.offsetAndRotation(1.300f, 8.800f, -0.200f, -0.300f, 0.000f, -0.600f));
        PartDefinition armL = torso.addOrReplaceChild("armL", cubes(material, new float[][] {{0.000f, -1.000f, -1.000f, -1.000f, 2.000f, 9.000f, 2.000f}, {1.000f, -1.300f, 0.000f, -1.300f, 2.600f, 2.500f, 2.600f}, {3.000f, -0.500f, 3.500f, -1.150f, 1.000f, 3.000f, 0.300f}, {2.000f, -0.600f, 7.000f, -0.600f, 1.200f, 1.600f, 1.600f}, {9.000f, -1.200f, 2.800f, -1.200f, 2.400f, 0.400f, 2.400f}, {9.000f, -1.200f, 4.700f, -1.200f, 2.400f, 0.400f, 2.400f}, {9.000f, -1.200f, 6.600f, -1.200f, 2.400f, 0.400f, 2.400f}}),
                PartPose.offsetAndRotation(6.000f, -13.500f, 0.500f, 0.000f, 0.000f, -0.220f));
        PartDefinition avineL = armL.addOrReplaceChild("avineL", cubes(material, new float[][] {{9.000f, -0.300f, 0.000f, -0.300f, 0.600f, 7.000f, 0.600f}, {6.000f, -1.500f, 1.300f, -0.200f, 1.300f, 0.900f, 0.300f}, {6.000f, 0.200f, 3.600f, -0.200f, 1.300f, 0.900f, 0.300f}}),
                PartPose.offsetAndRotation(1.300f, 1.000f, 0.000f, 0.000f, 0.000f, 0.120f));
        PartDefinition foreL = armL.addOrReplaceChild("foreL", cubes(material, new float[][] {{0.000f, -0.900f, 0.000f, -0.900f, 1.800f, 9.000f, 1.800f}, {0.000f, -1.150f, 1.000f, -1.150f, 2.300f, 1.000f, 2.300f}, {0.000f, -1.150f, 5.000f, -1.150f, 2.300f, 0.800f, 2.300f}, {0.000f, -1.400f, 8.400f, -0.900f, 2.800f, 1.900f, 1.800f}, {2.000f, -0.300f, 2.200f, -1.100f, 0.600f, 2.600f, 0.300f}, {5.000f, -0.600f, 6.000f, -1.050f, 0.400f, 2.600f, 0.300f}, {5.000f, 0.300f, 3.500f, -1.050f, 0.300f, 3.000f, 0.300f}, {9.000f, -0.800f, 7.000f, 0.700f, 0.300f, 4.000f, 0.300f}, {9.000f, 0.400f, 8.000f, 0.700f, 0.300f, 4.000f, 0.300f}}),
                PartPose.offsetAndRotation(0.000f, 8.000f, 0.000f, -0.250f, 0.000f, 0.050f));
        PartDefinition fingerL0 = foreL.addOrReplaceChild("fingerL0", cubes(material, new float[][] {{0.000f, -0.300f, 0.000f, -0.400f, 0.600f, 2.400f, 0.700f}}),
                PartPose.offsetAndRotation(-1.100f, 10.000f, -0.300f, -0.100f, 0.000f, 0.120f));
        PartDefinition nailL0 = fingerL0.addOrReplaceChild("nailL0", cubes(material, new float[][] {{0.000f, -0.250f, 0.000f, -0.300f, 0.500f, 1.400f, 0.500f}, {7.000f, -0.180f, 1.300f, -0.350f, 0.360f, 1.200f, 0.360f}}),
                PartPose.offsetAndRotation(0.000f, 2.300f, 0.000f, -0.450f, 0.000f, 0.000f));
        PartDefinition fingerL1 = foreL.addOrReplaceChild("fingerL1", cubes(material, new float[][] {{0.000f, -0.300f, 0.000f, -0.400f, 0.600f, 2.400f, 0.700f}}),
                PartPose.offsetAndRotation(0.000f, 10.000f, -0.300f, -0.100f, 0.000f, 0.000f));
        PartDefinition nailL1 = fingerL1.addOrReplaceChild("nailL1", cubes(material, new float[][] {{0.000f, -0.250f, 0.000f, -0.300f, 0.500f, 1.400f, 0.500f}, {7.000f, -0.180f, 1.300f, -0.350f, 0.360f, 1.500f, 0.360f}}),
                PartPose.offsetAndRotation(0.000f, 2.300f, 0.000f, -0.450f, 0.000f, 0.000f));
        PartDefinition fingerL2 = foreL.addOrReplaceChild("fingerL2", cubes(material, new float[][] {{0.000f, -0.300f, 0.000f, -0.400f, 0.600f, 2.400f, 0.700f}}),
                PartPose.offsetAndRotation(1.100f, 10.000f, -0.300f, -0.100f, 0.000f, -0.120f));
        PartDefinition nailL2 = fingerL2.addOrReplaceChild("nailL2", cubes(material, new float[][] {{0.000f, -0.250f, 0.000f, -0.300f, 0.500f, 1.400f, 0.500f}, {7.000f, -0.180f, 1.300f, -0.350f, 0.360f, 1.200f, 0.360f}}),
                PartPose.offsetAndRotation(0.000f, 2.300f, 0.000f, -0.450f, 0.000f, 0.000f));
        PartDefinition thumbL = foreL.addOrReplaceChild("thumbL", cubes(material, new float[][] {{0.000f, -0.300f, 0.000f, -0.300f, 0.600f, 2.000f, 0.600f}, {7.000f, -0.180f, 1.900f, -0.300f, 0.360f, 1.200f, 0.360f}}),
                PartPose.offsetAndRotation(-1.300f, 8.800f, -0.200f, -0.300f, 0.000f, 0.600f));
        BloomTitanDetails.add(root, material);
        // 64 units across a 256px texture = 4 pixels of detail for every model unit
        return LayerDefinition.create(mesh, 64, 64).bakeRoot();
    }

    static void render(PoseStack pose, MultiBufferSource buffers, int light, Zombie titan, float partial) {
        if (roots == null) {
            roots = new ModelPart[MATERIALS.length];
            for (int i = 0; i < roots.length; i++) roots[i] = build(i);
        }
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(180 - Mth.rotLerp(partial, titan.yBodyRotO, titan.yBodyRot)));
        float size = titan.getScale() * VISUAL;
        pose.scale(size, size, size);
        if (titan.deathTime > 0) { // topples backwards
            pose.mulPose(Axis.XP.rotationDegrees(Math.min(1, (titan.deathTime + partial) / 18) * 88));
        }
        pose.scale(-1, -1, 1);
        pose.translate(0, -1.501F, 0);
        int overlay = LivingEntityRenderer.getOverlayCoords(titan, 0);
        // Darker with every 5% lost. At 35% he swaps to the charred, torn textures
        int burn = ZombiePhase.burn(titan);
        boolean burnt = ZombiePhase.burnt(titan);
        float shade = burnt ? 1 - (burn - 13) * 0.035F : 1 - burn * 0.032F;
        int tint = color(shade, shade * (burnt ? 0.92F : 0.9F), shade * (burnt ? 0.9F : 0.84F));
        String folder = burnt ? "textures/boss/burnt/" : "textures/boss/";
        // Glowing cracks appear and brighten, then die down in the last 10%
        float heat = ZombiePhase.exhausted(titan) ? 0.2F : Math.max(0, (burn - 3) / 14.0F);
        if (ZombiePhase.frenzied(titan)) heat = 0.8F + Mth.sin((titan.tickCount + partial) * 0.5F) * 0.2F;
        int ember = color(Math.min(1, heat), Math.min(1, heat), Math.min(1, heat));
        for (int i = 0; i < roots.length; i++) {
            animate(roots[i], titan, partial);
            boolean glows = MATERIALS[i].equals("heart") || MATERIALS[i].equals("pollen");
            roots[i].render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath(
                    ZombieEvolution.MODID, folder + MATERIALS[i] + ".png"))),
                    glows ? net.minecraft.client.renderer.LightTexture.FULL_BRIGHT : light, overlay,
                    glows ? -1 : tint);
            if (heat > 0 && ZombieGraphics.pick(0, 1, 1) > 0 && (MATERIALS[i].equals("bark") || MATERIALS[i].equals("bone")
                    || MATERIALS[i].equals("flesh") || MATERIALS[i].equals("vine"))) {
                roots[i].render(pose, buffers.getBuffer(RenderType.eyes(ResourceLocation.fromNamespaceAndPath(
                        ZombieEvolution.MODID, "textures/boss/embers.png"))),
                        net.minecraft.client.renderer.LightTexture.FULL_BRIGHT, overlay, ember);
            }
        }
        pose.popPose();
    }

    private static int color(float r, float g, float b) {
        return 0xFF000000 | (int) (r * 255) << 16 | (int) (g * 255) << 8 | (int) (b * 255);
    }

    private static void animate(ModelPart root, Zombie titan, float partial) {
        root.getAllParts().forEach(ModelPart::resetPose);
        ModelPart torso = root.getChild("torso"), head = torso.getChild("head"), rose = head.getChild("rose");
        ModelPart right = torso.getChild("armR"), left = torso.getChild("armL");
        float age = titan.tickCount + partial;
        float walk = titan.walkAnimation.position(partial) * 0.55F;
        float speed = Math.min(1, titan.walkAnimation.speed(partial));
        float emerge = ZombieCutsceneClient.emerge(titan.getId(), partial); // -1 outside the cutscene

        // A walk that turns into a heavy, leaning charge as he picks up speed
        float move = Math.min(1, speed * 2.5F); // 0 standing still
        float run = Mth.clamp((speed - 0.2F) / 0.4F, 0, 1);
        float cos = Mth.cos(walk), sin = Mth.sin(walk);
        float stride = move * (0.55F + 0.45F * run);
        ModelPart legR = root.getChild("legR"), legL = root.getChild("legL");
        legR.xRot = cos * stride - 0.15F * run;
        legL.xRot = -cos * stride - 0.15F * run;
        // the knee folds while that leg swings forward
        legR.getChild("shinR").xRot = Math.max(0, sin) * move * (0.7F + 0.9F * run) + 0.15F * run;
        legL.getChild("shinL").xRot = Math.max(0, -sin) * move * (0.7F + 0.9F * run) + 0.15F * run;
        float drop = cos * cos * (1.0F + 2.0F * run) * move; // sinks as each foot lands
        legR.y += drop;
        legL.y += drop;
        torso.y += drop;
        torso.xRot += Mth.sin(age * 0.06F) * 0.04F + 0.4F * run;
        torso.yRot += cos * 0.2F * move; // shoulders twist against the hips
        torso.zRot += sin * 0.07F * move;
        head.xRot -= 0.3F * run; // eyes stay on you
        head.yRot -= cos * 0.15F * move;
        head.zRot += Mth.sin(age * 0.045F) * 0.12F * (1 - run);
        right.xRot = -cos * move * (0.6F + 0.5F * run) - 0.25F * run;
        left.xRot = cos * move * (0.6F + 0.5F * run) - 0.25F * run;
        right.zRot += 0.2F * run;
        left.zRot -= 0.2F * run;
        right.getChild("foreR").xRot -= run * (0.8F + Math.max(0, cos) * 0.4F);
        left.getChild("foreL").xRot -= run * (0.8F + Math.max(0, -cos) * 0.4F);
        for (int i = 0; i < 8; i++) torso.getChild("tvine" + i).xRot += 0.5F * run; // vines stream behind

        float beat = 1 + Math.max(0, Mth.sin(age * 0.3F)) * 0.18F; // the heart thumps
        ModelPart heart = torso.getChild("beat");
        heart.xScale = beat;
        heart.yScale = beat;
        heart.zScale = beat;
        for (int i = 0; i < 8; i++) { // vines sway
            torso.getChild("tvine" + i).xRot += Mth.sin(age * 0.07F + i) * 0.08F;
        }

        for (int whip = 0; whip < 4; whip++) { // back tendrils writhe, and lash when it attacks
            ModelPart segment = torso;
            for (int k = 0; k < 6; k++) {
                segment = segment.getChild("whip" + whip + "_" + k);
                segment.xRot += Mth.sin(age * 0.11F - k * 0.7F + whip * 1.7F) * 0.13F;
                segment.zRot += Mth.cos(age * 0.08F - k * 0.6F + whip) * 0.1F;
            }
        }

        int burn = ZombiePhase.burn(titan);
        boolean burnt = ZombiePhase.burnt(titan);
        for (int ring = 0; ring < 4; ring++) {
            for (int i = 0; i < 4 + ring; i++) {
                ModelPart petal = rose.getChild("petal" + ring + "_" + i);
                if (emerge >= 0) { // a closed bud that bursts open ring by ring, outside first
                    float open = Mth.clamp((emerge - 1 - (3 - ring) * 0.012F) / 0.05F, 0, 1);
                    petal.xRot *= Mth.lerp(open, 0.1F, 1.25F);
                }
                // petals fall off one by one, outer ones first. Visibility is set every frame
                petal.visible = (ring * 7 + i * 5) % 23 >= burn - 4;
            }
        }
        head.getChild("d_crownR").visible = !burnt; // one antler snaps off
        for (int i = 0; i < 7; i++) head.getChild("leafy" + i).visible = i % 3 >= (burn - 6) / 3;
        for (int i = 0; i < 8; i++) torso.getChild("tvine" + i).visible = !burnt || i % 2 == 0;

        boolean striking = ZombieVineRenderer.striking(titan.getId());
        for (int whip = 0; whip < 4; whip++) torso.getChild("whip" + whip + "_0").visible = !striking
                && !(whip == 1 && ZombieArms.gunning(titan.getId()))
                && !ZombieDeathClient.active(titan.getId()); // drawn turning on him instead

        if (emerge < 0) {
            if (ZombiePhase.exhausted(titan)) { // slumped and barely standing
                torso.xRot += 0.45F;
                head.xRot += 0.5F;
                right.xRot *= 0.3F;
                left.xRot *= 0.3F;
                right.zRot -= 0.15F;
            } else {
                float shake = ZombiePhase.frenzied(titan) ? 0.09F : ZombiePhase.anger(titan) * 0.006F;
                torso.zRot += Mth.sin(age * 1.9F) * shake;
                head.zRot += Mth.sin(age * 2.7F) * shake * 2;
                if (burnt) { // hunched, one shoulder wrenched out
                    torso.xRot += 0.2F;
                    left.zRot -= 0.3F;
                    head.zRot += 0.22F;
                }
            }
        }

        if (emerge >= 0) ZombieBossAnimation.emerge(root, emerge, age);
        else ZombieBossAnimation.fight(root, titan, partial);
    }
}
