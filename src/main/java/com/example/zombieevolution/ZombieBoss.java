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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public class ZombieBoss {
    static final String TAG = "bloomBoss";
    static final float SIZE = 6.0F / 1.95F; // a zombie is 1.95 blocks, the Titan is 6
    private static final String BURNING = "realFire";
    private static final String IGNITE = "igniteMe";
    private static final int BOSS_DAY = 100;
    // 1250 effective health. Minecraft caps max health at 1024, so he keeps 1000 and takes less damage
    static final float TOUGHNESS = 1000.0F / 1250.0F;

    private final ServerBossEvent bar = new ServerBossEvent(Component.literal("The OverGrowth"),
            BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);

    ZombieBoss() {
        NeoForge.EVENT_BUS.addListener(this::onDamage);
        NeoForge.EVENT_BUS.addListener(this::onTick);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
        NeoForge.EVENT_BUS.addListener(this::commands);
        NeoForge.EVENT_BUS.addListener(this::testCommands);
        NeoForge.EVENT_BUS.addListener(this::onLeave);
        NeoForge.EVENT_BUS.addListener(this::onLoad);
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

    // /bloom rebuild and /bloom summon, for trying out changes
    private void testCommands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("bloom")
                .requires(source -> source.hasPermission(2))
                .then(net.minecraft.commands.Commands.literal("rebuild")
                        .executes(context -> test(context.getSource(), false)))
                .then(net.minecraft.commands.Commands.literal("summon")
                        .executes(context -> test(context.getSource(), true))));
    }

    private int test(net.minecraft.commands.CommandSourceStack source, boolean summon) {
        ServerLevel level = source.getServer().overworld();
        BossData saved = level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BossData::new, BossData::load), "zombieevolution_boss");
        if (summon) {
            Zombie boss = createBoss(level);
            if (boss == null || source.getLevel() != level) return 0;
            var at = source.getPosition();
            boss.moveTo(at.x + 8, at.y, at.z, 90, 0);
            level.addFreshEntity(boss);
        } else {
            if (saved.center == null || !level.hasChunkAt(saved.center.offset(28, 0, 28))
                    || !level.hasChunkAt(saved.center.offset(-28, 0, -28))) {
                source.sendFailure(Component.literal("Stand in the arena first."));
                return 0;
            }
            buildArena(level, saved.center);
        }
        return 1;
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
        source.sendSuccess(() -> Component.literal("The OverGrowth's arena is at ").append(link), false);
        return 1;
    }

    // Dead or discarded (not merely unloaded) ends the spawn lock
    private void onLeave(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        var reason = event.getEntity().getRemovalReason();
        if (event.getLevel() instanceof ServerLevel level && isBoss(event.getEntity())
                && reason != null && reason.shouldDestroy()) {
            setAlive(level, false);
            bar.removeAllPlayers();
            // /kill skips the death scene but still heals the land
            if (reason == Entity.RemovalReason.KILLED && level == level.getServer().overworld()) {
                ZombiePetalSpread.restore(level);
            }
            ZombieBossHearts.remove(level, (Zombie) event.getEntity());
        }
    }

    private static BossData data(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BossData::new, BossData::load), "zombieevolution_boss");
    }

    // A copy of the saved flag: world generation asks from another thread
    private static volatile boolean bossAlive;
    private static volatile BlockPos arenaCenterCache; // loading must not touch saved data

    static boolean alive() {
        return bossAlive;
    }

    private static void setAlive(ServerLevel level, boolean alive) {
        bossAlive = alive;
        BossData data = data(level);
        if (data.alive == alive) return;
        data.alive = alive;
        data.setDirty();
        if (alive) clearOutside(level.getServer().overworld(), data.center);
    }

    // An ordinary zombie beyond the arena wall (named ones are spared)
    private static boolean outsider(Entity entity, BlockPos center) {
        if (center == null || !(entity instanceof Zombie zombie) || isBoss(zombie)
                || zombie instanceof net.minecraft.world.entity.monster.ZombifiedPiglin || zombie.hasCustomName()
                || zombie.getPersistentData().getBoolean(ZombieBossAttacks.MINION)) return false;
        double x = zombie.getX() - center.getX(), z = zombie.getZ() - center.getZ();
        return x * x + z * z > 26 * 26;
    }

    // Removed outright, not killed, so splitting and other death effects do not go off
    private static void clearOutside(ServerLevel level, BlockPos center) {
        java.util.List<Entity> found = new java.util.ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (outsider(entity, center)) found.add(entity);
        }
        for (Entity entity : found) {
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.POOF,
                    entity.getX(), entity.getY() + 1, entity.getZ(), 20, 0.3, 0.6, 0.3, 0.02);
            entity.discard();
        }
    }

    // Ones saved in far-off chunks are removed as those load
    private void onLoad(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (bossAlive && event.loadedFromDisk() && event.getLevel() instanceof ServerLevel level
                && level == level.getServer().overworld() && outsider(event.getEntity(), arenaCenterCache)) {
            event.setCanceled(true);
        }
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
        if (isBoss(zombie)) {
            bossDamage(event, zombie);
            return;
        }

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
            event.setAmount(amount);
        }
    }

    private static final String BURN_UNTIL = "bloomBurnUntil";
    private static final int BURN_SECONDS = 10;

    // Only Fire Aspect hits, Flame arrows and the burn they start can hurt the Titan
    private void bossDamage(LivingIncomingDamageEvent event, Zombie boss) {
        var source = event.getSource();
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return; // /kill still works
        long now = boss.level().getGameTime();

        boolean flaming = false;
        if (source.getDirectEntity() instanceof AbstractArrow arrow) {
            flaming = enchanted(boss, arrow.getWeaponItem(), Enchantments.FLAME);
        } else if ((source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK))
                && source.getDirectEntity() instanceof LivingEntity attacker) {
            flaming = enchanted(boss, attacker.getMainHandItem(), Enchantments.FIRE_ASPECT);
        }

        if (flaming) {
            boss.getPersistentData().putLong(BURN_UNTIL, now + BURN_SECONDS * 20);
            boss.getPersistentData().putBoolean(IGNITE, true);
        } else if (source.is(DamageTypes.ON_FIRE) && now <= boss.getPersistentData().getLong(BURN_UNTIL)) {
            event.setAmount(event.getAmount() * 2);
        } else {
            event.setCanceled(true);
        }
        // In his last 10% he is falling apart and takes double damage
        if (!event.isCanceled() && ZombiePhase.exhausted(boss)) event.setAmount(event.getAmount() * 2);
        if (!event.isCanceled()) event.setAmount(event.getAmount() * TOUGHNESS);
    }

    private static boolean enchanted(Zombie boss, net.minecraft.world.item.ItemStack weapon,
            net.minecraft.resources.ResourceKey<net.minecraft.world.item.enchantment.Enchantment> enchantment) {
        if (weapon == null || weapon.isEmpty()) return false;
        var holder = boss.level().registryAccess()
                .lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(enchantment);
        return EnchantmentHelper.getItemEnchantmentLevel(holder, weapon) > 0;
    }

    private void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie) || zombie.level().isClientSide()) return;
        CompoundTag data = zombie.getPersistentData();
        if (data.getBoolean(IGNITE)) {
            data.remove(IGNITE);
            zombie.igniteForSeconds(isBoss(zombie) ? BURN_SECONDS : 8);
        } else if (!zombie.isOnFire()) {
            data.remove(BURNING);
        }
        if (isBoss(zombie)) {
            // Nothing else keeps it alight, not even the arena's fires
            if (zombie.isOnFire() && zombie.level().getGameTime() >= data.getLong(BURN_UNTIL)) zombie.clearFire();
            if (ZombieCutscene.interrupted(zombie)) ZombieCutscene.finish(zombie); // game closed mid-scene
            if (zombie.tickCount % 20 == 0) zombie.setCustomName(Component.literal("The OverGrowth")); // older saves
            if (zombie.tickCount % 20 == 0) { // Titans saved by an older version grow to the new size
                zombie.getAttribute(Attributes.SCALE).addOrReplacePermanentModifier(new AttributeModifier(
                        ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "boss"),
                        SIZE - 1, AttributeModifier.Operation.ADD_VALUE));
            }
            if (zombie.tickCount % 20 == 0 && zombie.isAlive() && zombie.level() instanceof ServerLevel here) {
                zombie.getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE).setBaseValue(0);
                setAlive(here, true); // also covers Titans from older saves and /bloom summon
            }
            bar.setProgress(zombie.getHealth() / zombie.getMaxHealth());
            bar.setVisible(zombie.isAlive() && !data.contains(ZombieDeath.DYING));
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
        bossAlive = data(level).alive;
        arenaCenterCache = data(level).center;
        if (event.getServer().getTickCount() % 10 != 0 || level.players().isEmpty()
                || level.getDifficulty() == Difficulty.PEACEFUL
                || level.getDayTime() / 24000L < BOSS_DAY) return;

        BossData saved = level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BossData::new, BossData::load), "zombieevolution_boss");
        if (saved.spawned) return;

        if (saved.center == null) { // build the arena, the Titan stays buried
            ServerPlayer player = level.players().get(0);
            BlockPos column = player.blockPosition().offset(80, 0, 0);
            if (!level.hasChunkAt(column.offset(28, 0, 28)) || !level.hasChunkAt(column.offset(-28, 0, -28))) return;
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
            if (player.isSpectator() || !player.isAlive() || x * x + z * z > 18 * 18
                    || Math.abs(player.getY() - center.getY()) > 4) continue;
            Zombie boss = createBoss(level);
            if (boss == null) return;
            ZombieCutscene.start(level, center, boss, player);
            saved.spawned = true;
            setAlive(level, true);
            saved.setDirty();
            event.getServer().getPlayerList().broadcastSystemMessage(Component.literal(
                    "The OverGrowth has awoken. Only Fire Aspect and Flame can hurt it."), false);
            return;
        }
    }

    // A ruined, overgrown colosseum: sand floor, podium wall, stepped seating and three tiers of arches
    private void buildArena(ServerLevel level, BlockPos center) {
        var random = level.random;
        for (int x = -26; x <= 26; x++) {
            for (int z = -26; z <= 26; z++) {
                double r = Math.sqrt(x * x + z * z);
                if (r > 26.5) continue;
                boolean tunnel = x > 0 && Math.abs(z) <= 2;
                double along = Math.atan2(z, x) * 25; // distance round the outer wall
                int bay = Math.floorMod((int) Math.floor(along), 6);
                int ruin = (int) Math.max(0, Math.sin(Math.atan2(z, x) * 2 + 2.5) * 9); // one side has fallen
                for (int y = -1; y <= 22; y++) {
                    BlockState block = Blocks.AIR.defaultBlockState();
                    if (y == -1) {
                        block = floor(level, x, z);
                    } else if (r > 24.5) { // outer wall
                        boolean cornice = y == 5 || y == 11 || y == 17;
                        int inTier = y % 6;
                        boolean arch = !cornice && y < 17 && bay >= 2 && (inTier < 4 || (bay >= 3 && bay <= 4));
                        if (y <= 17 - ruin && !arch) block = stone(level, cornice);
                        // lanterns set into the pillars under each cornice
                        if (bay == 0 && inTier == 4 && y <= 17 - ruin && r < 25.5) block = ZombieBlocks.LANTERN.get().defaultBlockState();
                    } else if (r > 19) { // seating, one step up for each block outward
                        int height = 4 + (int) (r - 19);
                        if (y == height && random.nextInt(14) == 0) block = ZombieBlocks.PETAL_BLOCK.get().defaultBlockState();
                        else if (y < height) block = stone(level, r <= 20 && y == height - 1);
                    }
                    if (tunnel && r > 18 && y >= 0 && y < 5) block = Blocks.AIR.defaultBlockState();
                    level.setBlock(center.offset(x, y, z), block, 2 | 16);
                }
            }
        }
        decorate(level, center);
    }

    // A rose mosaic in the middle, carved rings, then flagstones broken up by roots and moss
    private BlockState floor(ServerLevel level, int x, int z) {
        double r = Math.sqrt(x * x + z * z);
        double petal = 3.5 + 2 * Math.abs(Math.cos(Math.atan2(z, x) * 3)); // six petals
        if (r < 1.5) return ZombieBlocks.LANTERN.get().defaultBlockState();
        if (r < petal - 1) return ZombieBlocks.PETAL_BLOCK.get().defaultBlockState();
        if (r < petal) return ZombieBlocks.CARVED.get().defaultBlockState();
        if ((int) Math.round(r) == 11 || (int) Math.round(r) == 18) return ZombieBlocks.CARVED.get().defaultBlockState();
        double patch = Math.sin(x * 0.45) + Math.sin(z * 0.37 + 2) + Math.sin((x + z) * 0.23);
        if (patch > 1.2) return (level.random.nextInt(3) == 0 ? ZombieBlocks.ROOT_SOIL : ZombieBlocks.ROT_MOSS)
                .get().defaultBlockState();
        return (level.random.nextInt(9) == 0 ? ZombieBlocks.ROOT_SOIL : ZombieBlocks.FLAGSTONE)
                .get().defaultBlockState();
    }

    private BlockState stone(ServerLevel level, boolean trim) {
        if (trim) return ZombieBlocks.CARVED.get().defaultBlockState();
        return (switch (level.random.nextInt(10)) {
            case 0, 1 -> ZombieBlocks.MOSSY_BRICKS.get();
            case 2, 3 -> ZombieBlocks.CRACKED_BRICKS.get();
            case 4 -> ZombieBlocks.ROT_STEM.get();
            default -> ZombieBlocks.BRICKS.get();
        }).defaultBlockState();
    }

    // Vines down the walls, rotting plants on the sand and four braziers
    private void decorate(ServerLevel level, BlockPos center) {
        var random = level.random;
        for (int x = -24; x <= 24; x++) {
            for (int z = -24; z <= 24; z++) {
                double r = Math.sqrt(x * x + z * z);
                if (r < 19 && random.nextInt(14) == 0) {
                    var plant = random.nextInt(3) == 0 ? ZombieBlocks.BLOOM.get() : ZombieBlocks.LITTER.get();
                    var spot = center.offset(x, 0, z);
                    if (plant.defaultBlockState().canSurvive(level, spot)) level.setBlock(spot, plant.defaultBlockState(), 2);
                }
                if (r > 19 || r < 17.5 || (x > 0 && Math.abs(z) <= 2)) continue;
                for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    int nx = x + side.getStepX(), nz = z + side.getStepZ();
                    if (Math.sqrt(nx * nx + nz * nz) <= 19 || (nx > 0 && Math.abs(nz) <= 2) || random.nextInt(3) == 0) continue;
                    var vine = ZombieBlocks.VINE.get().defaultBlockState().setValue(
                            net.minecraft.world.level.block.VineBlock.getPropertyForFace(side), true);
                    for (int y = 3; y >= random.nextInt(3); y--) level.setBlock(center.offset(x, y, z), vine, 2);
                }
            }
        }
        for (int[] f : new int[][] {{12, 12}, {12, -12}, {-12, 12}, {-12, -12}}) {
            level.setBlock(center.offset(f[0], -1, f[1]), Blocks.NETHERRACK.defaultBlockState(), 3);
            level.setBlock(center.offset(f[0], 0, f[1]), Blocks.FIRE.defaultBlockState(), 3);
        }
    }

    private Zombie createBoss(ServerLevel level) {
        Zombie boss = EntityType.ZOMBIE.create(level);
        if (boss == null) return null;
        boss.getPersistentData().putBoolean(TAG, true);
        boss.getAttribute(Attributes.SCALE).addPermanentModifier(new AttributeModifier(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "boss"),
                SIZE - 1, AttributeModifier.Operation.ADD_VALUE)); // 6 blocks tall
        boss.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);
        boss.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(14);
        boss.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.32);
        boss.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(48);
        boss.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        boss.setHealth(1000);
        boss.setPersistenceRequired();
        boss.setCustomName(Component.literal("The OverGrowth"));
        return boss;
    }

    static class BossData extends SavedData {
        boolean spawned, alive;
        BlockPos center; // null until the arena is built

        static BossData load(CompoundTag tag, HolderLookup.Provider registries) {
            BossData data = new BossData();
            data.spawned = tag.getBoolean("spawned");
            data.alive = tag.getBoolean("alive");
            if (tag.contains("center")) data.center = BlockPos.of(tag.getLong("center"));
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("spawned", spawned);
            tag.putBoolean("alive", alive);
            if (center != null) tag.putLong("center", center.asLong());
            return tag;
        }
    }
}
