package com.example.zombieevolution;

import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

// The day 60 boss, the Bloom Worm. It wakes when someone steps into the glowing marker
public class Sandworm extends Monster {
    static final int EMERGE = 0, IDLE = 1, LUNGE = 2, SPRAY = 3, BURROW = 4, TUNNEL = 5, ERUPT = 6;
    static final int MARK = 7, LAUNCH = 8, LEAP = 9, TAIL = 10, CHARGE = 11, SPORES = 12, SNARE = 13, MORTAR = 14;
    static final int CINEMA = 15, AMBUSH = 16, RISE = 17, REST = 18;
    static final int SCENE_END = 360; // the length of the entrance
    float show = -1; // client only: how far the cutscene's worm has travelled along showPath
    WormPath showPath;
    private java.util.UUID victim;
    private static final java.util.Map<java.util.UUID, Long> safe = new java.util.HashMap<>();

    // Everyone watching gets the same spot and the same cast, so they all see one shared scene
    public record Intro(BlockPos centre, double x, double y, double z, java.util.List<Integer> players)
            implements CustomPacketPayload {
        static final Type<Intro> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "sandworm_intro"));
        static final StreamCodec<RegistryFriendlyByteBuf, Intro> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, Intro::centre, ByteBufCodecs.DOUBLE, Intro::x,
                ByteBufCodecs.DOUBLE, Intro::y, ByteBufCodecs.DOUBLE, Intro::z,
                ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()), Intro::players, Intro::new);

        @Override
        public Type<Intro> type() {
            return TYPE;
        }
    }
    // ---- the finale at half health ----
    // The server sends this twice: once for the sinking cutscene, once when the worm eats the pile
    public record Finale(BlockPos spot, boolean eat, java.util.List<Long> at, java.util.List<Integer> blocks)
            implements CustomPacketPayload {
        static final Type<Finale> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "sandworm_finale"));
        static final StreamCodec<RegistryFriendlyByteBuf, Finale> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, Finale::spot, ByteBufCodecs.BOOL, Finale::eat,
                ByteBufCodecs.VAR_LONG.apply(ByteBufCodecs.list()), Finale::at,
                ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()), Finale::blocks, Finale::new);

        @Override
        public Type<Finale> type() {
            return TYPE;
        }
    }
    static final int SINK_END = 290, PILE_AT = 170, FALL = 30; // FALL: 1.5 seconds into the mouth
    private static final java.util.Set<BlockPos> locked = new java.util.HashSet<>(); // the pile cannot be mined
    private int finale, finaleTime, eatEnd; // 0 fighting, 1 sinking, 2 waiting for a player, 3 eating, 5 back to fighting
    private BlockPos pile;

    // the swallow: who is falling (and where they climb back to), and who spammed space enough
    private static final java.util.Map<java.util.UUID, Vec3> swallowed = new java.util.HashMap<>();
    private static final java.util.Set<java.util.UUID> mashed = new java.util.HashSet<>();

    public record Mash() implements CustomPacketPayload {
        static final Type<Mash> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "sandworm_mash"));
        static final StreamCodec<RegistryFriendlyByteBuf, Mash> CODEC = StreamCodec.unit(new Mash());

        @Override
        public Type<Mash> type() {
            return TYPE;
        }
    }

    static final float CIRCLE = 6; // a dive hits this far round its landing spot, plus one
    // Aim locks this long before impact: about 25 ticks to sprint clear, and half a second to spare
    private static final int DODGE = 35;
    private static final int DAY = 60;
    private static final double MARKER = 10; // the cutscene starts inside this circle
    private static final BlockPos OLD_ARENA = new BlockPos(0, 68, -300);

    private static final DeferredRegister<EntityType<?>> TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, ZombieEvolution.MODID);
    static final DeferredHolder<EntityType<?>, EntityType<Sandworm>> TYPE = TYPES.register("sandworm",
            () -> EntityType.Builder.<Sandworm>of(Sandworm::new, MobCategory.MONSTER).sized(2.0F, 2.0F)
                    .clientTrackingRange(10).build("sandworm"));

    private static final EntityDataAccessor<Integer> STATE =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<BlockPos> FROM =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<BlockPos> GOAL =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<Boolean> BURIED = // already under the sand when a dive begins
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<CompoundTag> WALL =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.COMPOUND_TAG);
    int wallBorn; // client only: when the wall came up
    private static final EntityDataAccessor<CompoundTag> MARKS =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.COMPOUND_TAG);

    int stateTime; // counted on both sides
    private static final float POWER = 1.5F; // how much harder everything hits
    private static final double KNOCKBACK = 2.4; // how much further everything throws you
    private java.util.UUID hunted; // a cut off dive follows this player until just before take off
    private final java.util.Map<java.util.UUID, Long> recent = new java.util.HashMap<>(); // last hit by an attack
    private final java.util.List<Integer> queue = new java.util.ArrayList<>(); // newer attacks still to come
    private int tier; // how many sets its lost health has unlocked
    private BlockPos home;
    private boolean fromTemple;
    private int empty, lastMove, sporeWait, cloudTime;
    private WormGut gut; // it has swallowed its killer
    private WormPart[] parts; // the hitbox: a string of boxes that follows the body
    private boolean burned;
    private int previewLeft; // /cutscene bloomworm start: ticks until this stand-in vanishes
    private int frenzy; // ticks of frenzy left, after you get out of its mouth
    private static final EntityDataAccessor<Boolean> FRENZIED =
            SynchedEntityData.defineId(Sandworm.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private Vec3 lastSeen = Vec3.ZERO, heading = Vec3.ZERO; // how the prey has been moving
    private java.util.UUID watched;
    private int wallTime;
    private int lurches, untilRest = 2; // dives since it last showed its head, and how many it makes first
    private Vec3 cloud = Vec3.ZERO;
    private final java.util.Set<java.util.UUID> struck = new java.util.HashSet<>();
    private final java.util.List<Vec3> marks = new java.util.ArrayList<>();
    private final ServerBossEvent bar = new ServerBossEvent(Component.literal("The Bloom Worm"),
            BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.NOTCHED_10);

    public Sandworm(EntityType<? extends Monster> type, Level level) {
        super(type, level);
        setNoGravity(true);
        noPhysics = true; // it goes through the ground, and is far too big to collide block by block
        level.increaseMaxEntityRadius(14); // or hits on the edges of something this wide are missed
        xpReward = 0; // it leaves nothing behind
    }

    static void register(IEventBus modBus) {
        TYPES.register(modBus);
        modBus.addListener((EntityAttributeCreationEvent event) -> event.put(TYPE.get(), Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, 350).add(Attributes.ARMOR, 14).add(Attributes.ARMOR_TOUGHNESS, 8)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1).add(Attributes.FOLLOW_RANGE, 64).build()));
        NeoForge.EVENT_BUS.addListener(Sandworm::watchMarker);
        NeoForge.EVENT_BUS.addListener(Sandworm::recover);
        NeoForge.EVENT_BUS.addListener(Sandworm::buildDesert);
        NeoForge.EVENT_BUS.addListener(Sandworm::sweepZombies);
        NeoForge.EVENT_BUS.addListener(Sandworm::keepZombiesOut);
        NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> {
                    quietUntil = 0;
                    locked.clear();
                });
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("1").playToClient(
                Intro.TYPE, Intro.CODEC, (payload, context) -> SandwormIntro.start(payload)));
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("1").playToClient(
                Finale.TYPE, Finale.CODEC, (payload, context) -> WormFinaleClient.start(payload)));
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("1").playToClient(
                WormGut.Scene.TYPE, WormGut.Scene.CODEC, (payload, context) -> WormGutClient.start(payload)));
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("1").playToServer(
                Mash.TYPE, Mash.CODEC, (payload, context) -> mashed.add(context.player().getUUID())));
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Pre event) -> {
            if (event.getEntity() instanceof Sandworm worm && worm.enraged()
                    && !event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
                event.setNewDamage(event.getNewDamage() * 0.75F);
            }
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.BlockEvent.BreakEvent event) -> {
            if (locked.contains(event.getPos())) event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((LivingIncomingDamageEvent event) -> {
            Long until = safe.get(event.getEntity().getUUID()); // nothing hurts you while you watch
            if (until != null && event.getEntity().level().getGameTime() < until) event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener(Sandworm::commands);
    }

    // ---- arriving ----

    private static Lair lair(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Lair::new, Lair::load), "zombieevolution_sandworm");
    }

    // ---- no zombies while the entrance plays ----

    private static final double QUIET = 128;
    private static long quietUntil; // overworld game time
    private static Vec3 quietAt;

    private static boolean unwanted(Entity entity, Vec3 centre) {
        return entity instanceof net.minecraft.world.entity.monster.Zombie
                && !(entity instanceof net.minecraft.world.entity.monster.ZombifiedPiglin)
                && !ZombieBoss.isBoss(entity) && !entity.hasCustomName() // name tagged ones and the Titan stay
                && entity.position().distanceToSqr(centre) < QUIET * QUIET;
    }

    private static void killZombies(ServerLevel level, Vec3 centre) {
        var area = new net.minecraft.world.phys.AABB(centre, centre).inflate(QUIET);
        for (var zombie : level.getEntitiesOfClass(net.minecraft.world.entity.monster.Zombie.class, area,
                z -> z.isAlive() && unwanted(z, centre))) {
            zombie.kill();
        }
    }

    // catches any that walk in or load while it plays
    private static void sweepZombies(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        if (event.getServer().getTickCount() % 5 != 0) return;
        if (level.getGameTime() < quietUntil) killZombies(level, quietAt);
        BlockPos calm = lair(level).calm;
        if (calm != null) killZombies(level, Vec3.atBottomCenterOf(calm));
    }

    // and nothing new spawns
    private static void keepZombiesOut(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || event.loadedFromDisk() || !(event.getEntity() instanceof net.minecraft.world.entity.monster.Zombie)) {
            return;
        }
        BlockPos calm = lair(level).calm;
        if (level.getGameTime() < quietUntil && unwanted(event.getEntity(), quietAt)
                || calm != null && unwanted(event.getEntity(), Vec3.atBottomCenterOf(calm))) {
            event.setCanceled(true);
        }
    }

    private static final int NEAR = 150, FAR = 250; // how far from players every boss appears
    private static final int DESERT = 80, FLAT = 64; // the worm's desert: its radius, and the level part

    // Somewhere on land, 150 to 250 blocks from this player and no nearer to anyone, their bed or the other boss
    static BlockPos farSpot(ServerLevel level, ServerPlayer from, BlockPos otherBoss) {
        java.util.List<BlockPos> keepClear = new java.util.ArrayList<>();
        for (ServerPlayer player : level.players()) {
            keepClear.add(player.blockPosition());
            if (player.getRespawnPosition() != null && player.getRespawnDimension() == Level.OVERWORLD) {
                keepClear.add(player.getRespawnPosition());
            }
        }
        if (otherBoss != null) keepClear.add(otherBoss);
        var random = level.random;
        for (int tries = 0; tries < 60; tries++) {
            double angle = random.nextDouble() * Math.PI * 2, far = NEAR + random.nextDouble() * (FAR - NEAR);
            BlockPos at = new BlockPos(net.minecraft.util.Mth.floor(from.getX() + Math.cos(angle) * far),
                    level.getSeaLevel() + 1, net.minecraft.util.Mth.floor(from.getZ() + Math.sin(angle) * far));
            if (!level.getWorldBorder().isWithinBounds(at)
                    || level.getBiome(at).is(net.minecraft.tags.BiomeTags.IS_OCEAN)) continue;
            if (keepClear.stream().noneMatch(p -> Math.hypot(p.getX() - at.getX(), p.getZ() - at.getZ()) < NEAR)) {
                return at;
            }
        }
        return null;
    }

    // Only ground, plants and water are reshaped. Anything a player is likely to have made is left alone
    private static boolean natural(net.minecraft.world.level.block.state.BlockState state) {
        if (state.hasBlockEntity()) return false;
        return state.canBeReplaced() || state.is(net.minecraft.tags.BlockTags.DIRT)
                || state.is(net.minecraft.tags.BlockTags.SAND)
                || state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)
                || state.is(net.minecraft.tags.BlockTags.LOGS) || state.is(net.minecraft.tags.BlockTags.LEAVES)
                || state.is(net.minecraft.tags.BlockTags.SNOW) || state.is(net.minecraft.tags.BlockTags.TERRACOTTA)
                || state.is(net.neoforged.neoforge.common.Tags.Blocks.ORES)
                || state.is(net.minecraft.tags.BlockTags.FLOWERS) || state.is(net.minecraft.tags.BlockTags.SAPLINGS)
                || java.util.stream.Stream.of(Blocks.GRAVEL, Blocks.SANDSTONE, Blocks.RED_SANDSTONE, Blocks.CLAY,
                        Blocks.CACTUS, Blocks.SUGAR_CANE, Blocks.BAMBOO, Blocks.ICE, Blocks.PACKED_ICE, Blocks.CALCITE,
                        Blocks.COAL_ORE, Blocks.IRON_ORE, Blocks.COPPER_ORE, Blocks.RED_MUSHROOM_BLOCK,
                        Blocks.BROWN_MUSHROOM_BLOCK, Blocks.MUSHROOM_STEM, Blocks.PUMPKIN, Blocks.MELON,
                        Blocks.MOSS_BLOCK, Blocks.VINE, Blocks.MUD).anyMatch(state::is);
    }

    // The first block above the ground itself, looking past trees and plants
    private static int soil(ServerLevel level, int x, int z) {
        var pos = new BlockPos.MutableBlockPos();
        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR, x, z);
        while (y > level.getMinBuildHeight() + 1) {
            var below = level.getBlockState(pos.set(x, y - 1, z));
            if (!below.isAir() && !below.canBeReplaced() && !below.is(net.minecraft.tags.BlockTags.LOGS)
                    && !below.is(net.minecraft.tags.BlockTags.LEAVES)) break;
            y--;
        }
        return y;
    }

    // Raises the desert one chunk a tick, so the game keeps running
    private static void buildDesert(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        Lair data = lair(level);
        if (!data.chosen || data.built || data.spawned) return;
        BlockPos c = data.marker;
        if (data.step == 0) { // the height the whole desert sits at
            level.getChunk(c.getX() >> 4, c.getZ() >> 4);
            int y = net.minecraft.util.Mth.clamp(soil(level, c.getX(), c.getZ()),
                    level.getSeaLevel() + 1, level.getSeaLevel() + 40);
            data.marker = c = new BlockPos(c.getX(), y, c.getZ());
        }
        int minX = (c.getX() - DESERT) >> 4, minZ = (c.getZ() - DESERT) >> 4;
        int across = ((c.getX() + DESERT) >> 4) - minX + 1, deep = ((c.getZ() + DESERT) >> 4) - minZ + 1;
        if (data.step >= across * deep) {
            data.built = true;
            data.setDirty();
            return;
        }
        var chunk = level.getChunk(minX + data.step % across, minZ + data.step / across);
        data.step++;
        data.setDirty();
        var pos = new BlockPos.MutableBlockPos();
        boolean touched = false;
        for (int x = chunk.getPos().getMinBlockX(); x <= chunk.getPos().getMaxBlockX(); x++) {
            for (int z = chunk.getPos().getMinBlockZ(); z <= chunk.getPos().getMaxBlockZ(); z++) {
                double far = Math.hypot(x - c.getX(), z - c.getZ());
                if (far > DESERT) continue;
                touched = true;
                int height = c.getY();
                if (far > FLAT) { // slopes into the country around it
                    height = (int) Math.round(net.minecraft.util.Mth.lerp((far - FLAT) / (DESERT - FLAT),
                            c.getY(), soil(level, x, z)));
                }
                int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z);
                for (int y = top; y >= height; y--) {
                    pos.set(x, y, z);
                    var state = level.getBlockState(pos);
                    if (!state.isAir() && natural(state)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2 | 16);
                }
                for (int y = height - 1; y > height - 24 && y > level.getMinBuildHeight(); y--) {
                    pos.set(x, y, z);
                    var state = level.getBlockState(pos);
                    boolean hollow = state.isAir() || state.canBeReplaced();
                    if (y <= height - 7 && !hollow) break; // solid from here down
                    if (state.isAir() || natural(state)) {
                        level.setBlock(pos, (y > height - 4 ? Blocks.SAND : Blocks.SANDSTONE).defaultBlockState(),
                                2 | 16);
                    }
                }
            }
        }
        if (touched) { // so it counts as desert too, sky and all
            var server = event.getServer();
            int x = chunk.getPos().getMinBlockX(), z = chunk.getPos().getMinBlockZ();
            server.getCommands().performPrefixedCommand(
                    server.createCommandSourceStack().withLevel(level).withSuppressedOutput(),
                    "fillbiome " + x + " " + (c.getY() - 8) + " " + z + " " + (x + 15) + " " + (c.getY() + 23)
                            + " " + (z + 15) + " minecraft:desert");
        }
    }

    private static boolean desert(ServerLevel level, BlockPos at) {
        return level.getBiome(at).is(net.minecraft.world.level.biome.Biomes.DESERT);
    }

    // For /bloomworm summon: a dry desert plain with barely any rise and fall for 48 blocks around
    private static boolean flatDesert(ServerLevel level, BlockPos at) {
        int sea = level.getSeaLevel(), low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int dx = -48; dx <= 48; dx += 16) {
            for (int dz = -48; dz <= 48; dz += 16) {
                int x = at.getX() + dx, z = at.getZ() + dz;
                int y = level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                low = Math.min(low, y);
                high = Math.max(high, y);
                if (high - low > 6 || low < sea || !desert(level, new BlockPos(x, y, z))) return false;
            }
        }
        return true;
    }

    // Shows the marker and starts the entrance for whoever walks into it
    private static void watchMarker(ServerTickEvent.Post event) {
        var server = event.getServer();
        ServerLevel level = server.overworld();
        if (server.getTickCount() % 10 != 0 || level.getDifficulty() == Difficulty.PEACEFUL) return;
        Lair data = lair(level);
        if (data.spawned) return;
        boolean ready = level.getDayTime() / 24000L >= DAY;
        if (!data.chosen) { // placed far from whoever is playing once the day comes
            if (!ready && !data.forced) return;
            BlockPos at = null;
            for (ServerPlayer player : level.players()) {
                if (player.isSpectator()) continue;
                BlockPos titan = ZombieBoss.site(level);
                at = farSpot(level, player, titan);
                break;
            }
            if (at == null) return;
            data.marker = at;
            data.chosen = true;
            data.built = data.announced = false;
            data.step = 0;
            data.setDirty();
        }
        if (!data.built) return; // the desert is still forming
        BlockPos c = data.marker;
        showMarker(level, c, c.getY());

        if (!data.announced) {
            data.announced = true;
            data.setDirty();
            server.getPlayerList().broadcastSystemMessage(Component.literal(
                    "A desert has risen. A marker is glowing at X " + c.getX() + ", Z " + c.getZ()), false);
        }
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || !player.isAlive() || Math.abs(player.getY() - c.getY()) > 8
                    || Math.hypot(player.getX() - c.getX() - 0.5, player.getZ() - c.getZ() - 0.5) > MARKER) continue;
            if (!ready || player.isCreative()) {
                player.displayClientMessage(Component.literal(ready ? "Switch to survival to wake it"
                        : "The ground is still. Come back on day " + DAY), true);
                continue;
            }
            Sandworm worm = spawn(level, c, true);
            if (worm == null) return;
            worm.victim = player.getUUID();
            worm.change(CINEMA);
            java.util.List<ServerPlayer> cast = new java.util.ArrayList<>();
            cast.add(player); // the one who woke it leads
            for (ServerPlayer other : level.players()) {
                if (other != player && other.isAlive() && !other.isSpectator()
                        && other.distanceToSqr(player) <= 48 * 48) cast.add(other);
            }
            // the scene plays out in the direction the leader was looking
            BlockPos ahead = BlockPos.containing(player.position()
                    .add(Vec3.directionFromRotation(0, player.getYRot()).scale(30)));
            Intro intro = new Intro(ahead, player.getX(), player.getY(), player.getZ(),
                    cast.stream().map(ServerPlayer::getId).toList());
            for (ServerPlayer viewer : cast) {
                viewer.stopRiding();
                safe.put(viewer.getUUID(), level.getGameTime() + SCENE_END);
                PacketDistributor.sendToPlayer(viewer, intro);
            }
            quietAt = player.position();
            quietUntil = level.getGameTime() + SCENE_END;
            killZombies(level, quietAt);
            data.spawned = true;
            data.setDirty();
            server.getPlayerList().broadcastSystemMessage(Component.literal("The ground is moving..."), false);
            return;
        }
    }

    // A pillar of light seen from far off, and a circle on the ground marking exactly where to stand
    private static void showMarker(ServerLevel level, BlockPos c, int y) {
        var dust = new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(1, 0.55F, 0.1F), 2.5F);
        double x = c.getX() + 0.5, z = c.getZ() + 0.5;
        for (ServerPlayer player : level.players()) {
            for (int i = 0; i < 40; i++) {
                level.sendParticles(player, ParticleTypes.END_ROD, true, x, y + 1 + i * 2, z, 1, 0.15, 0.6, 0.15, 0);
            }
            if (player.distanceToSqr(x, y, z) > 96 * 96) continue;
            for (int i = 0; i < 48; i++) {
                double a = i * Math.PI / 24;
                level.sendParticles(player, dust, true, x + Math.cos(a) * MARKER, y + 0.3,
                        z + Math.sin(a) * MARKER, 1, 0, 0, 0, 0);
            }
        }
    }

    // The first open block on solid ground near this height, in this column. Used by both sides
    static Vec3 floor(Level level, Vec3 at) {
        var pos = new BlockPos.MutableBlockPos();
        int x = net.minecraft.util.Mth.floor(at.x), z = net.minecraft.util.Mth.floor(at.z);
        for (int y = net.minecraft.util.Mth.floor(at.y) + 12; y > level.getMinBuildHeight(); y--) {
            pos.set(x, y - 1, z);
            if (level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) continue;
            pos.set(x, y, z);
            if (level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()) return new Vec3(at.x, y, at.z);
        }
        return at;
    }

    static WormPath path(Vec3 from, Vec3 to, float height) {
        return new WormPath(to.subtract(from).horizontalDistance(), height, to.y - from.y);
    }

    private static Sandworm spawn(ServerLevel level, BlockPos at, boolean temple) {
        Sandworm worm = TYPE.get().create(level);
        if (worm == null) return null;
        worm.home = at;
        worm.fromTemple = temple;
        worm.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
        worm.setPersistenceRequired();
        return level.addFreshEntity(worm) ? worm : null;
    }

    static boolean previewIntro(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        BlockPos ahead = BlockPos.containing(player.position()
                .add(Vec3.directionFromRotation(0, player.getYRot()).scale(30)));
        Sandworm worm = spawn(level, ahead, false);
        if (worm == null) return false;
        worm.previewLeft = SCENE_END - 1;
        worm.setInvulnerable(true);
        worm.victim = player.getUUID();
        worm.change(CINEMA);
        player.stopRiding();
        safe.put(player.getUUID(), level.getGameTime() + SCENE_END);
        PacketDistributor.sendToPlayer(player, new Intro(ahead, player.getX(), player.getY(), player.getZ(),
                java.util.List.of(player.getId())));
        return true;
    }

    private static void commands(RegisterCommandsEvent event) {
        for (String name : new String[] {"bloomworm", "sandworm"}) {
            event.getDispatcher().register(Commands.literal(name).requires(source -> source.hasPermission(2))
                    .then(Commands.literal("summon").executes(c -> {
                        ServerLevel level = c.getSource().getLevel();
                        BlockPos at = BlockPos.containing(c.getSource().getPosition()).offset(12, 0, 0);
                        if (!flatDesert(level, at)) {
                            c.getSource().sendFailure(Component.literal("The Bloom Worm needs a flat desert plain"));
                            return 0;
                        }
                        return spawn(level, at, false) != null ? 1 : 0;
                    }))
                    .then(Commands.literal("locate").executes(c -> {
                        Lair data = lair(c.getSource().getLevel());
                        BlockPos at = data.marker;
                        c.getSource().sendSuccess(() -> Component.literal(!data.chosen
                                ? "No marker yet: it appears on day " + DAY
                                : "Marker: X " + at.getX() + ", Z " + at.getZ()
                                        + (data.built ? "" : " (the desert is still forming)")), false);
                        return 1;
                    }))
                    // picks a new place 150 to 250 blocks off, and lets the entrance play again
                    .then(Commands.literal("marker").executes(c -> {
                        Lair data = lair(c.getSource().getLevel());
                        data.chosen = data.spawned = data.built = false;
                        data.forced = true;
                        data.setDirty();
                        c.getSource().sendSuccess(() -> Component.literal(
                                "A new desert is forming 150 to 250 blocks away"), true);
                        return 1;
                    }))
                    // worlds made by an older version still have the arena standing
                    .then(Commands.literal("removearena").executes(c -> {
                        removeArena(c.getSource().getServer().overworld(), OLD_ARENA);
                        c.getSource().sendSuccess(() -> Component.literal("The old arena has been removed"), true);
                        return 1;
                    })));
        }
    }

    // Takes down the arena older versions built. Only its own kinds of block, so other builds there survive
    private static void removeArena(ServerLevel level, BlockPos c) {
        var stone = java.util.Set.of(Blocks.SANDSTONE, Blocks.CUT_SANDSTONE, Blocks.SMOOTH_SANDSTONE,
                Blocks.CHISELED_SANDSTONE, Blocks.SANDSTONE_WALL, Blocks.ORANGE_TERRACOTTA, Blocks.BLUE_TERRACOTTA,
                Blocks.LANTERN);
        for (int x = -28; x <= 28; x++) {
            for (int z = -40; z <= 28; z++) {
                for (int y = -1; y <= 22; y++) {
                    BlockPos at = c.offset(x, y, z);
                    if (!stone.contains(level.getBlockState(at).getBlock())) continue;
                    level.setBlock(at, y < 0 ? ZombieBlocks.ROTTED_SAND.get().defaultBlockState()
                            : Blocks.AIR.defaultBlockState(), 2 | 16);
                }
            }
        }
    }

    // ---- fighting ----

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(STATE, EMERGE);
        builder.define(FROM, BlockPos.ZERO);
        builder.define(GOAL, BlockPos.ZERO);
        builder.define(MARKS, new CompoundTag());
        builder.define(BURIED, false);
        builder.define(FRENZIED, false);
        builder.define(WALL, new CompoundTag());
    }

    java.util.List<Vec3> wall() {
        java.util.List<Vec3> found = new java.util.ArrayList<>();
        for (long at : entityData.get(WALL).getLongArray("at")) found.add(Vec3.atBottomCenterOf(BlockPos.of(at)));
        return found;
    }

    boolean buried() {
        return entityData.get(BURIED);
    }

    Vec3 from() {
        return Vec3.atBottomCenterOf(entityData.get(FROM));
    }

    Vec3 goal() {
        return Vec3.atBottomCenterOf(entityData.get(GOAL));
    }

    java.util.List<Vec3> marks() {
        java.util.List<Vec3> found = new java.util.ArrayList<>();
        for (long at : entityData.get(MARKS).getLongArray("at")) found.add(Vec3.atBottomCenterOf(BlockPos.of(at)));
        return found;
    }

    private void mark(java.util.List<Vec3> at) {
        CompoundTag tag = new CompoundTag();
        tag.putLongArray("at", at.stream().mapToLong(v -> BlockPos.containing(v).asLong()).toArray());
        entityData.set(MARKS, tag);
    }

    // {ticks of warning, ticks in the air, height of the arc, blast radius, damage}. Null for anything else
    static float[] dive(int state) {
        return switch (state) {
            case LUNGE -> new float[] {26, 24, 62, CIRCLE + 1, 36};
            case LEAP -> new float[] {24, 24, 80, CIRCLE + 1, 42};
            case LAUNCH -> new float[] {1, 36, 100, CIRCLE + 1, 50};
            case AMBUSH -> new float[] {50, 40, 105, CIRCLE + 1, 46};
            case CHARGE -> new float[] {24, 24, 40, CIRCLE + 1, 34};
            default -> null;
        };
    }

    // Goes into the ground here and comes down head first on the target, whole body showing on the way
    private void startDive(int state, Vec3 target) {
        startDive(state, target, null);
    }

    // from: where to burst out, or null to pick somewhere
    private void startDive(int state, Vec3 target, Vec3 from) {
        Vec3 here = flat(position());
        Vec3 way = flat(target).subtract(here).multiply(1, 0, 1);
        way = way.length() < 1 ? ahead() : way.normalize();
        Vec3 to = flat(clamp(target));
        double least = state == CHARGE ? 110 : 70; // short of this the body would not fit in the arc
        Vec3 start = from;
        if (start == null) { // under the sand it can come at you from any side
            double angle = random.nextDouble() * Math.PI * 2;
            Vec3 side = state() == TUNNEL ? new Vec3(Math.cos(angle), 0, Math.sin(angle)) : way.scale(-1);
            start = flat(to.add(side.scale(least + random.nextInt(12))));
        }
        hunted = null;
        entityData.set(BURIED, true);
        entityData.set(FROM, BlockPos.containing(start));
        entityData.set(GOAL, BlockPos.containing(to));
        change(state);
        double closest = 12 * 12; // follow whoever it is aimed at
        for (ServerPlayer player : ((ServerLevel) level()).players()) {
            double d = player.position().distanceToSqr(target);
            if (d < closest && player.isAlive() && !player.isSpectator() && !player.isCreative()) {
                closest = d;
                hunted = player.getUUID();
            }
        }
    }

    private Vec3 flat(Vec3 at) {
        return floor(level(), at);
    }

    private void tickDive(ServerLevel level, float[] spec, int t) {
        float length = path(from(), goal(), spec[2]).length();
        int lock = Math.max(1, (int) (spec[0] + spec[1] * length / (length + WormPath.BODY)) - DODGE);
        if (t == lock) { // the cue to run
            Vec3 spot = goal();
            level.playSound(null, spot.x, spot.y, spot.z, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.HOSTILE, 4, 0.5F);
        }
        if (hunted != null && t < lock
                && level.getPlayerByUUID(hunted) instanceof ServerPlayer quarry && quarry.isAlive()) {
            entityData.set(GOAL, BlockPos.containing(flat(clamp(quarry.position()))));
        }
        Vec3 a = from(), b = goal(), way = b.subtract(a);
        int warn = (int) spec[0];
        float radius = spec[3], damage = spec[4];
        float yaw = (float) (Math.atan2(way.z, way.x) * 180 / Math.PI) - 90;
        setYRot(yaw);
        yBodyRot = yHeadRot = yaw;
        if (t == 1) {
            struck.clear();
            sound(SoundEvents.RAVAGER_ROAR, 5, 0.5F);
        }
        if (t % 3 == 1) {
            ring(level, b, radius, 60);
            ring(level, a, 4, 24);
        }
        if (t % 20 == 1) sound(SoundEvents.WARDEN_HEARTBEAT, 5, 0.6F);
        if (t < warn) {
            sand(level, a, 60, 8);
            return;
        }
        WormPath path = path(a, b, spec[2]);
        float total = path.length() + WormPath.BODY;
        float s = total * Math.min(1, (t - warn) / spec[1]), last = total * Math.max(0, (t - 1 - warn) / spec[1]);
        Vec3 forward = way.multiply(1, 0, 1).normalize();
        if (t == warn) {
            level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, a.x, a.y + 2, a.z, 60, 9, 2, 9, 0.02);
            sound(SoundEvents.GENERIC_EXPLODE.value(), 5, 0.4F);
            sand(level, a, 300, 3);
            sound(SoundEvents.WARDEN_EMERGE, 5, 0.9F);
        }
        float[] head = path.at(s);
        Vec3 at = a.add(forward.scale(head[0])).add(0, head[1], 0);
        // the renderer draws the whole arc itself; the entity must not stray somewhere that stops ticking
        Vec3 held = at.subtract(b).horizontalDistance() > 60 ? b : at;
        setPos(held.x, held.y, held.z);
        // the whole body is a weapon on the way past
        for (float back = 0; back <= WormPath.BODY; back += 5) {
            float[] part = path.at(s - back);
            if (part[1] < Math.min(0, b.y - a.y) - 2) continue;
            Vec3 middle = a.add(forward.scale(part[0])).add(0, part[1], 0);
            for (LivingEntity player : victims(level)) {
                if (player.position().add(0, 1, 0).distanceToSqr(middle) < 5 * 5 && !struck.contains(player.getUUID())
                        && strike(player, damage * 0.7F)) {
                    struck.add(player.getUUID());
                    fling(player, forward.scale(1.4).add(0, 0.7, 0));
                }
            }
        }
        if (last < path.length() && s >= path.length()) {
            level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, b.x, b.y + 2, b.z, 90, 11, 3, 11, 0.03);
            slam(level, b, radius, damage, 1.3);
        }
        if (s > path.length()) sand(level, b, 60, 3);
        if (t >= warn + spec[1]) {
            setPos(b.x, b.y, b.z);
            change(TUNNEL); // straight on under the sand
        }
    }

    int state() {
        return entityData.get(STATE);
    }

    // The cutscene poses its own worm directly, on the client
    void pose(int state, int time) {
        if (state() != state) entityData.set(STATE, state);
        stateTime = time;
    }

    private void change(int state) {
        entityData.set(STATE, state);
        stateTime = 0;
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (STATE.equals(key)) stateTime = 0;
        if (WALL.equals(key)) wallBorn = tickCount;
    }

    @Override
    public void tick() {
        super.tick();
        stateTime++;
        // the animation keeps pace with the faster attacks
        if (level().isClientSide() && entityData.get(FRENZIED) && tickCount % 2 == 0) stateTime++;
        if (getId() > 0) placeParts(); // not the cutscene's stand-in
        setDeltaMovement(Vec3.ZERO);
        // burning shows as flames and smoke; not while it is out of sight
        if (level() instanceof ServerLevel level && isOnFire() && tickCount % 4 == 0
                && state() != CINEMA && state() != TUNNEL && state() != MARK) {
            level.sendParticles(ParticleTypes.FLAME, getX(), getY() + 12, getZ(), 25, 5, 7, 5, 0.02);
            level.sendParticles(ParticleTypes.SMOKE, getX(), getY() + 16, getZ(), 8, 5, 6, 5, 0.01);
        }
    }

    @Override
    protected void customServerAiStep() {
        ServerLevel level = (ServerLevel) level();
        if (home == null) home = blockPosition();
        bar.setProgress(getHealth() / getMaxHealth());
        if (previewLeft > 0) {
            bar.setVisible(false);
            if (--previewLeft == 0) discard();
            return;
        }
        if (gut != null) {
            gut.tick(this);
            if (gut != null && gut.over) {
                if (gut.preview) discard(); // it was only there for /cutscene
                gut = null;
            }
            return;
        }
        // half health (or a world saved during the old cutscene): the music changes and it goes wild
        if (finale != 5 && isAlive() && (finale != 0 || getHealth() <= getMaxHealth() / 2)) {
            finale = 5;
            frenzy = 20 * 45;
            pile = blockPosition(); // where the theme is sent from
            bar.setVisible(true);
            if (state() == CINEMA) change(EMERGE);
            sound(SoundEvents.ENDER_DRAGON_GROWL, 5, 0.5F);
            playOblivion(level);
        }

        ServerPlayer prey = null;
        double best = 128 * 128;
        for (ServerPlayer player : level.players()) {
            double d = player.distanceToSqr(Vec3.atBottomCenterOf(home));
            if (d < best && player.isAlive() && !player.isSpectator() && !player.isCreative()) {
                best = d;
                prey = player;
            }
        }
        if (prey == null) {
            if (state() != EMERGE && state() != IDLE && state() != CINEMA) {
                ground();
                change(IDLE);
            }
            // everyone fled or died: it goes back under and waits
            // past half way it waits for them instead, so the fight is not lost
            if (finale == 0 && fromTemple && state() != CINEMA && ++empty > 600) discard();
            if (state() != EMERGE && state() != CINEMA) return;
        } else {
            empty = 0;
        }

        if (prey != null) watch(prey);
        if (getHealth() < getMaxHealth() / 2 && tickCount % 4 == 0 && state() != CINEMA && state() != TUNNEL) {
            level.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 14, getZ(), 12, 6, 8, 6, 0.02);
            level.sendParticles(ParticleTypes.FLAME, getX(), getY() + 10, getZ(), 6, 6, 8, 6, 0.03);
        }
        tickWall(level);
        if (tickCount % 10 == 0 && (state() == REST || state() == RISE || state() == SPRAY || state() == SPORES)) {
            for (LivingEntity near : victims(level)) { // zombies crowding its neck get crushed
                if (!(near instanceof ServerPlayer) && near.distanceToSqr(this) < 20 * 20) strike(near, 30);
            }
        }
        boolean angry = enraged() || getHealth() < getMaxHealth() / 2;
        if (enraged() && tickCount % 40 == 0) playOblivion(level); // also for anyone who comes back
        if (sporeWait > 0) sporeWait--;
        tickCloud(level);
        entityData.set(FRENZIED, enraged()); // mad for the rest of the fight: everything runs faster
        if (enraged() && state() != EMERGE && state() != CINEMA) {
            if (tickCount % 4 == 0) level.sendParticles(ParticleTypes.ANGRY_VILLAGER,
                    getX(), getY() + 18, getZ(), 6, 5, 5, 5, 0);
            if (tickCount % 2 == 0 && stateTime > 0) { // an extra step every other tick: 1.5 times as fast
                act(level, prey, angry);
                if (stateTime == 0) return; // it moved on to something new
                stateTime++;
            }
        }
        act(level, prey, angry);
    }

    private void act(ServerLevel level, ServerPlayer prey, boolean angry) {
        int t = stateTime;
        float[] spec = dive(state());
        if (spec != null) {
            tickDive(level, spec, t);
            return;
        }
        switch (state()) {
            case CINEMA -> { // out of sight while the entrance plays
                if (t < SCENE_END) return;
                ServerPlayer target = victim == null ? null : level.getServer().getPlayerList().getPlayer(victim);
                if (target == null) target = prey;
                if (target == null) {
                    discard();
                    return;
                }
                Vec3 goal = flat(clamp(target.position()));
                Vec3 toward = Vec3.atBottomCenterOf(home).subtract(goal).multiply(1, 0, 1);
                if (toward.length() < 1) toward = new Vec3(0, 0, -1);
                Vec3 start = flat(goal.add(toward.normalize().scale(85)));
                setPos(start.x, start.y, start.z);
                startDive(AMBUSH, goal);
            }
            case EMERGE -> {
                if (t == 1) ground();
                sand(level, position(), 20, 2.5);
                if (t == 1) sound(SoundEvents.WARDEN_EMERGE, 3, 0.6F);
                if (t >= 50) change(IDLE);
            }
            case IDLE -> { // only a breath before it goes back under
                face(prey);
                if (t >= 4) change(BURROW);
            }
            case SPRAY -> {
                if (t < 10) face(prey);
                if (t == 10) sound(SoundEvents.ENDER_DRAGON_GROWL, 3, 0.6F);
                if (t >= 14 && t <= 34) {
                    Vec3 ahead = ahead();
                    for (int d = 8; d <= 56; d += 3) {
                        spores(level, position().add(ahead.scale(d)).add(0, Math.max(1, 22 - d * 0.6), 0), 8, d * 0.1);
                    }
                    if (t % 5 == 0) {
                        for (LivingEntity player : victims(level)) {
                            Vec3 to = player.position().subtract(position()).multiply(1, 0, 1);
                            if (to.length() < 60 && to.normalize().dot(ahead) > 0.85 && hasLineOfSight(player)
                                    && strike(player, 9)) {
                                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80, 1));
                                player.addEffect(new MobEffectInstance(MobEffects.HUNGER, 120));
                            }
                        }
                    }
                }
                if (t >= 45) change(IDLE);
            }
            case BURROW -> {
                sand(level, position(), 15, 2);
                if (t == 1) sound(SoundEvents.WARDEN_DIG, 3, 0.7F);
                if (t >= 12) {
                    lurches = 0;
                    change(TUNNEL);
                }
            }
            case TUNNEL -> { // unseen for a moment, then out again
                sand(level, position(), 12, 1.5);
                if (t % 5 == 1) sound(SoundEvents.SAND_BREAK, 3, 0.5F);
                if (t < (angry ? 3 : 7)) return;
                if (lurches >= untilRest) {
                    lurches = 0;
                    untilRest = (enraged() ? 4 : 2) + random.nextInt(2);
                    // surfaces in your way if you are running, otherwise close by
                    double angle = random.nextDouble() * Math.PI * 2;
                    Vec3 spot = running() ? prey.position().add(heading.normalize().scale(16))
                            : prey.position().add(Math.cos(angle) * 14, 0, Math.sin(angle) * 14);
                    spot = flat(clamp(spot));
                    setPos(spot.x, spot.y, spot.z);
                    look(prey.position());
                    change(RISE);
                } else {
                    lurch(prey);
                }
            }
            case RISE -> { // the whole head comes up
                if (t == 1) sound(SoundEvents.WARDEN_EMERGE, 4, 0.7F);
                sand(level, position(), 25, 3);
                if (t >= 16) {
                    mark(java.util.List.of());
                    change(REST);
                }
            }
            case REST -> rest(level, prey, t, angry);
            case MARK -> { // the circle is fixed here: run out of it
                if (t == 1) {
                    Vec3 goal = flat(clamp(prey.position()));
                    Vec3 back = flat(position()).subtract(goal);
                    if (back.length() < 1) back = new Vec3(1, 0, 0);
                    entityData.set(FROM, BlockPos.containing(goal.add(back.normalize().scale(80))));
                    entityData.set(GOAL, BlockPos.containing(goal));
                    sound(SoundEvents.WARDEN_SONIC_CHARGE, 4, 0.6F);
                }
                if (t % 3 == 1) {
                    ring(level, goal(), CIRCLE, 80);
                    ring(level, goal(), CIRCLE * t / 24, 40);
                }
                sand(level, from(), 12, 1.2);
                if (t >= (angry ? 20 : 26)) {
                    setPos(from().x, from().y, from().z);
                    change(LAUNCH);
                }
            }
            case TAIL -> { // jump over it
                if (t < 10) face(prey);
                if (t == 1) struck.clear();
                sand(level, position(), 6, 3);
                if (t >= 12 && t <= 32) {
                    if (t % 5 == 2) sound(SoundEvents.PLAYER_ATTACK_SWEEP, 4, 0.5F);
                    float sweep = tailAngle(t);
                    double world = Math.toRadians(sweep - getYRot());
                    sand(level, position().add(Math.sin(world) * 30, 0, Math.cos(world) * 30), 60, 2.5);
                    for (LivingEntity player : victims(level)) {
                        Vec3 to = player.position().subtract(position());
                        float angle = (float) Math.toDegrees(Math.atan2(to.x, to.z)) + getYRot();
                        if (Math.hypot(to.x, to.z) < 48 && to.y < 1.0 && to.y > -3
                                && Math.abs(net.minecraft.util.Mth.wrapDegrees(angle - sweep)) < 14
                                && !struck.contains(player.getUUID())
                                && strike(player, 28)) {
                            struck.add(player.getUUID());
                            fling(player, to.multiply(1, 0, 1).normalize().scale(1.5).add(0, 0.5, 0));
                        }
                    }
                }
                if (t >= 40) change(IDLE);
            }
            case SPORES -> {
                if (t == 1) sound(SoundEvents.ENDER_DRAGON_GROWL, 4, 1.4F);
                spores(level, position().add(0, 8, 0), 25, 1.5 + t * 0.2);
                if (t == 20) {
                    cloud = position();
                    cloudTime = 200;
                    sporeWait = 360;
                    sound(SoundEvents.PUFFER_FISH_BLOW_UP, 4, 0.5F);
                    spores(level, cloud.add(0, 2, 0), 600, 8);
                }
                if (t >= 36) change(IDLE);
            }
            case SNARE -> { // vines burst from where you stood
                face(prey);
                if (t == 1) {
                    marks.clear();
                    for (ServerPlayer player : level.players()) {
                        if (player.distanceToSqr(this) < 90 * 90 && !player.isSpectator() && !player.isCreative()) {
                            marks.add(player.position());
                        }
                    }
                    mark(marks);
                    sound(SoundEvents.ROOTS_BREAK, 4, 0.5F);
                }
                for (Vec3 mark : marks) {
                    if (t < 20 && t % 3 == 0) ring(level, mark, 5, 30);
                    if (t >= 20 && t < 30) vines(level, mark.add(0, (t - 20) * 0.25, 0), 30, 0.8);
                }
                if (t == 20) {
                    for (LivingEntity player : victims(level)) {
                        if (marks.stream().anyMatch(m -> m.distanceToSqr(player.position()) < 30)
                                && strike(player, 18)) {
                            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 5));
                        }
                    }
                }
                if (t >= 32) change(IDLE);
            }
            case MORTAR -> { // lobs spore pods that burst where they land
                face(prey);
                if (t == 1) {
                    marks.clear();
                    marks.add(flat(clamp(prey.position())));
                    marks.add(flat(clamp(predict(prey, 30))));
                    for (int i = 0; i < 5; i++) {
                        marks.add(flat(clamp(prey.position().add(random.nextInt(15) - 7, 0, random.nextInt(15) - 7))));
                    }
                    for (int i = 0; i < 3; i++) {
                        marks.add(flat(clamp(prey.position().add(random.nextInt(25) - 12, 0, random.nextInt(25) - 12))));
                    }
                    mark(marks);
                    sound(SoundEvents.LLAMA_SPIT, 4, 0.4F);
                }
                for (Vec3 mark : marks) {
                    if (t % 4 == 1) ring(level, mark, 6, 36);
                }
                if (t == 30) {
                    for (Vec3 mark : marks) {
                        spores(level, mark.add(0, 1, 0), 60, 1.5);
                        level.sendParticles(ParticleTypes.EXPLOSION, mark.x, mark.y + 0.5, mark.z, 1, 0, 0, 0, 0);
                    }
                    for (LivingEntity player : victims(level)) {
                        if (marks.stream().anyMatch(m -> m.distanceToSqr(player.position()) < 36)
                                && strike(player, 22)) {
                            player.addEffect(new MobEffectInstance(MobEffects.POISON, 80));
                        }
                    }
                    sound(SoundEvents.GENERIC_EXPLODE.value(), 3, 1.3F);
                }
                if (t >= 40) change(IDLE);
            }
            default -> {
                if (WormAttacks.is(state())) tickAttack(level, prey, t);
            }
        }
    }

    private void watch(ServerPlayer prey) {
        Vec3 now = prey.position();
        if (prey.getUUID().equals(watched) && now.distanceToSqr(lastSeen) < 9) {
            heading = heading.scale(0.85).add(now.subtract(lastSeen).multiply(0.15, 0, 0.15));
        } else {
            heading = Vec3.ZERO;
        }
        watched = prey.getUUID();
        lastSeen = now;
    }

    private boolean running() {
        return heading.length() > 0.12;
    }

    // Where the prey will be in a while if it carries on as it is
    private Vec3 predict(ServerPlayer prey, float ticks) {
        Vec3 lead = heading.scale(ticks);
        if (lead.length() > 40) lead = lead.normalize().scale(40);
        return prey.position().add(lead);
    }

    // One of the dives, never the same twice running
    private void lurch(ServerPlayer prey) {
        lurches++;
        if (random.nextInt(3) == 0) { // goes for whoever is weakest
            for (ServerPlayer player : ((ServerLevel) level()).players()) {
                if (player.isAlive() && !player.isSpectator() && !player.isCreative()
                        && player.distanceToSqr(this) < 80 * 80 && player.getHealth() < prey.getHealth()) {
                    prey = player;
                }
            }
        }
        boolean tracked = prey.getUUID().equals(watched);
        if (tracked && running() && wallTime <= 0 && random.nextInt(3) == 0) {
            cutOff(prey);
            return;
        }
        int[] dives = {LUNGE, LEAP, CHARGE, MARK};
        int move;
        do {
            move = dives[random.nextInt(dives.length)];
        } while (move == lastMove);
        lastMove = move;
        if (move == MARK) {
            entityData.set(BURIED, true);
            change(MARK);
        } else {
            startDive(move, prey.position());
        }
    }

    // A wall of thorns across your path, and then it comes at you head on from beyond it
    private void cutOff(ServerPlayer prey) {
        Vec3 way = heading.normalize(), side = new Vec3(-way.z, 0, way.x);
        Vec3 middle = prey.position().add(way.scale(14));
        java.util.List<Vec3> wall = new java.util.ArrayList<>();
        for (int i = -6; i <= 6; i++) wall.add(flat(middle.add(side.scale(i * 3.5))));
        CompoundTag tag = new CompoundTag();
        tag.putLongArray("at", wall.stream().mapToLong(v -> BlockPos.containing(v).asLong()).toArray());
        entityData.set(WALL, tag);
        wallTime = 140;
        prey.displayClientMessage(Component.literal("The Bloom Worm is cutting you off!"), true);
        sound(SoundEvents.ROOTS_BREAK, 5, 0.5F);
        Vec3 goal = prey.position();
        startDive(LEAP, goal, flat(goal.add(way.scale(80))));
        hunted = prey.getUUID();
    }

    private void tickWall(ServerLevel level) {
        if (wallTime <= 0) return;
        if (--wallTime == 0) {
            entityData.set(WALL, new CompoundTag());
            return;
        }
        if (wallTime > 132) return; // still rising
        java.util.List<Vec3> wall = wall();
        for (LivingEntity player : victims(level)) {
            for (Vec3 at : wall) {
                Vec3 off = player.position().subtract(at);
                if (Math.hypot(off.x, off.z) < 2.4 && off.y > -2 && off.y < 9) {
                    if (strike(player, 8)) {
                        Vec3 back = off.multiply(1, 0, 1);
                        fling(player, (back.length() < 0.1 ? ahead() : back.normalize()).scale(1.1).add(0, 0.4, 0));
                    }
                    break;
                }
            }
        }
    }

    // Head up and catching its breath: the time to hit it
    private void rest(ServerLevel level, ServerPlayer prey, int t, boolean angry) {
        face(prey);
        // 3 seconds, or 2 when mad. A mad worm counts 1.5 ticks per tick, so 60 takes it 2 seconds
        if (t >= 60) {
            if (getHealth() < getMaxHealth() * 0.4F && sporeWait <= 0) {
                change(SPORES);
            } else if (random.nextInt(5) == 0) { // now and then one of the old ones
                int[] old = distanceTo(prey) < 45 ? new int[] {TAIL, SNARE, SPRAY} : new int[] {SPRAY, MORTAR, SNARE};
                change(old[random.nextInt(old.length)]);
            } else {
                startAttack(level, prey, nextAttack());
            }
        }
    }

    // Works through everything it knows before repeating; a newly unlocked set comes first
    private int nextAttack() {
        float health = getHealth() / getMaxHealth();
        int now = enraged() || health < 0.3F ? 3 : health < 0.55F ? 2 : health < 0.8F ? 1 : 0;
        if (now > tier) {
            tier = now;
            queue.clear();
            int first = WormAttacks.FISSURE + (now - 1) * 3;
            for (int i = 0; i < 3; i++) queue.add(first + i);
        }
        if (queue.isEmpty()) {
            for (int id = WormAttacks.TAILSLAM; id < WormAttacks.FISSURE + tier * 3; id++) queue.add(id);
            java.util.Collections.shuffle(queue);
        }
        return queue.remove(0);
    }

    private void startAttack(ServerLevel level, ServerPlayer prey, int attack) {
        face(prey);
        marks.clear();
        recent.clear();
        Vec3 at = flat(clamp(prey.position())), here = position();
        switch (attack) {
            case WormAttacks.FISSURE -> {
                double aim = Math.atan2(at.z - here.z, at.x - here.x);
                for (int line = -2; line <= 2; line++) {
                    for (int i = 0; i < 9; i++) {
                        double a = aim + line * 0.38, far = 10 + i * 5;
                        marks.add(flat(here.add(Math.cos(a) * far, 0, Math.sin(a) * far)));
                    }
                }
            }
            case WormAttacks.SKYTHORNS, WormAttacks.BLOOMS, WormAttacks.METEORS -> {
                int count = attack == WormAttacks.SKYTHORNS ? 20 : attack == WormAttacks.BLOOMS ? 14 : 14;
                for (int i = 0; i < count; i++) {
                    Vec3 spot = i % 5 == 0 ? predict(prey, i * 2)
                            : at.add(random.nextInt(33) - 16, 0, random.nextInt(33) - 16);
                    marks.add(flat(clamp(spot)));
                }
            }
            case WormAttacks.SPIRAL -> {
                for (int i = 0; i < 48; i++) {
                    double a = i * 0.5, far = 9 + i * 1.1;
                    marks.add(flat(here.add(Math.cos(a) * far, 0, Math.sin(a) * far)));
                }
            }
            case WormAttacks.TAILSLAM -> {
                marks.add(at);
                marks.add(flat(clamp(predict(prey, 40))));
            }
            default -> marks.add(at); // the geysers add more as they follow you
        }
        mark(marks);
        change(attack);
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(this) < 128 * 128) {
                player.displayClientMessage(Component.literal("\u00a76" + WormAttacks.name(attack)), true);
            }
        }
        sound(SoundEvents.RAVAGER_ROAR, 5, 0.6F);
    }

    private void tickAttack(ServerLevel level, ServerPlayer prey, int t) {
        int attack = state();
        if (attack == WormAttacks.GEYSERS && prey != null && t % 9 == 0 && marks.size() < 8) {
            marks.add(flat(clamp(marks.size() % 2 == 0 ? prey.position() : predict(prey, 18))));
            mark(marks);
        }
        var targets = victims(level);
        for (WormAttacks.Hit hit : WormAttacks.hits(attack, t, position(), marks)) {
            for (LivingEntity victim : targets) {
                Vec3 middle = victim.position().add(0, 1, 0);
                Long last = recent.get(victim.getUUID());
                if (middle.distanceTo(hit.at()) > hit.radius() + 0.5 || last != null && t - last < 14) continue;
                if (strike(victim, hit.damage())) {
                    recent.put(victim.getUUID(), (long) t);
                    Vec3 away = middle.subtract(hit.at()).multiply(1, 0, 1).normalize();
                    fling(victim, away.scale(1.1).add(0, hit.lift(), 0));
                }
            }
        }
        if (attack == WormAttacks.QUAKE) {
            for (float radius : WormAttacks.rings(t)) {
                for (LivingEntity victim : targets) {
                    Vec3 off = victim.position().subtract(position());
                    if (victim.onGround() && Math.abs(Math.hypot(off.x, off.z) - radius) < 1.6 && Math.abs(off.y) < 8
                            && strike(victim, 22)) {
                        fling(victim, new Vec3(0, 0.9, 0));
                    }
                }
            }
            if (t >= 20 && (t - 20) % 17 == 0 && t <= 71) sound(SoundEvents.GENERIC_EXPLODE.value(), 4, 0.4F);
        }
        for (int i = 0; i < marks.size(); i++) {
            if (!WormAttacks.body(attack) && attack != WormAttacks.QUAKE && attack != WormAttacks.PETALS
                    && t == WormAttacks.burstAt(attack, i)) {
                sand(level, marks.get(i), 40, 1.5);
                if (i % 3 == 0) level.playSound(null, marks.get(i).x, marks.get(i).y, marks.get(i).z,
                        SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 2, 1.1F);
            }
        }
        if (WormAttacks.body(attack) && (t == 28 || t == 45 || t == 62)) sound(SoundEvents.WARDEN_ATTACK_IMPACT, 5, 0.5F);
        if (t >= WormAttacks.length(attack)) change(IDLE);
    }

    // Survival players and ordinary zombies: whatever it can hurt
    private java.util.List<LivingEntity> victims(ServerLevel level) {
        java.util.List<LivingEntity> found = new java.util.ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (player.isAlive() && !player.isSpectator() && !player.isCreative()) found.add(player);
        }
        found.addAll(level.getEntitiesOfClass(net.minecraft.world.entity.monster.Zombie.class,
                getBoundingBox().inflate(130, 60, 130), z -> z.isAlive() && !ZombieBoss.isBoss(z)
                        && !(z instanceof net.minecraft.world.entity.monster.ZombifiedPiglin)));
        return found;
    }

    private boolean enraged() { // second half of the fight
        return finale == 5;
    }

    private boolean strike(LivingEntity victim, float damage) {
        if (!victim.hurt(damageSources().mobAttack(this), damage * POWER)) return false;
        fling(victim, new Vec3(0, 0.4, 0)); // everything shoves; some attacks then aim their own
        return true;
    }

    static float tailAngle(float t) {
        return 180 + 18 * net.minecraft.util.Mth.clamp(t - 12, 0, 20);
    }

    // Keeps it inside the temple, on the ground
    private Vec3 clamp(Vec3 at) {
        Vec3 mid = Vec3.atBottomCenterOf(home);
        Vec3 off = at.subtract(mid).multiply(1, 0, 1);
        if (off.length() > 70) off = off.normalize().scale(70);
        return new Vec3(mid.x + off.x, at.y, mid.z + off.z);
    }

    private void ground() {
        Vec3 on = flat(new Vec3(getX(), home.getY(), getZ()));
        setPos(on.x, on.y, on.z);
    }

    private void slam(ServerLevel level, Vec3 at, double radius, float damage, double lift) {
        sand(level, at, 300, radius / 2);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, at.x, at.y + 1, at.z, 1, 0, 0, 0, 0);
        sound(SoundEvents.GENERIC_EXPLODE.value(), 4, 0.5F);
        for (LivingEntity player : victims(level)) {
            Vec3 to = player.position().subtract(at);
            if (Math.hypot(to.x, to.z) < radius && Math.abs(to.y) < 10
                    && strike(player, damage)) {
                fling(player, to.multiply(1, 0, 1).normalize().scale(0.8).add(0, lift, 0));
            }
        }
    }

    private void fling(LivingEntity player, Vec3 push) {
        if (push.horizontalDistance() < 0.1) { // straight up becomes up and away
            Vec3 away = player.position().subtract(position()).multiply(1, 0, 1).normalize().scale(0.8);
            push = push.add(away);
        }
        player.setDeltaMovement(push.x * KNOCKBACK, Math.min(push.y * 1.4, 1.5), push.z * KNOCKBACK);
        player.hurtMarked = true;
    }

    private void tickCloud(ServerLevel level) {
        if (cloudTime <= 0) return;
        cloudTime--;
        if (cloudTime % 3 == 0) spores(level, cloud.add(0, 1.5, 0), 60, 7);
        if (cloudTime % 20 != 0) return;
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(cloud) < 144) {
                player.addEffect(new MobEffectInstance(MobEffects.POISON, 60));
                player.addEffect(new MobEffectInstance(MobEffects.HUNGER, 100));
                player.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 100));
            }
        }
    }

    private void spores(ServerLevel level, Vec3 at, int count, double spread) {
        level.sendParticles(new net.minecraft.core.particles.DustParticleOptions(
                new org.joml.Vector3f(0.95F, 0.55F, 0.12F), 1.5F), at.x, at.y, at.z, count, spread, spread * 0.25, spread, 0);
        level.sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, at.x, at.y, at.z, count / 3, spread, 1, spread, 0);
    }

    private void vines(ServerLevel level, Vec3 at, int count, double spread) {
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.OAK_LEAVES.defaultBlockState()),
                at.x, at.y, at.z, count, spread, 0.4, spread, 0.1);
    }

    private void ring(ServerLevel level, Vec3 at, double radius, int points) {
        var dust = new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(1, 0.25F, 0.05F), 2);
        for (int i = 0; i < points; i++) {
            double a = i * Math.PI * 2 / points;
            level.sendParticles(dust, at.x + Math.cos(a) * radius, at.y + 0.2, at.z + Math.sin(a) * radius, 1, 0, 0, 0, 0);
        }
    }

    private void look(Vec3 at) {
        float yaw = (float) (Math.atan2(at.z - getZ(), at.x - getX()) * 180 / Math.PI) - 90;
        setYRot(yaw);
        yBodyRot = yaw;
        yHeadRot = yaw;
    }

    private void face(Entity prey) {
        if (prey == null) return;
        float yaw = (float) (Math.atan2(prey.getZ() - getZ(), prey.getX() - getX()) * 180 / Math.PI) - 90;
        setYRot(yaw);
        yBodyRot = yaw;
        yHeadRot = yaw;
    }

    private Vec3 ahead() {
        return Vec3.directionFromRotation(0, getYRot());
    }

    private void sand(ServerLevel level, Vec3 at, int count, double spread) {
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,
                ZombieBlocks.ROTTED_SAND.get().defaultBlockState()), at.x, at.y + 0.3, at.z,
                count, spread, 0.5, spread, 0.2);
    }

    private void sound(SoundEvent sound, float volume, float pitch) {
        level().playSound(null, getX(), getY(), getZ(), sound, SoundSource.HOSTILE, volume, pitch);
    }

    // ---- being a boss ----

    private void startFinale(ServerLevel level) {
        finale = 1;
        finaleTime = 0;
        setHealth(getMaxHealth() / 2);
        Vec3 at = clamp(position());
        pile = BlockPos.containing(floor(level, new Vec3(at.x, home.getY(), at.z)));
        setPos(Vec3.atBottomCenterOf(pile));
        change(CINEMA); // unseen and unhurtable from here on
        bar.setVisible(false);
        entityData.set(WALL, new CompoundTag());
        entityData.set(MARKS, new CompoundTag());
        cloudTime = 0;
        Lair data = lair(level);
        data.calm = home;
        data.setDirty();
        killZombies(level, Vec3.atBottomCenterOf(home));
        for (ServerPlayer player : level.players()) { // stood clear of the hole that is coming
            if (!player.isAlive() || player.isSpectator()
                    || player.distanceToSqr(Vec3.atCenterOf(pile)) > 48 * 48) continue;
            Vec3 out = player.position().subtract(Vec3.atBottomCenterOf(pile)).multiply(1, 0, 1);
            out = out.length() < 1 ? new Vec3(0, 0, 1) : out.normalize();
            Vec3 stand = floor(level, Vec3.atBottomCenterOf(pile).add(out.scale(9)));
            player.stopRiding();
            player.teleportTo(level, stand.x, stand.y, stand.z,
                    (float) Math.toDegrees(Math.atan2(out.x, -out.z)), 10);
        }
        watchers(level, SINK_END + 20, new Finale(pile, false, java.util.List.of(), java.util.List.of()));
    }

    // Everyone nearby sees the scene and cannot be hurt while it runs
    private void watchers(ServerLevel level, int ticks, Finale scene) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(Vec3.atCenterOf(pile)) > 128 * 128) continue;
            safe.put(player.getUUID(), level.getGameTime() + ticks);
            PacketDistributor.sendToPlayer(player, scene);
        }
    }

    // A 3 by 3 bed of gold with diamonds heaped on top
    private java.util.List<BlockPos> heap() {
        java.util.List<BlockPos> found = new java.util.ArrayList<>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                found.add(pile.offset(x, 0, z));
                if (x == 0 || z == 0) found.add(pile.offset(x, 1, z));
            }
        }
        return found;
    }

    private void tickFinale(ServerLevel level) {
        finaleTime++;
        if (finale == 1) {
            if (finaleTime == PILE_AT) {
                for (BlockPos at : heap()) {
                    level.setBlock(at, (at.getY() > pile.getY() ? Blocks.DIAMOND_BLOCK : Blocks.GOLD_BLOCK)
                            .defaultBlockState(), 3);
                }
            }
            if (finaleTime >= SINK_END) finale = 2;
        } else if (finale == 2) {
            if (level.getBlockState(pile).isAir()) { // saved before the pile appeared
                finale = 1;
                finaleTime = PILE_AT - 1;
                return;
            }
            locked.addAll(heap());
            // no walking up to it: the cutscene does that, so the worm strikes as soon as it ends
            if (level.players().stream().anyMatch(p -> p.isAlive() && !p.isSpectator()
                    && p.distanceToSqr(Vec3.atBottomCenterOf(pile)) < 48 * 48)) devour(level);
        } else if (finale == 3) {
            if (finaleTime > eatEnd) resume(level);
        } else {
            resume(level); // a world saved during the old escape course
        }
    }

    // The swallow is over: the boss fight carries on from half health
    private void resume(ServerLevel level) {
        locked.clear();
        finale = 5;
        Vec3 at = Vec3.atBottomCenterOf(pile);
        for (var entry : swallowed.entrySet()) { // back out of the pit
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player == null || !player.isAlive() || player.level() != level) continue;
            Vec3 stand = floor(level, entry.getValue());
            player.resetFallDistance();
            player.setDeltaMovement(Vec3.ZERO);
            player.teleportTo(level, stand.x, stand.y, stand.z, player.getYRot(), 10);
            if (!mashed.contains(entry.getKey()) && !player.isCreative()) weaken(player);
        }
        if (!mashed.isEmpty()) { // someone got away: it is furious
            frenzy = 20 * 45;
            pile = blockPosition(); // where the theme is sent from
            sound(SoundEvents.ENDER_DRAGON_GROWL, 5, 0.5F);
            for (ServerPlayer player : level.players()) {
                if (player.distanceToSqr(Vec3.atCenterOf(pile)) < 128 * 128) {
                    player.displayClientMessage(Component.literal("\u00a7cThe Bloom Worm is in a frenzy!"), true);
                }
            }
        }
        mashed.clear();
        swallowed.clear();
        ServerPlayer near = (ServerPlayer) level.getNearestPlayer(at.x, at.y, at.z, 48, false);
        if (near != null) { // it comes up on the far side of the hole, away from you
            Vec3 away = at.subtract(near.position()).multiply(1, 0, 1);
            if (away.length() > 1) at = at.add(away.normalize().scale(20));
        }
        setPos(floor(level, clamp(at)));
        bar.setVisible(true);
        change(EMERGE);
        playOblivion(level);
    }

    // Takes over from the old theme for the rest of the fight
    private void playOblivion(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(this) < 128 * 128) {
                PacketDistributor.sendToPlayer(player,
                        new Finale(pile, false, java.util.List.of(2L), java.util.List.of()));
            }
        }
    }

    // Being swallowed costs half your health for 45 seconds, then it is handed back
    private static final ResourceLocation WEAK =
            ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "worm_fall");

    private static void weaken(ServerPlayer player) {
        var health = player.getAttribute(Attributes.MAX_HEALTH);
        var data = player.getPersistentData();
        if (health == null) return;
        if (!health.hasModifier(WEAK)) { // falling again only restarts the clock
            float lost = player.getHealth() / 2;
            health.addOrReplacePermanentModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(WEAK,
                    -0.5, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            player.setHealth(lost);
            data.putFloat("bloomLost", lost);
        }
        data.putLong("bloomWeakUntil", player.serverLevel().getServer().overworld().getGameTime() + 20 * 45);
    }

    private static void recover(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isAlive()) return;
        var data = player.getPersistentData();
        if (!data.contains("bloomWeakUntil")
                || player.serverLevel().getServer().overworld().getGameTime() < data.getLong("bloomWeakUntil")) return;
        var health = player.getAttribute(Attributes.MAX_HEALTH);
        if (health != null && health.removeModifier(WEAK)) player.heal(data.getFloat("bloomLost"));
        data.remove("bloomWeakUntil");
        data.remove("bloomLost");
    }

    // Which turn of the spiral a block is on: 0 is the ridge, 2 the deep scrape
    private static int turn(int x, int y, int z) {
        return Math.floorMod(y + (int) Math.floor(Math.atan2(z, x) / (Math.PI * 2) * 5), 5);
    }

    // How far out the pit reaches here: a ridge spirals down the wall, and the bottom is rounded
    private static double bite(int x, int y, int z) {
        double round = y <= 18 ? 12.4 : 12.4 * Math.sqrt(1 - Math.pow((y - 18) / 8.0, 2));
        return turn(x, y, z) == 0 ? round - 1.3 : round;
    }

    // Lines the wall and floor so it looks ground out by rings of teeth. Player builds are left alone
    private void toothMarks(ServerLevel level) {
        for (int y = 1; y <= 25; y++) {
            for (int x = -14; x <= 14; x++) {
                for (int z = -14; z <= 14; z++) {
                    double out = Math.hypot(x, z), edge = bite(x, Math.min(y, 24), z);
                    if (out > edge + 1.6 || y <= 24 && out <= edge) continue;
                    BlockPos at = pile.offset(x, -y, z);
                    var state = level.getBlockState(at);
                    if (state.isAir() || state.getDestroySpeed(level, at) < 0
                            || !natural(state) && !state.is(Blocks.SANDSTONE)) continue;
                    int band = y == 25 ? (int) out % 4 : turn(x, y, z); // rings on the floor
                    var block = band == 0 ? Blocks.SMOOTH_SANDSTONE : band == 2 ? Blocks.BROWN_TERRACOTTA
                            : band == 3 ? Blocks.ORANGE_TERRACOTTA : Blocks.SANDSTONE;
                    level.setBlock(at, block.defaultBlockState(), 2 | 16);
                }
            }
        }
    }

    // Takes the pile, then the sand in a 9 by 9 circle under it. The client flies each block into the mouth
    private void devour(ServerLevel level) {
        finale = 3;
        finaleTime = 0;
        java.util.List<Long> at = new java.util.ArrayList<>();
        java.util.List<Integer> blocks = new java.util.ArrayList<>();
        java.util.List<BlockPos> gone = heap();
        int treasure = gone.size();
        for (int y = 1; y <= 24; y++) {
            for (int x = -12; x <= 12; x++) {
                for (int z = -12; z <= 12; z++) {
                    if (Math.hypot(x, z) <= bite(x, y, z)) gone.add(pile.offset(x, -y, z));
                }
            }
        }
        for (int i = 0; i < gone.size(); i++) {
            BlockPos pos = gone.get(i);
            var state = level.getBlockState(pos);
            if (state.isAir() || state.hasBlockEntity() || state.getDestroySpeed(level, pos) < 0) continue;
            if (i >= treasure && !natural(state) && !state.is(Blocks.SANDSTONE)) continue; // leaves anything a player built
            at.add(pos.asLong());
            blocks.add(net.minecraft.world.level.block.Block.getId(state));
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2 | 16); // no updates, so the rim stays put
        }
        toothMarks(level);
        locked.clear();
        swallowed.clear();
        mashed.clear();
        for (ServerPlayer player : level.players()) {
            if (!player.isAlive() || player.isSpectator()
                    || player.distanceToSqr(Vec3.atCenterOf(pile)) > 48 * 48) continue;
            Vec3 out = player.position().subtract(Vec3.atBottomCenterOf(pile)).multiply(1, 0, 1);
            out = out.length() < 1 ? new Vec3(0, 0, 1) : out.normalize();
            swallowed.put(player.getUUID(), Vec3.atBottomCenterOf(pile).add(out.scale(19)));
        }
        eatEnd = 280; // the swallow and the 10 seconds of falling
        watchers(level, eatEnd, new Finale(pile, true, at, blocks));
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return super.isInvulnerableTo(source);
        return (entityData.get(BURIED) && dive(state()) != null && stateTime < dive(state())[0])
                || WormAttacks.body(state()) // its body is all over the place, not where its hitbox is
                || state() == TUNNEL || state() == MARK || state() == EMERGE || state() == CINEMA || source.is(DamageTypes.IN_WALL)
                || source.is(DamageTypes.FALL) || source.is(DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }

    // no giant sheet of fire over something this size
    @Override
    public boolean displayFireAnimation() {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    protected void doPush(Entity other) {
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    @Override
    public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        bar.addPlayer(player);
    }

    @Override
    public void stopSeenByPlayer(ServerPlayer player) {
        super.stopSeenByPlayer(player);
        bar.removePlayer(player);
    }

    @Override
    public void die(DamageSource source) {
        // a player's killing blow does not end it: it swallows them first
        if (!burned && source.getEntity() instanceof ServerPlayer player && level() instanceof ServerLevel) {
            setHealth(1);
            if (gut == null) {
                setInvulnerable(true);
                bar.setVisible(false);
                change(REST);
                gut = WormGut.swallow(this, player);
            }
            return;
        }
        super.die(source);
        bar.setProgress(0);
        if (fromTemple && level() instanceof ServerLevel level) {
            lair(level).setDirty(); // spawned stays true: it does not come back
            level.getServer().getPlayerList().broadcastSystemMessage(
                    Component.literal("The Bloom Worm has been slain!"), false);
        }
    }

    void preview(ServerPlayer player) {
        home = blockPosition();
        setInvulnerable(true);
        bar.setVisible(false);
        change(REST);
        gut = WormGut.swallow(this, player);
        gut.preview = true;
    }

    @Override
    public boolean isMultipartEntity() {
        return true;
    }

    @Override
    public net.neoforged.neoforge.entity.PartEntity<?>[] getParts() {
        if (parts == null) {
            parts = new WormPart[32];
            for (int i = 0; i < parts.length; i++) parts[i] = new WormPart(this, i == 0 ? 8 : 5.5F);
            for (int i = 0; i < parts.length; i++) parts[i].setId(getId() + i + 1);
        }
        return parts;
    }

    @Override
    public void setId(int id) {
        super.setId(id);
        if (parts != null) {
            for (int i = 0; i < parts.length; i++) parts[i].setId(id + i + 1);
        }
    }

    @Override
    public boolean isPickable() {
        return false; // only the parts can be hit
    }

    @Override
    public net.minecraft.world.phys.AABB getBoundingBoxForCulling() {
        return getBoundingBox().inflate(100);
    }

    // Lays the boxes along the body as it is drawn
    private void placeParts() {
        getParts();
        java.util.List<Vec3> spine = spine();
        for (int i = 0; i < parts.length; i++) {
            WormPart part = parts[i];
            Vec3 at = position().add(0, -60, 0); // under the sand: nothing to hit
            if (!spine.isEmpty()) { // spaced evenly between the points, so there are no gaps to swing through
                double spot = i * (spine.size() - 1) / (double) (parts.length - 1);
                int from = (int) spot;
                at = spine.get(from).lerp(spine.get(Math.min(from + 1, spine.size() - 1)), spot - from);
            }
            part.xo = part.xOld = part.getX();
            part.yo = part.yOld = part.getY();
            part.zo = part.zOld = part.getZ();
            part.setPos(at.x, at.y - part.getBbHeight() / 2, at.z);
        }
    }

    // The middle of the body, head first
    private java.util.List<Vec3> spine() {
        int state = state();
        java.util.List<Vec3> points = new java.util.ArrayList<>();
        if (state == CINEMA || state == TUNNEL || state == MARK || isInvisible() || gut != null) return points;
        if (WormAttacks.body(state)) {
            return marks().isEmpty() ? points : WormAttacks.spine(state, stateTime, position(), marks());
        }
        float[] dive = dive(state);
        if (dive != null) {
            if (stateTime >= dive[0]) {
                Vec3 from = from(), way = goal().subtract(from).multiply(1, 0, 1).normalize();
                WormPath path = path(from, goal(), dive[2]);
                float s = (path.length() + WormPath.BODY) * Math.min(1, (stateTime - dive[0]) / dive[1]);
                for (int i = 0; i <= 26; i++) {
                    float[] p = path.at(s - i * WormPath.BODY / 26);
                    if (p[1] > -4) points.add(from.add(way.scale(p[0])).add(0, p[1], 0));
                }
                return points;
            }
            if (buried()) return points;
        }
        // the resting arch: the same curve the renderer draws
        float y = state == REST ? 1.8F : 3.2F, z = state == REST ? 5 : 4;
        float sunk = state == EMERGE ? 14 * Math.max(0, 1 - stateTime / 45F)
                : state == RISE ? 14 * Math.max(0, 1 - stateTime / 13F) : 0;
        Vec3 ahead = Vec3.directionFromRotation(0, yBodyRot);
        for (int i = 0; i <= 26; i++) {
            float k = 1 - i / 26F, r = 1 - k;
            float pz = r * r * -5 + 2 * r * k * -4 + k * k * z;
            float py = r * r * -3 + 2 * r * k * 8 + k * k * y - sunk;
            if (py > -0.5F) points.add(position().add(ahead.scale((pz - 4) * 6.8)).add(0, py * 6.8, 0));
        }
        return points;
    }

    // The player ran out of time: the fight goes on with a quarter of its health
    void escapedGut() {
        setInvulnerable(false);
        setHealth(getMaxHealth() / 4);
        bar.setVisible(true);
        change(EMERGE);
    }

    void burnedToDeath(ServerPlayer player) {
        burned = true;
        setInvulnerable(false);
        setHealth(0);
        die(player == null ? damageSources().onFire() : damageSources().playerAttack(player));
        if (home != null) ground();
        remove(RemovalReason.KILLED); // the remains are already lying on the sand
    }

    // Despawned without dying (peaceful, or everyone left): the temple can call it again
    @Override
    public void remove(RemovalReason reason) {
        if (gut != null && reason.shouldDestroy() && level() instanceof ServerLevel here) gut.dropSword(this, here);
        if (fromTemple && reason.shouldDestroy() && !isDeadOrDying() && level() instanceof ServerLevel level) {
            Lair data = lair(level);
            data.spawned = false;
            data.setDirty();
        }
        super.remove(reason);
    }

    @Override
    protected void tickDeath() {
        if (!level().isClientSide() && home != null) ground();
        if (++deathTime >= 60 && !level().isClientSide() && !isRemoved()) remove(RemovalReason.KILLED);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (home != null) tag.putLong("home", home.asLong());
        tag.putBoolean("temple", fromTemple);
        tag.putInt("finale", finale);
        tag.putInt("frenzy", frenzy);
        tag.putInt("previewLeft", previewLeft);
        if (gut != null && level() instanceof ServerLevel level) tag.put("gut", gut.save(level));
        if (pile != null) tag.putLong("pile", pile.asLong());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("home")) home = BlockPos.of(tag.getLong("home"));
        fromTemple = tag.getBoolean("temple");
        finale = tag.getInt("finale");
        frenzy = tag.getInt("frenzy");
        previewLeft = tag.getInt("previewLeft");
        if (tag.contains("gut") && level() instanceof ServerLevel level) gut = WormGut.load(level, tag.getCompound("gut"));
        if (tag.contains("pile")) pile = BlockPos.of(tag.getLong("pile"));
        if (finale == 1) finale = 2; // saved mid scene: the pile is placed below
        if (finale == 3) eatEnd = 0;
    }

    static class Lair extends SavedData {
        boolean spawned, announced, chosen, built, forced; // forced: asked for by command before its day
        int step; // chunks of desert raised so far
        BlockPos marker, calm; // calm: no zombies round here any more

        static Lair load(CompoundTag tag, HolderLookup.Provider registries) {
            Lair data = new Lair();
            data.spawned = tag.getBoolean("spawned");
            data.announced = tag.getBoolean("announced");
            data.chosen = tag.getBoolean("chosen");
            data.built = tag.getBoolean("built");
            data.forced = tag.getBoolean("forced");
            data.step = tag.getInt("step");
            if (tag.contains("calm")) data.calm = BlockPos.of(tag.getLong("calm"));
            if (tag.contains("marker")) data.marker = BlockPos.of(tag.getLong("marker"));
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("spawned", spawned);
            tag.putBoolean("announced", announced);
            tag.putBoolean("chosen", chosen);
            tag.putBoolean("built", built);
            tag.putBoolean("forced", forced);
            tag.putInt("step", step);
            if (calm != null) tag.putLong("calm", calm.asLong());
            if (marker != null) tag.putLong("marker", marker.asLong());
            return tag;
        }
    }

    // Where its marker is, for the other boss to keep clear of
    static BlockPos site(ServerLevel level) {
        Lair data = lair(level);
        return data.chosen ? data.marker : null;
    }
}
