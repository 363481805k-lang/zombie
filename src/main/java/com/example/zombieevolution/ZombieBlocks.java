package com.example.zombieevolution;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ZombieBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ZombieEvolution.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ZombieEvolution.MODID);
    private static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ZombieEvolution.MODID);

    static final DeferredBlock<Block> PETAL_BLOCK = BLOCKS.register("zombie_petal_block",
            () -> new Block(Properties.of().strength(0.8F).sound(SoundType.WART_BLOCK)));
    static final DeferredBlock<Block> ROT_MOSS = BLOCKS.register("rot_moss",
            () -> new Block(Properties.of().strength(0.6F).sound(SoundType.MOSS)) {
                @Override
                protected void neighborChanged(net.minecraft.world.level.block.state.BlockState state,
                        net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos, Block from,
                        net.minecraft.core.BlockPos fromPos, boolean moving) {
                    if (level.getBlockState(pos.above()).is(net.minecraft.tags.BlockTags.FIRE)) {
                        level.scheduleTick(pos, this, 3 + level.random.nextInt(4));
                    }
                }

                @Override
                protected void tick(net.minecraft.world.level.block.state.BlockState state,
                        net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos,
                        net.minecraft.util.RandomSource random) {
                    if (level.getBlockState(pos.above()).is(net.minecraft.tags.BlockTags.FIRE)) {
                        ZombieInfection.burn(level, pos);
                    }
                }
            });
    static final DeferredBlock<RotatedPillarBlock> ROT_STEM = BLOCKS.register("rot_stem",
            () -> new RotatedPillarBlock(Properties.of().strength(2.0F).sound(SoundType.STEM)));
    static final DeferredBlock<VineBlock> VINE = BLOCKS.register("rotting_vine",
            () -> new VineBlock(Properties.of().noCollission().strength(0.2F).sound(SoundType.VINE)
                    .replaceable().pushReaction(PushReaction.DESTROY)));
    static final DeferredBlock<FlowerBlock> BLOOM = BLOCKS.register("rotting_bloom",
            () -> new FlowerBlock(MobEffects.HUNGER, 6.0F, Properties.of().noCollission().instabreak()
                    .sound(SoundType.GRASS).pushReaction(PushReaction.DESTROY)));
    static final DeferredBlock<CarpetBlock> LITTER = BLOCKS.register("petal_litter",
            () -> new CarpetBlock(Properties.of().noOcclusion().instabreak().sound(SoundType.MOSS_CARPET)
                    .pushReaction(PushReaction.DESTROY)));

    static final DeferredBlock<Block> ROTTED_SAND = BLOCKS.register("rotted_sand",
            () -> new net.minecraft.world.level.block.ColoredFallingBlock(new net.minecraft.util.ColorRGBA(0xFF807048),
                    Properties.of().strength(0.5F).sound(SoundType.SAND)));

    // Arena stonework
    static final DeferredBlock<Block> BRICKS = stone("bloom_bricks", 0);
    static final DeferredBlock<Block> CRACKED_BRICKS = stone("cracked_bloom_bricks", 0);
    static final DeferredBlock<Block> MOSSY_BRICKS = stone("mossy_bloom_bricks", 0);
    static final DeferredBlock<Block> CARVED = stone("carved_bloom_stone", 0);
    static final DeferredBlock<Block> FLAGSTONE = stone("bloom_flagstone", 0);
    static final DeferredBlock<Block> LANTERN = stone("bloom_lantern", 15);
    static final DeferredBlock<Block> ROOT_SOIL = BLOCKS.register("root_soil",
            () -> new Block(Properties.of().strength(0.6F).sound(SoundType.ROOTED_DIRT)));

    static final DeferredBlock<Block> CHARRED_MOSS = BLOCKS.register("charred_moss",
            () -> new Block(Properties.of().strength(0.6F).sound(SoundType.MOSS)));

    static final java.util.List<DeferredBlock<Block>> GROUND_VINES = java.util.stream.IntStream.range(0, 3)
            .mapToObj(i -> BLOCKS.<Block>register("grasping_vine_" + i, () -> new Block(Properties.of()
                    .noCollission().noOcclusion().instabreak().sound(SoundType.VINE)))).toList();

    private static DeferredBlock<Block> stone(String name, int light) {
        return BLOCKS.register(name, () -> new Block(Properties.of().strength(1.5F, 6.0F)
                .sound(SoundType.STONE).lightLevel(state -> light)));
    }

    static void register(IEventBus modBus) {
        ZombieInfection.register();
        ZombieHorde.register();
        for (var block : BLOCKS.getEntries()) ITEMS.registerSimpleBlockItem(block);
        TABS.register("blocks", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.zombieevolution"))
                .icon(() -> new ItemStack(BLOOM.get()))
                .displayItems((params, output) -> ITEMS.getEntries().forEach(item -> output.accept(item.get())))
                .build());
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        TABS.register(modBus);
    }
}
