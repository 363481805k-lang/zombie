package com.example.zombieevolution;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

// Both are built around a centre whose y is the first air block
final class ZombieLandmarks {
    private static void set(ServerLevel level, BlockPos c, int x, int y, int z, Block block) {
        set(level, c, x, y, z, block.defaultBlockState());
    }

    private static void set(ServerLevel level, BlockPos c, int x, int y, int z, BlockState state) {
        level.setBlock(c.offset(x, y, z), state, 2 | 16);
    }

    static void temple(ServerLevel level, BlockPos c) {
        rot(level, c);
        var random = level.random;
        for (int x = -28; x <= 28; x++) {
            for (int z = -40; z <= 28; z++) {
                for (int y = 0; y <= 22; y++) set(level, c, x, y, z, Blocks.AIR);
                for (int y = -6; y < 0; y++) set(level, c, x, y, z, Blocks.SANDSTONE);
                double r = Math.sqrt(x * x + z * z);
                if (r < 11) { // the worm's pit
                    for (int y = -4; y < 0; y++) set(level, c, x, y, z, ZombieBlocks.ROTTED_SAND.get());
                } else {
                    set(level, c, x, -1, z, r < 13 ? Blocks.CHISELED_SANDSTONE
                            : random.nextInt(6) == 0 ? Blocks.SANDSTONE : Blocks.CUT_SANDSTONE);
                }
                // outer wall, open to the south
                int edge = Math.max(Math.abs(x), Math.abs(z));
                if (edge >= 27 && z >= -28 && !(z > 0 && Math.abs(x) <= 3)) {
                    for (int y = 0; y < 6; y++) {
                        set(level, c, x, y, z, y == 3 ? Blocks.CHISELED_SANDSTONE : Blocks.SMOOTH_SANDSTONE);
                    }
                    if ((x + z & 1) == 0) set(level, c, x, 6, z, Blocks.SANDSTONE_WALL);
                }
                // stepped pyramid along the north side
                int step = Math.min(-28 - z, Math.min(-z - 28, 40 + z)) * 2;
                if (z < -28) {
                    int top = Math.min(step + 2, 20 - Math.abs(x) / 2);
                    for (int y = 0; y < top; y++) {
                        set(level, c, x, y, z, y % 4 == 3 ? Blocks.ORANGE_TERRACOTTA : Blocks.SANDSTONE);
                    }
                }
            }
        }
        for (int i = 0; i < 12; i++) { // pillars, some broken
            double a = (i + 0.5) * Math.PI / 6;
            int x = (int) Math.round(Math.cos(a) * 20), z = (int) Math.round(Math.sin(a) * 20);
            int tall = i % 4 == 1 ? 3 : 8;
            for (int dx = 0; dx < 2; dx++) {
                for (int dz = 0; dz < 2; dz++) {
                    for (int y = 0; y < tall; y++) {
                        set(level, c, x + dx, y, z + dz, y == tall - 2 ? Blocks.CHISELED_SANDSTONE : Blocks.CUT_SANDSTONE);
                    }
                }
            }
            if (tall == 8) set(level, c, x, 8, z, Blocks.LANTERN);
        }
        for (int side : new int[] {-6, 6}) { // gate towers
            for (int x = -2; x <= 2; x++) {
                for (int z = 25; z <= 28; z++) {
                    for (int y = 0; y < 11; y++) {
                        set(level, c, side + x, y, z, y == 8 ? Blocks.BLUE_TERRACOTTA : Blocks.SMOOTH_SANDSTONE);
                    }
                }
            }
        }
    }

    private static void rot(ServerLevel level, BlockPos c) {
        var rotted = ZombieBlocks.ROTTED_SAND.get().defaultBlockState();
        for (int x = -72; x <= 72; x++) {
            for (int z = -72; z <= 72; z++) {
                if (x * x + z * z > 72 * 72 - level.random.nextInt(900)) continue;
                for (int y = 8; y >= -4; y--) {
                    BlockState state = level.getBlockState(c.offset(x, y, z));
                    if (state.is(Blocks.SAND)) set(level, c, x, y, z, rotted);
                    else if (state.is(Blocks.CACTUS) || state.is(Blocks.DEAD_BUSH)) set(level, c, x, y, z, Blocks.AIR);
                }
            }
        }
    }

    static void village(ServerLevel level, BlockPos c) {
        var random = level.random;
        for (int x = -50; x <= 50; x++) { // sick ground, paths and small growth
            for (int z = -50; z <= 50; z++) {
                if (x * x + z * z > 2500 - random.nextInt(500)) continue;
                for (int y = 0; y <= 20; y++) set(level, c, x, y, z, Blocks.AIR);
                boolean path = Math.abs(x) <= 1 || Math.abs(z) <= 1;
                set(level, c, x, -1, z, path ? Blocks.COARSE_DIRT
                        : random.nextInt(4) == 0 ? ZombieBlocks.ROT_MOSS.get() : Blocks.MYCELIUM);
                if (!path && random.nextInt(14) == 0) {
                    set(level, c, x, 0, z, random.nextBoolean() ? Blocks.RED_MUSHROOM : Blocks.BROWN_MUSHROOM);
                }
            }
        }
        for (int x = -2; x <= 2; x++) { // well
            for (int z = -2; z <= 2; z++) {
                boolean rim = Math.max(Math.abs(x), Math.abs(z)) == 2;
                set(level, c, x, -1, z, rim ? Blocks.MOSSY_COBBLESTONE : Blocks.WATER);
                set(level, c, x, -2, z, Blocks.MOSSY_COBBLESTONE);
                if (rim) set(level, c, x, 0, z, Blocks.MOSSY_COBBLESTONE_WALL);
            }
        }
        int[][] houses = {{-26, -24}, {-9, -30}, {14, -25}, {28, -9}, {24, 18}, {8, 30}, {-15, 25}, {-30, 9}};
        for (int i = 0; i < houses.length; i++) house(level, c.offset(houses[i][0], 0, houses[i][1]), i % 2 == 0);
        for (int[] giant : new int[][] {{-18, -8}, {17, 5}, {-6, 16}, {36, -30}, {-36, -20}}) {
            BlockPos base = c.offset(giant[0], 0, giant[1]);
            for (int y = 0; y < 11; y++) set(level, base, 0, y, 0, Blocks.MUSHROOM_STEM);
            cap(level, base, 11, 5, Blocks.RED_MUSHROOM_BLOCK);
        }
    }

    private static void cap(ServerLevel level, BlockPos base, int y, int size, Block block) {
        for (int x = -size; x <= size; x++) {
            for (int z = -size; z <= size; z++) {
                int r = x * x + z * z;
                if (r <= size * size) set(level, base, x, y + (r < size * size / 2 ? 1 : 0), z, block);
            }
        }
    }

    private static void house(ServerLevel level, BlockPos c, boolean red) {
        var random = level.random;
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                set(level, c, x, -1, z, Blocks.SPRUCE_PLANKS);
                if (Math.max(Math.abs(x), Math.abs(z)) != 3) continue;
                boolean corner = Math.abs(x) == 3 && Math.abs(z) == 3;
                for (int y = 0; y < 4; y++) {
                    boolean door = x == 0 && z == 3 && y < 2;
                    boolean window = y == 1 && (x == 0 || z == 0);
                    if (door || window || (!corner && random.nextInt(12) == 0)) continue; // rotted holes
                    set(level, c, x, y, z, corner ? Blocks.MUSHROOM_STEM
                            : random.nextInt(3) == 0 ? Blocks.MOSSY_COBBLESTONE : Blocks.SPRUCE_PLANKS);
                }
            }
        }
        cap(level, c, 4, 5, red ? Blocks.RED_MUSHROOM_BLOCK : Blocks.BROWN_MUSHROOM_BLOCK);
        set(level, c, -2, 0, -2, Blocks.COBWEB);
        set(level, c, 2, 0, -2, Blocks.BARREL);
        set(level, c, 0, 3, 0, Blocks.SHROOMLIGHT);
    }
}
