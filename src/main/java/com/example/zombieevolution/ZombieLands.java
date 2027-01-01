package com.example.zombieevolution;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

import com.example.zombieevolution.mixin.RandomStateAccessor;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

// The guaranteed country around 0, 0: desert north, flower field east, plains south and middle,
// fungal village west. Only worlds created with this version get it
public final class ZombieLands {
    static final BlockPos TEMPLE = new BlockPos(0, 68, -300);
    static final BlockPos VILLAGE = new BlockPos(-300, 68, 0);

    private static volatile Object source; // the overworld's biome source, null when switched off
    private static volatile Holder<Biome> desert, plains, flowers, fungal;

    static void register() {
        NeoForge.EVENT_BUS.addListener(ZombieLands::started);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> source = null);
    }

    private static Path marker(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("zombieevolution_lands.txt");
    }

    public static void activate(ServerLevel level, RandomState random) {
        if (level.dimension() != Level.OVERWORLD) return;
        source = null;
        MinecraftServer server = level.getServer();
        var stem = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM).get(LevelStem.OVERWORLD);
        if (stem == null || !(stem.generator() instanceof NoiseBasedChunkGenerator generator)
                || !(generator.getBiomeSource() instanceof MultiNoiseBiomeSource biomes)) return; // flat and custom worlds
        Path marker = marker(server);
        if (!Files.exists(marker)) {
            if (level.getLevelData().getGameTime() > 0) return; // an existing world is left as it is
            try {
                Files.writeString(marker, "new");
            } catch (IOException e) {
                return;
            }
        }
        desert = holder(server, Biomes.DESERT);
        plains = holder(server, Biomes.PLAINS);
        flowers = holder(server, own("flower_field"));
        fungal = holder(server, own("fungal_grounds"));

        NoiseRouter r = random.router();
        ((RandomStateAccessor) (Object) random).zombieevolution$setRouter(new NoiseRouter(
                r.barrierNoise(), r.fluidLevelFloodednessNoise(), r.fluidLevelSpreadNoise(), r.lavaNoise(),
                r.temperature(), r.vegetation(), r.continents(), r.erosion(), r.depth(), r.ridges(),
                new Flatten(r.initialDensityWithoutJaggedness()), new Flatten(r.finalDensity()),
                r.veinToggle(), r.veinRidged(), r.veinGap()));
        source = biomes;
    }

    private static ResourceKey<Biome> own(String name) {
        return ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, name));
    }

    private static Holder<Biome> holder(MinecraftServer server, ResourceKey<Biome> key) {
        return server.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(key);
    }

    private static double radius(int x, int z) {
        return Math.sqrt((double) x * x + (double) z * z) + 14 * Math.sin(x * 0.021) + 14 * Math.sin(z * 0.017);
    }

    public static Holder<Biome> biome(Object asking, int x, int y, int z) {
        if (asking != source || y < 40 || Math.abs(x) > 600 || Math.abs(z) > 600 || radius(x, z) > 525) return null;
        double wx = x + 30 * Math.sin(z * 0.02), wz = z + 30 * Math.sin(x * 0.023);
        if (wx * wx + wz * wz < 90 * 90) return plains;
        if (Math.abs(wz) > Math.abs(wx)) return wz < 0 ? desert : plains;
        return wx > 0 ? flowers : fungal;
    }

    public static Set<Holder<Biome>> possible(Object asking, Set<Holder<Biome>> normal) {
        if (asking != source) return normal;
        var all = new LinkedHashSet<>(normal);
        all.add(desert);
        all.add(plains);
        all.add(flowers);
        all.add(fungal);
        return all;
    }

    // Height of the ground (first air block): gentle hills, dunes in the north, level at the two landmarks
    private static double height(int x, int z) {
        double h = 2.5 * Math.sin(x * 0.031) * Math.sin(z * 0.027);
        if (z < -Math.abs(x)) h += 4 * Math.max(0, Math.sin((x + z * 0.5) * 0.07));
        double near = Math.min(Math.hypot(x - TEMPLE.getX(), z - TEMPLE.getZ()),
                Math.hypot(x - VILLAGE.getX(), z - VILLAGE.getZ()));
        return 68 + h * Mth.clamp((near - 75) / 40, 0, 1);
    }

    static boolean nearLandmark(BlockPos pos) {
        return source != null && (Math.hypot(pos.getX() - TEMPLE.getX(), pos.getZ() - TEMPLE.getZ()) < 130
                || Math.hypot(pos.getX() - VILLAGE.getX(), pos.getZ() - VILLAGE.getZ()) < 130);
    }

    // Blends the normal terrain into flat dry land; deep caves are untouched
    private record Flatten(DensityFunction inner) implements DensityFunction {
        @Override
        public double compute(FunctionContext at) {
            double normal = inner.compute(at);
            int x = at.blockX(), y = at.blockY(), z = at.blockZ();
            if (y <= 40 || Math.abs(x) > 620 || Math.abs(z) > 620) return normal;
            double weight = Mth.clamp((560 - radius(x, z)) / 70, 0, 1) * Mth.clamp((y - 40) / 14.0, 0, 1);
            if (weight <= 0) return normal;
            return Mth.lerp(weight, normal, Mth.clamp((height(x, z) - y) * 0.12, -1, 1));
        }

        @Override
        public void fillArray(double[] values, ContextProvider provider) {
            provider.fillAllDirectly(values, this);
        }

        @Override
        public DensityFunction mapAll(Visitor visitor) {
            return visitor.apply(new Flatten(inner.mapAll(visitor)));
        }

        @Override
        public double minValue() {
            return Math.min(inner.minValue(), -1);
        }

        @Override
        public double maxValue() {
            return Math.max(inner.maxValue(), 1);
        }

        @Override
        public KeyDispatchDataCodec<? extends DensityFunction> codec() {
            return inner.codec();
        }
    }

    // Once per new world: build the temple and village and put spawn at 0, 0
    private static void started(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        Path marker = marker(server);
        try {
            if (source == null || Files.readString(marker).equals("built")) return;
            ServerLevel level = server.overworld();
            ZombieLandmarks.temple(level, TEMPLE);
            ZombieLandmarks.village(level, VILLAGE);
            level.getChunk(0, 0);
            level.setDefaultSpawnPos(level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, BlockPos.ZERO), 0);
            Files.writeString(marker, "built");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
