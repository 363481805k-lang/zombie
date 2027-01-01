package com.example.zombieevolution;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

// Remembers where players have built, so the infection leaves those blocks alone
final class ZombiePlaced extends SavedData {
    private final LongOpenHashSet blocks = new LongOpenHashSet();

    static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, ZombiePlaced::noBuilding);
        // LOWEST: runs after protection mods, and cancelled events never arrive
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ZombiePlaced::placed);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ZombiePlaced::broken);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ZombiePlaced::exploded);
    }

    // Nobody builds near the Titan while he lives (creative mode still can)
    private static void noBuilding(BlockEvent.EntityPlaceEvent event) {
        if (!ZombieBoss.alive() || !(event.getLevel() instanceof ServerLevel level)) return;
        if (event.getEntity() instanceof Player player && player.isCreative()) return;
        if (level.getEntitiesOfClass(net.minecraft.world.entity.monster.Zombie.class,
                new net.minecraft.world.phys.AABB(event.getPos()).inflate(64), ZombieBoss::isBoss).isEmpty()) return;
        event.setCanceled(true);
        if (event.getEntity() instanceof Player player) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "The roots will not let you build here!"), true);
            player.containerMenu.sendAllDataToRemote(); // put the block back in their hand
        }
    }

    static boolean is(ServerLevel level, BlockPos pos) {
        ZombiePlaced data = get(level);
        if (!data.blocks.contains(pos.asLong())) return false;
        if (!level.getBlockState(pos).isAir()) return true;
        data.forget(pos); // gone some other way
        return false;
    }

    private static ZombiePlaced get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(ZombiePlaced::new, ZombiePlaced::load), "zombieevolution_placed");
    }

    private static void placed(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof Player) || !(event.getLevel() instanceof ServerLevel level)) return;
        ZombiePlaced data = get(level);
        if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) { // beds, doors and the like
            for (var snapshot : multi.getReplacedBlockSnapshots()) data.remember(snapshot.getPos());
            return;
        }
        data.remember(event.getPos());
        if (event.getPlacedBlock().getBlock() instanceof FallingBlock) { // sand: remember where it lands too
            BlockPos.MutableBlockPos landing = event.getPos().mutable();
            while (landing.getY() > level.getMinBuildHeight()
                    && FallingBlock.isFree(level.getBlockState(landing.below()))) landing.move(0, -1, 0);
            data.remember(landing);
        }
    }

    private static void broken(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level) get(level).forget(event.getPos());
    }

    private static void exploded(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        ZombiePlaced data = get(level);
        for (BlockPos pos : event.getAffectedBlocks()) data.forget(pos);
    }

    private void remember(BlockPos pos) {
        if (blocks.add(pos.asLong())) setDirty();
    }

    private void forget(BlockPos pos) {
        if (blocks.remove(pos.asLong())) setDirty();
    }

    private static ZombiePlaced load(CompoundTag tag, HolderLookup.Provider registries) {
        ZombiePlaced data = new ZombiePlaced();
        for (long pos : tag.getLongArray("blocks")) data.blocks.add(pos);
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLongArray("blocks", blocks.toLongArray());
        return tag;
    }
}
