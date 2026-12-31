package com.example.zombieevolution;

import java.util.LinkedHashSet;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

// Turns the land around the arena into zombie petals, a few chunks at a time. Each chunk only once
public class ZombiePetalSpread {
    private static final int RADIUS = 500;
    private static final int DEPTH = 16;       // how far below the ground it reaches
    private static final int ARENA = 28;       // the arena itself is left alone
    private static final long BUDGET = 4_000_000L; // nanoseconds of work per tick

    private final LinkedHashSet<Long> waiting = new LinkedHashSet<>();

    private ChunkPos current; // the chunk being changed, a column at a time
    private int column;

    ZombiePetalSpread() {
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void tick(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        BlockPos center = ZombieBoss.arenaCenter(level);
        if (center == null) {
            waiting.clear();
            current = null;
            return;
        }
        Done done = level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Done::new, Done::load), "zombieevolution_petals");

        if (event.getServer().getTickCount() % 20 == 0) { // queue chunks near players
            int view = event.getServer().getPlayerList().getViewDistance();
            for (ServerPlayer player : level.players()) {
                ChunkPos at = player.chunkPosition();
                for (int x = at.x - view; x <= at.x + view; x++) {
                    for (int z = at.z - view; z <= at.z + view; z++) {
                        double dx = x * 16 + 8 - center.getX(), dz = z * 16 + 8 - center.getZ();
                        long key = ChunkPos.asLong(x, z);
                        if (dx * dx + dz * dz <= RADIUS * RADIUS && !done.chunks.contains(key)
                                && (current == null || key != current.toLong())) waiting.add(key);
                    }
                }
            }
        }

        long start = System.nanoTime();
        while (System.nanoTime() - start < BUDGET) {
            if (current == null) {
                var queue = waiting.iterator();
                if (!queue.hasNext()) return;
                current = new ChunkPos(queue.next());
                queue.remove();
                column = 0;
            }
            if (level.getChunkSource().getChunkNow(current.x, current.z) == null) {
                current = null; // unloaded: queued again later
                continue;
            }
            convert(level, current.getMinBlockX() + (column >> 4), current.getMinBlockZ() + (column & 15), center);
            if (++column == 256) {
                done.chunks.add(current.toLong());
                done.setDirty();
                current = null;
            }
        }
    }

    private static void convert(ServerLevel level, int x, int z, BlockPos center) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int dx = x - center.getX(), dz = z - center.getZ();
        if (dx * dx + dz * dz <= ARENA * ARENA) return;
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        int ground = top - 1; // look under trees and plants
        while (ground > level.getMinBuildHeight()) {
            BlockState state = level.getBlockState(pos.set(x, ground, z));
            if (!state.isAir() && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)
                    && !state.getCollisionShape(level, pos).isEmpty()) break;
            ground--;
        }
        for (int y = Math.max(level.getMinBuildHeight(), ground - DEPTH); y < top; y++) {
            change(level, pos.set(x, y, z));
        }
    }

    private static void change(ServerLevel level, BlockPos.MutableBlockPos pos) {
        BlockState state = level.getBlockState(pos);
        // Keeps air, chests and other containers, bedrock, portal frames and blocks already changed
        if (state.isAir() || state.hasBlockEntity() || state.getDestroySpeed(level, pos) < 0
                || state.is(ZombieBlocks.PETAL_BLOCK.get())) return;

        BlockState petals;
        if (state.getBlock() instanceof VineBlock) {
            petals = ZombieBlocks.VINE.get().withPropertiesOf(state);
        } else if (!state.getCollisionShape(level, pos).isEmpty()) {
            petals = ZombieBlocks.PETAL_BLOCK.get().defaultBlockState();
        } else if (state.getBlock() instanceof BushBlock && state.getFluidState().isEmpty()) {
            boolean supported = level.getBlockState(pos.below()).is(ZombieBlocks.PETAL_BLOCK.get());
            petals = !supported ? net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()
                    : state.getBlock() instanceof FlowerBlock ? ZombieBlocks.BLOOM.get().defaultBlockState()
                    : ZombieBlocks.LITTER.get().defaultBlockState();
        } else {
            return; // water, lava, torches and the like
        }
        // No neighbour updates, so nothing pops off or starts flowing
        level.setBlock(pos, petals, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    static class Done extends SavedData {
        final LongOpenHashSet chunks = new LongOpenHashSet();

        static Done load(CompoundTag tag, HolderLookup.Provider registries) {
            Done done = new Done();
            for (long chunk : tag.getLongArray("chunks")) done.chunks.add(chunk);
            return done;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putLongArray("chunks", chunks.toLongArray());
            return tag;
        }
    }
}
