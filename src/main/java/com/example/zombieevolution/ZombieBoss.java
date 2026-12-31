package com.example.zombieevolution;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public class ZombieBoss {
    static final String TAG = "bloomBoss";
    private static final String BURNING = "realFire";
    private static final String IGNITE = "igniteMe";
    private static final int BOSS_DAY = 100;

    private final ServerBossEvent bar = new ServerBossEvent(Component.literal("The Bloom Titan"),
            BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);

    ZombieBoss() {
        NeoForge.EVENT_BUS.addListener(this::onDamage);
        NeoForge.EVENT_BUS.addListener(this::onTick);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
        NeoForge.EVENT_BUS.addListener(this::commands);
    }

    static boolean isBoss(Entity entity) {
        return entity.getPersistentData().getBoolean(TAG);
    }

    // Adds /locate bloom_arena to the normal /locate command (needs cheats or op, like the rest of it)
    private void commands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("locate")
                .requires(source -> source.hasPermission(2))
                .then(net.minecraft.commands.Commands.literal("bloom_arena")
                        .executes(context -> locate(context.getSource()))));
    }

    private int locate(net.minecraft.commands.CommandSourceStack source) {
        BossData saved = source.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BossData::new, BossData::load), "zombieevolution_boss");
        BlockPos center = saved.center;
        if (center == null) {
            source.sendFailure(Component.literal(saved.spawned
                    ? "This arena was made by an older version, so its position was not saved."
                    : "There is no arena yet. It appears from day " + BOSS_DAY + ", outside Peaceful."));
            return 0;
        }
        String coords = center.getX() + " " + center.getY() + " " + center.getZ();
        var link = Component.literal("[" + coords.replace(" ", ", ") + "]").withStyle(style -> style
                .withColor(net.minecraft.ChatFormatting.GREEN)
                .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                        net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND,
                        "/execute in minecraft:overworld run tp @s " + coords)));
        source.sendSuccess(() -> Component.literal("The Bloom Titan's arena is at ").append(link), false);
        return 1;
    }

    // Null until the arena is built
    static BlockPos arenaCenter(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BossData::new, BossData::load), "zombieevolution_boss").center;
    }

    private void onDamage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof Zombie zombie) || zombie.level().isClientSide()) return;
        var source = event.getSource();
        boolean fire = source.is(DamageTypeTags.IS_FIRE);

        // Flint and steel, lava, campfires, Fire Aspect and Flame all count as real fire
        boolean flamingHit = source.getDirectEntity() instanceof AbstractArrow arrow && arrow.isOnFire();
        if (source.getDirectEntity() instanceof LivingEntity attacker) {
            var fireAspect = zombie.level().registryAccess()
                    .lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                    .getOrThrow(Enchantments.FIRE_ASPECT);
            flamingHit = EnchantmentHelper.getItemEnchantmentLevel(fireAspect, attacker.getMainHandItem()) > 0;
        }
        if (flamingHit) zombie.getPersistentData().putBoolean(IGNITE, true);
        if (flamingHit || (fire && !source.is(DamageTypes.ON_FIRE))) {
            zombie.getPersistentData().putBoolean(BURNING, true);
        }

        if (fire) {
            float amount = event.getAmount() * 3; // zombies are 3x weaker to fire
            // Minecraft caps health at 1024, so 1000 health taking 2/3 damage = 750 hearts
            if (isBoss(zombie)) amount *= 2.0F / 3.0F;
            event.setAmount(amount);
        } else if (isBoss(zombie) && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            event.setCanceled(true); // only fire hurts the boss
        }
    }

    private void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie) || zombie.level().isClientSide()) return;
        CompoundTag data = zombie.getPersistentData();
        if (data.getBoolean(IGNITE)) {
            data.remove(IGNITE);
            zombie.igniteForSeconds(8);
        } else if (!zombie.isOnFire()) {
            data.remove(BURNING);
        }
        if (isBoss(zombie)) {
            if (ZombieCutscene.interrupted(zombie)) ZombieCutscene.finish(zombie); // game closed mid-scene
            bar.setProgress(zombie.getHealth() / zombie.getMaxHealth());
            bar.setVisible(zombie.isAlive());
            if (zombie.tickCount % 20 == 0 && zombie.level() instanceof ServerLevel level) {
                bar.removeAllPlayers();
                for (ServerPlayer player : level.players()) {
                    if (player.distanceTo(zombie) < 64) bar.addPlayer(player);
                }
            }
        }
    }

    private void onServerTick(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        if (event.getServer().getTickCount() % 10 != 0 || level.players().isEmpty()
                || level.getDifficulty() == Difficulty.PEACEFUL
                || level.getDayTime() / 24000L < BOSS_DAY) return;

        BossData saved = level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BossData::new, BossData::load), "zombieevolution_boss");
        if (saved.spawned) return;

        if (saved.center == null) { // build the arena, the Titan stays buried
            ServerPlayer player = level.players().get(0);
            BlockPos column = player.blockPosition().offset(64, 0, 0);
            if (!level.hasChunkAt(column.offset(16, 0, 16)) || !level.hasChunkAt(column.offset(-16, 0, -16))) return;
            BlockPos center = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
            buildArena(level, center);
            saved.center = center;
            saved.setDirty();
            event.getServer().getPlayerList().broadcastSystemMessage(Component.literal(
                    "Something stirs beneath an overgrown arena at X " + center.getX() + ", Y " + center.getY()
                            + ", Z " + center.getZ() + "..."), false);
            return;
        }

        BlockPos center = saved.center;
        for (ServerPlayer player : level.players()) {
            double x = player.getX() - (center.getX() + 0.5), z = player.getZ() - (center.getZ() + 0.5);
            if (player.isSpectator() || !player.isAlive() || x * x + z * z > 13 * 13
                    || Math.abs(player.getY() - center.getY()) > 4) continue;
            Zombie boss = createBoss(level);
            if (boss == null) return;
            ZombieCutscene.start(level, center, boss, player);
            saved.spawned = true;
            saved.setDirty();
            event.getServer().getPlayerList().broadcastSystemMessage(Component.literal(
                    "The Bloom Titan has awoken. Only fire can kill it."), false);
            return;
        }
    }

    // Stone ring with one doorway and four everlasting fires
    private void buildArena(ServerLevel level, BlockPos center) {
        for (int x = -16; x <= 16; x++) {
            for (int z = -16; z <= 16; z++) {
                double distance = Math.sqrt(x * x + z * z);
                if (distance > 16) continue;
                level.setBlock(center.offset(x, -1, z), Blocks.STONE_BRICKS.defaultBlockState(), 3);
                for (int y = 0; y < 12; y++) {
                    boolean wall = distance > 14.5 && y < 7 && !(x > 0 && Math.abs(z) <= 1 && y < 4);
                    level.setBlock(center.offset(x, y, z), wall
                            ? Blocks.MOSSY_STONE_BRICKS.defaultBlockState()
                            : Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        overgrow(level, center);
        int[][] fires = {{8, 8}, {8, -8}, {-8, 8}, {-8, -8}};
        for (int[] f : fires) {
            level.setBlock(center.offset(f[0], -1, f[1]), Blocks.NETHERRACK.defaultBlockState(), 3);
            level.setBlock(center.offset(f[0], 0, f[1]), Blocks.FIRE.defaultBlockState(), 3);
        }
    }

    // Rotting garden: moss floor, root and stem walls, vines and sickly blooms
    private void overgrow(ServerLevel level, BlockPos center) {
        var random = level.random;
        for (int x = -16; x <= 16; x++) {
            for (int z = -16; z <= 16; z++) {
                double distance = Math.sqrt(x * x + z * z);
                if (distance > 16) continue;
                var floor = random.nextInt(4) == 0 ? Blocks.ROOTED_DIRT : ZombieBlocks.ROT_MOSS.get();
                level.setBlock(center.offset(x, -1, z), floor.defaultBlockState(), 3);
                boolean door = x > 0 && Math.abs(z) <= 1;
                if (distance > 14.5 && !door) {
                    boolean stem = Math.floorMod(x + z, 5) == 0;
                    for (int y = 0; y < 7; y++) {
                        var block = stem ? ZombieBlocks.ROT_STEM.get().defaultBlockState()
                                : random.nextInt(3) == 0 ? Blocks.MANGROVE_ROOTS.defaultBlockState()
                                : Blocks.MOSSY_COBBLESTONE.defaultBlockState();
                        level.setBlock(center.offset(x, y, z), block, 3);
                    }
                    var petals = ZombieBlocks.PETAL_BLOCK.get().defaultBlockState();
                    level.setBlock(center.offset(x, 7, z), petals, 3);
                    if (stem) level.setBlock(center.offset(x, 8, z), petals, 3);
                } else if (distance < 13 && random.nextInt(9) == 0) {
                    var plant = switch (random.nextInt(4)) {
                        case 0 -> Blocks.DEAD_BUSH;
                        case 1 -> ZombieBlocks.BLOOM.get();
                        case 2 -> ZombieBlocks.LITTER.get();
                        default -> Blocks.MOSS_CARPET;
                    };
                    level.setBlock(center.offset(x, 0, z), plant.defaultBlockState(), 3);
                }
            }
        }
        // Vines crawling down the inside of the wall
        for (int x = -15; x <= 15; x++) {
            for (int z = -15; z <= 15; z++) {
                if (Math.sqrt(x * x + z * z) > 14.5) continue;
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    int nx = x + side.getStepX(), nz = z + side.getStepZ();
                    if (Math.sqrt(nx * nx + nz * nz) <= 14.5 || (nx > 0 && Math.abs(nz) <= 1)
                            || random.nextInt(3) == 0) continue;
                    var vine = ZombieBlocks.VINE.get().defaultBlockState().setValue(
                            net.minecraft.world.level.block.VineBlock.getPropertyForFace(side), true);
                    for (int y = 6; y >= random.nextInt(4); y--) {
                        level.setBlock(center.offset(x, y, z), vine, 2);
                    }
                }
            }
        }
    }

    private Zombie createBoss(ServerLevel level) {
        Zombie boss = EntityType.ZOMBIE.create(level);
        if (boss == null) return null;
        boss.getPersistentData().putBoolean(TAG, true);
        boss.getAttribute(Attributes.SCALE).addPermanentModifier(new AttributeModifier(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "boss"),
                1.5, AttributeModifier.Operation.ADD_VALUE)); // 2.5x size
        boss.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        boss.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(14);
        boss.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.27);
        boss.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48);
        boss.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        boss.setHealth(1000);
        boss.setPersistenceRequired();
        boss.setCustomName(Component.literal("The Bloom Titan"));
        return boss;
    }

    static class BossData extends SavedData {
        boolean spawned;
        BlockPos center; // null until the arena is built

        static BossData load(CompoundTag tag, HolderLookup.Provider registries) {
            BossData data = new BossData();
            data.spawned = tag.getBoolean("spawned");
            if (tag.contains("center")) data.center = BlockPos.of(tag.getLong("center"));
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("spawned", spawned);
            if (center != null) tag.putLong("center", center.asLong());
            return tag;
        }
    }
}
