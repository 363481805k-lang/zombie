package com.example.zombieevolution;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.util.INBTSerializable;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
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
    private static final int RADIUS = 60;
    private static final int DEPTH = 16;       // how far below the ground it reaches
    private static final int ARENA = 38;       // the arena itself is left alone
    private static final long BUDGET = 4_000_000L; // nanoseconds of work per tick

    private final LinkedHashSet<Long> waiting = new LinkedHashSet<>();

    private ChunkPos current; // the chunk being changed, a column at a time
    private int column;

    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, ZombieEvolution.MODID);
    // Saved with each chunk: what every changed block used to be
    private static final Supplier<AttachmentType<Originals>> ORIGINALS = ATTACHMENTS.register("originals",
            () -> AttachmentType.serializable(Originals::new).build());

    private ChunkPos healing; // the chunk being turned back
    private int healStep;
    private boolean healStarted; // the spreading queue is thrown away once, when healing begins

    ZombiePetalSpread(IEventBus modBus) {
        ATTACHMENTS.register(modBus);
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void tick(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        BlockPos center = ZombieBoss.arenaCenter(level);
        if (center == null) {
            waiting.clear();
            current = null;
            healStarted = false;
            return;
        }
        Done done = level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Done::new, Done::load), "zombieevolution_petals");

        if (done.restoring) {
            if (!healStarted) {
                waiting.clear();
                current = null;
                healing = null;
                healStarted = true;
            }
            heal(level, done, center);
            return;
        }

        healStarted = false;
        if (event.getServer().getTickCount() % 20 == 0) { // queue chunks near players
            int view = event.getServer().getPlayerList().getViewDistance();
            for (ServerPlayer player : level.players()) {
                ChunkPos at = player.chunkPosition();
                for (int x = at.x - view; x <= at.x + view; x++) {
                    for (int z = at.z - view; z <= at.z + view; z++) {
                        double dx = x * 16 + 8 - center.getX(), dz = z * 16 + 8 - center.getZ();
                        long key = ChunkPos.asLong(x, z);
                        if (dx * dx + dz * dz <= (RADIUS + 12) * (RADIUS + 12) && !done.chunks.contains(key)
                                && (current == null || key != current.toLong())) waiting.add(key);
                    }
                }
            }
        }

        long start = System.nanoTime();
        long budget = ZombieBoss.alive() ? BUDGET * 135 / 100 : BUDGET; // 35% faster while the Titan lives
        while (System.nanoTime() - start < budget) {
            if (current == null) {
                var queue = waiting.iterator();
                if (!queue.hasNext()) return;
                current = new ChunkPos(queue.next());
                queue.remove();
                column = 0;
                done.touched.add(current.toLong());
                done.setDirty();
            }
            if (level.getChunkSource().getChunkNow(current.x, current.z) == null) {
                current = null; // unloaded: queued again later
                continue;
            }
            LevelChunk chunk = level.getChunk(current.x, current.z);
            convert(level, chunk, current.getMinBlockX() + (column >> 4), current.getMinBlockZ() + (column & 15), center);
            if (++column == 256) {
                sprout(level, chunk, current, center);
                done.chunks.add(current.toLong());
                done.setDirty();
                current = null;
            }
        }
    }

    private static void convert(ServerLevel level, LevelChunk chunk, int x, int z, BlockPos center) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int dx = x - center.getX(), dz = z - center.getZ();
        if (dx * dx + dz * dz <= ARENA * ARENA || dx * dx + dz * dz > RADIUS * RADIUS) return;
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        int ground = top - 1; // look under trees and plants
        while (ground > level.getMinBuildHeight()) {
            BlockState state = level.getBlockState(pos.set(x, ground, z));
            if (!state.isAir() && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)
                    && !state.getCollisionShape(level, pos).isEmpty()) break;
            ground--;
        }
        for (int y = Math.max(level.getMinBuildHeight(), ground - DEPTH); y < top; y++) {
            change(level, chunk, pos.set(x, y, z));
        }
    }

    private static void change(ServerLevel level, LevelChunk chunk, BlockPos.MutableBlockPos pos) {
        BlockState state = level.getBlockState(pos);
        // Keeps air, chests and other containers, bedrock, portal frames and blocks already changed
        if (state.isAir() || state.hasBlockEntity() || state.getDestroySpeed(level, pos) < 0
                || state.is(ZombieBlocks.PETAL_BLOCK.get())
                || ZombiePlaced.is(level, pos)) return;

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
        chunk.getData(ORIGINALS).add(pos, state);
        chunk.setUnsaved(true);
        // No neighbour updates, so nothing pops off or starts flowing
        level.setBlock(pos, petals, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    // Stems wrapped in vines pushing up out of the petals. Kept off the chunk's edges so that every
    // block is remembered, and later healed, by this chunk
    private static void sprout(ServerLevel level, LevelChunk chunk, ChunkPos at, BlockPos center) {
        var random = level.random;
        for (int lx = 1; lx < 15; lx++) {
            for (int lz = 1; lz < 15; lz++) {
                if (random.nextInt(40) != 0) continue;
                int x = at.getMinBlockX() + lx, z = at.getMinBlockZ() + lz;
                int dx = x - center.getX(), dz = z - center.getZ();
                int d = dx * dx + dz * dz;
                if (d <= (ARENA + 1) * (ARENA + 1) || d > (RADIUS - 1) * (RADIUS - 1)) continue;
                BlockPos base = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
                if (!level.getBlockState(base.below()).is(ZombieBlocks.PETAL_BLOCK.get())) continue;
                int height = 2 + random.nextInt(3);
                var room = new net.minecraft.world.phys.AABB(base).expandTowards(0, height, 0).inflate(1);
                if (!level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, room).isEmpty()) continue;
                for (int y = 0; y < height; y++) {
                    BlockPos stem = base.above(y);
                    if (!grow(level, chunk, stem, ZombieBlocks.ROT_STEM.get().defaultBlockState())) break;
                    for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                        if (random.nextInt(4) == 0) continue;
                        grow(level, chunk, stem.relative(side), ZombieBlocks.VINE.get().defaultBlockState()
                                .setValue(VineBlock.getPropertyForFace(side.getOpposite()), true));
                    }
                }
            }
        }
    }

    // Only fills air and small plants, and remembers what was there
    private static boolean grow(ServerLevel level, LevelChunk chunk, BlockPos pos, BlockState state) {
        BlockState before = level.getBlockState(pos);
        if (ZombiePlaced.is(level, pos)) return false;
        if (!before.isAir() && !before.is(ZombieBlocks.LITTER.get()) && !before.is(ZombieBlocks.BLOOM.get())) return false;
        chunk.getData(ORIGINALS).add(pos, before);
        chunk.setUnsaved(true);
        put(level, pos, state);
        return true;
    }

    // Called when the boss is beaten
    static void restore(ServerLevel level) {
        Done done = level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Done::new, Done::load), "zombieevolution_petals");
        if (done.restoring) return;
        done.restoring = true;
        done.radius = ARENA;
        done.setDirty();
    }

    // A ring of normal ground that widens from the arena, 8 blocks a second
    private void heal(ServerLevel level, Done done, BlockPos center) {
        if (level.getServer().getTickCount() % 20 == 0) {
            if (done.radius < RADIUS + 16) {
                done.radius += 8;
                done.setDirty();
            }
            var all = new LongOpenHashSet(done.chunks);
            all.addAll(done.touched);
            for (long key : all) {
                ChunkPos at = new ChunkPos(key);
                double dx = at.getMiddleBlockX() - center.getX(), dz = at.getMiddleBlockZ() - center.getZ();
                if (dx * dx + dz * dz <= (double) done.radius * done.radius
                        && level.getChunkSource().getChunkNow(at.x, at.z) != null) waiting.add(key);
            }
        }

        long start = System.nanoTime();
        while (System.nanoTime() - start < BUDGET) {
            if (healing == null) {
                var queue = waiting.iterator();
                if (!queue.hasNext()) return;
                healing = new ChunkPos(queue.next());
                queue.remove();
                healStep = 0;
                // never touch a chunk the petals did not reach
                if (!done.chunks.contains(healing.toLong()) && !done.touched.contains(healing.toLong())) {
                    healing = null;
                    continue;
                }
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(healing.x, healing.z);
            if (chunk == null) {
                healing = null; // unloaded: queued again later
                continue;
            }
            boolean finished;
            if (chunk.hasData(ORIGINALS)) {
                finished = chunk.getData(ORIGINALS).restore(level, healing, healStep++);
            } else { // changed before originals were remembered: a best guess
                guess(level, healing.getMinBlockX() + (healStep >> 4), healing.getMinBlockZ() + (healStep & 15));
                finished = ++healStep >= 256;
            }
            if (finished) {
                chunk.removeData(ORIGINALS);
                chunk.setUnsaved(true);
                done.chunks.remove(healing.toLong());
                done.touched.remove(healing.toLong());
                done.setDirty();
                healing = null;
            }
        }
    }

    private static boolean ours(BlockState state) {
        return state.is(ZombieBlocks.ROT_STEM.get()) || state.is(ZombieBlocks.PETAL_BLOCK.get()) || state.is(ZombieBlocks.VINE.get())
                || state.is(ZombieBlocks.BLOOM.get()) || state.is(ZombieBlocks.LITTER.get());
    }

    private static void put(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    // Grass on top, then dirt, then stone
    private static void guess(ServerLevel level, int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z), deep = 0;
        for (int y = top - 1; y >= Math.max(level.getMinBuildHeight(), top - 48); y--) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (state.is(ZombieBlocks.PETAL_BLOCK.get())) {
                put(level, pos, (deep == 0 ? Blocks.GRASS_BLOCK : deep < 4 ? Blocks.DIRT : Blocks.STONE)
                        .defaultBlockState());
                deep++;
            } else if (state.is(ZombieBlocks.VINE.get())) {
                put(level, pos, Blocks.VINE.withPropertiesOf(state));
            } else if (state.is(ZombieBlocks.BLOOM.get())) {
                put(level, pos, Blocks.POPPY.defaultBlockState());
            } else if (state.is(ZombieBlocks.LITTER.get())) {
                put(level, pos, Blocks.SHORT_GRASS.defaultBlockState());
            }
        }
    }

    static class Originals implements INBTSerializable<CompoundTag> {
        private final List<BlockState> palette = new ArrayList<>();
        private final IntArrayList blocks = new IntArrayList(); // height, x, z and palette number in one int

        void add(BlockPos pos, BlockState state) {
            int index = palette.indexOf(state);
            if (index < 0) {
                index = palette.size();
                palette.add(state);
            }
            blocks.add((pos.getY() + 2048) << 20 | (pos.getX() & 15) << 16 | (pos.getZ() & 15) << 12 | index);
        }

        // Turns back a batch of 256; true when there are none left
        boolean restore(ServerLevel level, ChunkPos chunk, int batch) {
            int end = Math.min(blocks.size(), (batch + 1) * 256);
            for (int i = batch * 256; i < end; i++) {
                int packed = blocks.getInt(i);
                BlockPos pos = new BlockPos(chunk.getMinBlockX() + (packed >> 16 & 15), (packed >>> 20) - 2048,
                        chunk.getMinBlockZ() + (packed >> 12 & 15));
                BlockState now = level.getBlockState(pos), before = palette.get(packed & 4095);
                // Leaves alone anything a player has since mined or built over
                if (ours(now) || now.isAir() && before.getBlock() instanceof BushBlock && before.canSurvive(level, pos)) {
                    put(level, pos, before);
                }
            }
            return end >= blocks.size();
        }

        @Override
        public CompoundTag serializeNBT(HolderLookup.Provider registries) {
            CompoundTag tag = new CompoundTag();
            ListTag states = new ListTag();
            for (BlockState state : palette) states.add(NbtUtils.writeBlockState(state));
            tag.put("palette", states);
            tag.putIntArray("blocks", blocks.toIntArray());
            return tag;
        }

        @Override
        public void deserializeNBT(HolderLookup.Provider registries, CompoundTag tag) {
            palette.clear();
            blocks.clear();
            ListTag states = tag.getList("palette", Tag.TAG_COMPOUND);
            for (int i = 0; i < states.size(); i++) {
                palette.add(NbtUtils.readBlockState(registries.lookupOrThrow(Registries.BLOCK), states.getCompound(i)));
            }
            blocks.addElements(0, tag.getIntArray("blocks"));
        }
    }

    static class Done extends SavedData {
        final LongOpenHashSet chunks = new LongOpenHashSet(), touched = new LongOpenHashSet();
        boolean restoring;
        int radius;

        static Done load(CompoundTag tag, HolderLookup.Provider registries) {
            Done done = new Done();
            for (long chunk : tag.getLongArray("chunks")) done.chunks.add(chunk);
            for (long chunk : tag.getLongArray("touched")) done.touched.add(chunk);
            done.restoring = tag.getBoolean("restoring");
            done.radius = tag.getInt("radius");
            return done;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putLongArray("chunks", chunks.toLongArray());
            tag.putLongArray("touched", touched.toLongArray());
            tag.putBoolean("restoring", restoring);
            tag.putInt("radius", radius);
            return tag;
        }
    }
}
