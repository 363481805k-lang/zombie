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
    static final int THROW = 32, AIM = 14, BURST = 30; // one sand throw: its length, when aimed, when it lands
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
    static final float CIRCLE = 10; // the launch circle is 20 blocks across
    private static final int DAY = 60;
    private static final double MARKER = 10; // the cutscene starts inside this circle
    private static final BlockPos OLD_ARENA = new BlockPos(0, 68, -300);

    private static final DeferredRegister<EntityType<?>> TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, ZombieEvolution.MODID);
    static final DeferredHolder<EntityType<?>, EntityType<Sandworm>> TYPE = TYPES.register("sandworm",
            () -> EntityType.Builder.<Sandworm>of(Sandworm::new, MobCategory.MONSTER).sized(6.0F, 11.0F)
                    .clientTrackingRange(10).build("sandworm"));

    private static final EntityDataAccessor<Integer> STATE =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<BlockPos> FROM =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<BlockPos> GOAL =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<Boolean> BURIED = // already under the sand when a dive begins
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<CompoundTag> MARKS =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.COMPOUND_TAG);

    int stateTime; // counted on both sides
    private BlockPos home;
    private boolean fromTemple;
    private int empty, lastMove, sporeWait, cloudTime;
    private int lurches, untilRest = 4; // dives since it last showed its head, and how many it makes first
    private Vec3 cloud = Vec3.ZERO;
    private final java.util.Set<java.util.UUID> struck = new java.util.HashSet<>();
    private final java.util.List<Vec3> marks = new java.util.ArrayList<>();
    private final ServerBossEvent bar = new ServerBossEvent(Component.literal("The Bloom Worm"),
            BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.NOTCHED_10);

    public Sandworm(EntityType<? extends Monster> type, Level level) {
        super(type, level);
        setNoGravity(true);
        xpReward = 500;
    }

    static void register(IEventBus modBus) {
        TYPES.register(modBus);
        modBus.addListener((EntityAttributeCreationEvent event) -> event.put(TYPE.get(), Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, 1024).add(Attributes.ARMOR, 14).add(Attributes.ARMOR_TOUGHNESS, 8)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1).add(Attributes.FOLLOW_RANGE, 64).build()));
        NeoForge.EVENT_BUS.addListener(Sandworm::watchMarker);
        NeoForge.EVENT_BUS.addListener(Sandworm::sweepZombies);
        NeoForge.EVENT_BUS.addListener(Sandworm::keepZombiesOut);
        NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> quietUntil = 0);
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("1").playToClient(
                Intro.TYPE, Intro.CODEC, (payload, context) -> SandwormIntro.start(payload)));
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

    private static boolean unwanted(Entity entity) {
        return entity instanceof net.minecraft.world.entity.monster.Zombie
                && !(entity instanceof net.minecraft.world.entity.monster.ZombifiedPiglin)
                && !ZombieBoss.isBoss(entity) && !entity.hasCustomName() // name tagged ones and the Titan stay
                && entity.position().distanceToSqr(quietAt) < QUIET * QUIET;
    }

    private static void killZombies(ServerLevel level) {
        var area = new net.minecraft.world.phys.AABB(quietAt, quietAt).inflate(QUIET);
        for (var zombie : level.getEntitiesOfClass(net.minecraft.world.entity.monster.Zombie.class, area,
                z -> z.isAlive() && unwanted(z))) {
            zombie.kill();
        }
    }

    // catches any that walk in or load while it plays
    private static void sweepZombies(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        if (level.getGameTime() < quietUntil && event.getServer().getTickCount() % 5 == 0) killZombies(level);
    }

    // and nothing new spawns
    private static void keepZombiesOut(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && !event.loadedFromDisk() && level.getGameTime() < quietUntil && unwanted(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    // Shows the marker and starts the entrance for whoever walks into it
    private static void watchMarker(ServerTickEvent.Post event) {
        var server = event.getServer();
        ServerLevel level = server.overworld();
        if (server.getTickCount() % 10 != 0 || level.getDifficulty() == Difficulty.PEACEFUL) return;
        Lair data = lair(level);
        if (data.spawned) return;
        if (data.marker == null) { // until someone places it: 300 blocks north of spawn
            data.marker = level.getSharedSpawnPos().offset(0, 0, -300);
            data.setDirty();
        }
        if (!data.grounded && level.hasChunkAt(data.marker)) {
            BlockPos top = level.getHeightmapPos(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, data.marker);
            if (level.getFluidState(top.below()).isEmpty()) {
                data.marker = top;
                data.grounded = true;
            } else {
                data.marker = data.marker.offset(48, 0, 0); // in the water: look further east
            }
            data.setDirty();
        }
        BlockPos c = data.marker;
        showMarker(level, c, data.grounded ? c.getY() : level.getSeaLevel());

        boolean ready = level.getDayTime() / 24000L >= DAY;
        if (ready && !data.announced) {
            data.announced = true;
            data.setDirty();
            server.getPlayerList().broadcastSystemMessage(Component.literal(
                    "A marker is glowing at X " + c.getX() + ", Z " + c.getZ()), false);
        }
        if (!data.grounded) return;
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
            killZombies(level);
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
        for (int y = net.minecraft.util.Mth.floor(at.y) + 12; y > at.y - 24; y--) {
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

    private static void commands(RegisterCommandsEvent event) {
        for (String name : new String[] {"bloomworm", "sandworm"}) {
            event.getDispatcher().register(Commands.literal(name).requires(source -> source.hasPermission(2))
                    .then(Commands.literal("summon").executes(c -> spawn(c.getSource().getLevel(),
                            BlockPos.containing(c.getSource().getPosition()).offset(12, 0, 0), false) != null ? 1 : 0))
                    .then(Commands.literal("locate").executes(c -> {
                        BlockPos at = lair(c.getSource().getLevel()).marker;
                        c.getSource().sendSuccess(() -> Component.literal(at == null ? "The marker is not placed yet"
                                : "Marker: X " + at.getX() + ", Y " + at.getY() + ", Z " + at.getZ()), false);
                        return 1;
                    }))
                    // puts the marker where you stand, and lets the entrance play again
                    .then(Commands.literal("marker").executes(c -> {
                        Lair data = lair(c.getSource().getLevel());
                        data.marker = BlockPos.containing(c.getSource().getPosition());
                        data.grounded = data.announced = true;
                        data.spawned = false;
                        data.setDirty();
                        c.getSource().sendSuccess(() -> Component.literal("Marker placed here"), true);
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
            case LUNGE -> new float[] {16, 40, 18, 7, 36};
            case LEAP -> new float[] {20, 46, 24, 9, 42};
            case LAUNCH -> new float[] {1, 52, 30, CIRCLE + 1, 50};
            case AMBUSH -> new float[] {70, 55, 32, CIRCLE + 1, 46};
            case CHARGE -> new float[] {20, 44, 6, 6, 34};
            default -> null;
        };
    }

    // Goes into the ground here and comes down head first on the target, whole body showing on the way
    private void startDive(int state, Vec3 target) {
        Vec3 here = flat(position());
        Vec3 way = flat(target).subtract(here).multiply(1, 0, 1);
        way = way.length() < 1 ? ahead() : way.normalize();
        Vec3 to = flat(clamp(state == CHARGE ? target.add(way.scale(16)) : target));
        double least = state == CHARGE ? 38 : 22; // short of this the body would not fit in the arc
        Vec3 start = to.distanceTo(here) < least ? flat(to.subtract(way.scale(least))) : here;
        if (state() == TUNNEL) { // under the sand it can come at you from any side
            double angle = random.nextDouble() * Math.PI * 2;
            Vec3 side = new Vec3(Math.cos(angle), 0, Math.sin(angle));
            start = flat(clamp(to.add(side.scale(least + random.nextInt(8)))));
            if (start.subtract(to).horizontalDistance() < least - 4) { // the edge of its ground cut that short
                start = flat(to.subtract(side.scale(least)));
            }
            setPos(start.x, start.y, start.z);
        }
        entityData.set(BURIED, state() == TUNNEL || state() == CINEMA);
        entityData.set(FROM, BlockPos.containing(start));
        entityData.set(GOAL, BlockPos.containing(to));
        change(state);
    }

    private Vec3 flat(Vec3 at) {
        return floor(level(), at);
    }

    private void tickDive(ServerLevel level, float[] spec, int t) {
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
            sand(level, position(), 25, 3);
            return;
        }
        WormPath path = path(a, b, spec[2]);
        float total = path.length() + WormPath.BODY;
        float s = total * Math.min(1, (t - warn) / spec[1]), last = total * Math.max(0, (t - 1 - warn) / spec[1]);
        Vec3 forward = way.multiply(1, 0, 1).normalize();
        if (t == warn) {
            sand(level, a, 300, 3);
            sound(SoundEvents.WARDEN_EMERGE, 5, 0.9F);
        }
        float[] head = path.at(s);
        Vec3 at = a.add(forward.scale(head[0])).add(0, head[1], 0);
        setPos(at.x, at.y, at.z);
        // the whole body is a weapon on the way past
        for (float back = 0; back <= WormPath.BODY; back += 2.5F) {
            float[] part = path.at(s - back);
            if (part[1] < Math.min(0, b.y - a.y) - 2) continue;
            Vec3 middle = a.add(forward.scale(part[0])).add(0, part[1], 0);
            for (ServerPlayer player : level.players()) {
                if (player.position().add(0, 1, 0).distanceToSqr(middle) < 14 && !struck.contains(player.getUUID())
                        && player.hurt(damageSources().mobAttack(this), damage * 0.7F)) {
                    struck.add(player.getUUID());
                    fling(player, forward.scale(1.4).add(0, 0.7, 0));
                }
            }
        }
        if (last < path.length() && s >= path.length()) slam(level, b, radius, damage, 1.3);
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
    }

    @Override
    public void tick() {
        super.tick();
        stateTime++;
        setDeltaMovement(Vec3.ZERO);
    }

    @Override
    protected void customServerAiStep() {
        ServerLevel level = (ServerLevel) level();
        if (home == null) home = blockPosition();
        bar.setProgress(getHealth() / getMaxHealth());

        ServerPlayer prey = null;
        double best = 80 * 80;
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
            if (fromTemple && state() != CINEMA && ++empty > 600) discard();
            if (state() != EMERGE && state() != CINEMA) return;
        } else {
            empty = 0;
        }

        boolean angry = getHealth() < getMaxHealth() / 2;
        if (sporeWait > 0) sporeWait--;
        tickCloud(level);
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
                Vec3 start = flat(goal.add(toward.normalize().scale(34)));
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
                if (t >= 10) change(BURROW);
            }
            case SPRAY -> {
                if (t < 10) face(prey);
                if (t == 10) sound(SoundEvents.ENDER_DRAGON_GROWL, 3, 0.6F);
                if (t >= 14 && t <= 34) {
                    Vec3 ahead = ahead();
                    for (int d = 5; d <= 26; d += 2) {
                        spores(level, position().add(ahead.scale(d)).add(0, 9 - d * 0.32, 0), 8, d * 0.12);
                    }
                    if (t % 5 == 0) {
                        for (ServerPlayer player : level.players()) {
                            Vec3 to = player.position().subtract(position()).multiply(1, 0, 1);
                            if (to.length() < 27 && to.normalize().dot(ahead) > 0.85 && hasLineOfSight(player)
                                    && player.hurt(damageSources().mobAttack(this), 9)) {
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
                if (t >= 18) {
                    lurches = 0;
                    change(TUNNEL);
                }
            }
            case TUNNEL -> { // unseen for a moment, then out again
                sand(level, position(), 12, 1.5);
                if (t % 5 == 1) sound(SoundEvents.SAND_BREAK, 3, 0.5F);
                if (t < (angry ? 7 : 14)) return;
                if (lurches >= untilRest) {
                    lurches = 0;
                    untilRest = 3 + random.nextInt(3);
                    ground();
                    look(prey.position());
                    change(RISE);
                } else {
                    lurch(prey);
                }
            }
            case RISE -> { // the whole head comes up
                if (t == 1) sound(SoundEvents.WARDEN_EMERGE, 4, 0.7F);
                sand(level, position(), 25, 3);
                if (t >= 22) {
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
                    entityData.set(FROM, BlockPos.containing(goal.add(back.normalize().scale(28))));
                    entityData.set(GOAL, BlockPos.containing(goal));
                    sound(SoundEvents.WARDEN_SONIC_CHARGE, 4, 0.6F);
                }
                if (t % 3 == 1) {
                    ring(level, goal(), CIRCLE, 80);
                    ring(level, goal(), CIRCLE * t / 32, 40);
                }
                sand(level, from(), 12, 1.2);
                if (t >= (angry ? 26 : 32)) {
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
                    sand(level, position().add(Math.sin(world) * 14, 0, Math.cos(world) * 14), 40, 1.2);
                    for (ServerPlayer player : level.players()) {
                        Vec3 to = player.position().subtract(position());
                        float angle = (float) Math.toDegrees(Math.atan2(to.x, to.z)) + getYRot();
                        if (Math.hypot(to.x, to.z) < 19 && to.y < 1.0 && to.y > -3
                                && Math.abs(net.minecraft.util.Mth.wrapDegrees(angle - sweep)) < 14
                                && !struck.contains(player.getUUID())
                                && player.hurt(damageSources().mobAttack(this), 28)) {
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
                        if (player.distanceToSqr(this) < 1600 && !player.isSpectator() && !player.isCreative()) {
                            marks.add(player.position());
                        }
                    }
                    mark(marks);
                    sound(SoundEvents.ROOTS_BREAK, 4, 0.5F);
                }
                for (Vec3 mark : marks) {
                    if (t < 20 && t % 3 == 0) ring(level, mark, 2.5, 20);
                    if (t >= 20 && t < 30) vines(level, mark.add(0, (t - 20) * 0.25, 0), 30, 0.8);
                }
                if (t == 20) {
                    for (ServerPlayer player : level.players()) {
                        if (marks.stream().anyMatch(m -> m.distanceToSqr(player.position()) < 10)
                                && player.hurt(damageSources().mobAttack(this), 18)) {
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
                    if (t % 4 == 1) ring(level, mark, 3, 24);
                }
                if (t == 30) {
                    for (Vec3 mark : marks) {
                        spores(level, mark.add(0, 1, 0), 60, 1.5);
                        level.sendParticles(ParticleTypes.EXPLOSION, mark.x, mark.y + 0.5, mark.z, 1, 0, 0, 0, 0);
                    }
                    for (ServerPlayer player : level.players()) {
                        if (marks.stream().anyMatch(m -> m.distanceToSqr(player.position()) < 16)
                                && player.hurt(damageSources().mobAttack(this), 22)) {
                            player.addEffect(new MobEffectInstance(MobEffects.POISON, 80));
                        }
                    }
                    sound(SoundEvents.GENERIC_EXPLODE.value(), 3, 1.3F);
                }
                if (t >= 40) change(IDLE);
            }
            default -> { }
        }
    }

    // One of the dives, never the same twice running
    private void lurch(ServerPlayer prey) {
        int[] dives = {LUNGE, LEAP, CHARGE, MARK};
        int move;
        do {
            move = dives[random.nextInt(dives.length)];
        } while (move == lastMove);
        lastMove = move;
        lurches++;
        if (move == MARK) {
            entityData.set(BURIED, true);
            change(MARK);
        } else {
            startDive(move, prey.position());
        }
    }

    // Head up and catching its breath: the time to hit it, while it flings sand that throws you skyward
    private void rest(ServerLevel level, ServerPlayer prey, int t, boolean angry) {
        face(prey);
        int cycle = t % THROW;
        if (cycle == AIM) {
            java.util.List<Vec3> at = new java.util.ArrayList<>();
            for (ServerPlayer player : level.players()) {
                if (player.isAlive() && !player.isSpectator() && !player.isCreative()
                        && player.distanceToSqr(this) < 40 * 40) {
                    at.add(flat(player.position()));
                }
            }
            for (int i = 0; i < 5; i++) { // and wildly all around
                double angle = random.nextDouble() * Math.PI * 2, far = 7 + random.nextDouble() * 14;
                at.add(flat(position().add(Math.cos(angle) * far, 0, Math.sin(angle) * far)));
            }
            mark(at);
            sound(SoundEvents.RAVAGER_ATTACK, 4, 0.5F);
        }
        if (cycle > AIM && cycle < BURST && cycle % 3 == 0) {
            for (Vec3 mark : marks()) ring(level, mark, 3, 20);
        }
        if (cycle == BURST && t > AIM) {
            java.util.List<Vec3> at = marks();
            for (Vec3 mark : at) {
                for (int y = 0; y < 7; y += 2) sand(level, mark.add(0, y, 0), 40, 1);
            }
            sound(SoundEvents.GENERIC_EXPLODE.value(), 3, 0.8F);
            for (ServerPlayer player : level.players()) {
                if (!player.isCreative() && !player.isSpectator()
                        && at.stream().anyMatch(m -> m.distanceToSqr(player.position()) < 12)
                        && player.hurt(damageSources().mobAttack(this), 10)) {
                    fling(player, new Vec3(0, 1.35, 0));
                }
            }
        }
        if (t >= (angry ? 3 : 4) * THROW + 4) { // one last attack from up here, then under again
            int[] options = distanceTo(prey) < 19 ? new int[] {TAIL, SNARE, SPRAY} : new int[] {SPRAY, MORTAR, SNARE};
            change(getHealth() < getMaxHealth() * 0.4F && sporeWait <= 0 ? SPORES
                    : options[random.nextInt(options.length)]);
        }
    }

    static float tailAngle(float t) {
        return 180 + 18 * net.minecraft.util.Mth.clamp(t - 12, 0, 20);
    }

    // Keeps it inside the temple, on the ground
    private Vec3 clamp(Vec3 at) {
        Vec3 mid = Vec3.atBottomCenterOf(home);
        Vec3 off = at.subtract(mid).multiply(1, 0, 1);
        if (off.length() > 50) off = off.normalize().scale(50);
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
        for (ServerPlayer player : level.players()) {
            Vec3 to = player.position().subtract(at);
            if (Math.hypot(to.x, to.z) < radius && Math.abs(to.y) < 6
                    && player.hurt(damageSources().mobAttack(this), damage)) {
                fling(player, to.multiply(1, 0, 1).normalize().scale(0.8).add(0, lift, 0));
            }
        }
    }

    private void fling(ServerPlayer player, Vec3 push) {
        player.setDeltaMovement(push);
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

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return super.isInvulnerableTo(source);
        return (entityData.get(BURIED) && dive(state()) != null && stateTime < dive(state())[0])
                || state() == TUNNEL || state() == MARK || state() == EMERGE || state() == CINEMA || source.is(DamageTypes.IN_WALL)
                || source.is(DamageTypes.FALL) || source.is(DamageTypes.DROWN) || super.isInvulnerableTo(source);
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
        super.die(source);
        bar.setProgress(0);
        if (fromTemple && level() instanceof ServerLevel level) {
            lair(level).setDirty(); // spawned stays true: it does not come back
            level.getServer().getPlayerList().broadcastSystemMessage(
                    Component.literal("The Bloom Worm has been slain!"), false);
        }
    }

    // Despawned without dying (peaceful, or everyone left): the temple can call it again
    @Override
    public void remove(RemovalReason reason) {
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
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean byPlayer) {
        super.dropCustomDeathLoot(level, source, byPlayer);
        spawnAtLocation(new ItemStack(Items.DIAMOND, 12));
        spawnAtLocation(new ItemStack(Items.NETHERITE_SCRAP, 4));
        spawnAtLocation(new ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 1));
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (home != null) tag.putLong("home", home.asLong());
        tag.putBoolean("temple", fromTemple);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("home")) home = BlockPos.of(tag.getLong("home"));
        fromTemple = tag.getBoolean("temple");
    }

    static class Lair extends SavedData {
        boolean spawned, grounded, announced; // grounded: the marker's height is known
        BlockPos marker;

        static Lair load(CompoundTag tag, HolderLookup.Provider registries) {
            Lair data = new Lair();
            data.spawned = tag.getBoolean("spawned");
            data.grounded = tag.getBoolean("grounded");
            data.announced = tag.getBoolean("announced");
            if (tag.contains("marker")) data.marker = BlockPos.of(tag.getLong("marker"));
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("spawned", spawned);
            tag.putBoolean("grounded", grounded);
            tag.putBoolean("announced", announced);
            if (marker != null) tag.putLong("marker", marker.asLong());
            return tag;
        }
    }
}
