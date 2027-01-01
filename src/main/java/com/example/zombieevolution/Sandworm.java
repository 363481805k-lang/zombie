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

// The day 60 boss. It only ever comes out of the pit in the desert temple
public class Sandworm extends Monster {
    static final int EMERGE = 0, IDLE = 1, LUNGE = 2, SPRAY = 3, BURROW = 4, TUNNEL = 5, ERUPT = 6;
    static final int MARK = 7, LAUNCH = 8, LEAP = 9, TAIL = 10, CHARGE = 11, SPORES = 12, SNARE = 13, MORTAR = 14;
    static final int CINEMA = 15, AMBUSH = 16;
    static final int SCENE_END = 275, DODGE = 100; // the entrance, then 5 seconds to get clear
    float show = -1; // client only: how far the cutscene's worm has travelled
    private java.util.UUID victim;
    private static final java.util.Map<java.util.UUID, Long> safe = new java.util.HashMap<>();

    public record Intro(BlockPos temple, double x, double y, double z) implements CustomPacketPayload {
        static final Type<Intro> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "sandworm_intro"));
        static final StreamCodec<RegistryFriendlyByteBuf, Intro> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, Intro::temple, ByteBufCodecs.DOUBLE, Intro::x,
                ByteBufCodecs.DOUBLE, Intro::y, ByteBufCodecs.DOUBLE, Intro::z, Intro::new);

        @Override
        public Type<Intro> type() {
            return TYPE;
        }
    }
    static final float CIRCLE = 10; // the launch circle is 20 blocks across
    private static final int DAY = 60;

    private static final DeferredRegister<EntityType<?>> TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, ZombieEvolution.MODID);
    static final DeferredHolder<EntityType<?>, EntityType<Sandworm>> TYPE = TYPES.register("sandworm",
            () -> EntityType.Builder.<Sandworm>of(Sandworm::new, MobCategory.MONSTER).sized(4.0F, 7.0F)
                    .clientTrackingRange(10).build("sandworm"));

    private static final EntityDataAccessor<Integer> STATE =
            SynchedEntityData.defineId(Sandworm.class, EntityDataSerializers.INT);

    int stateTime; // counted on both sides
    private BlockPos home;
    private boolean fromTemple;
    private int empty, lastMove, sporeWait, cloudTime;
    private Vec3 from = Vec3.ZERO, goal = Vec3.ZERO, cloud = Vec3.ZERO;
    private final java.util.Set<java.util.UUID> struck = new java.util.HashSet<>();
    private final java.util.List<Vec3> marks = new java.util.ArrayList<>();
    private final ServerBossEvent bar = new ServerBossEvent(Component.literal("The Overgrown Worm"),
            BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.NOTCHED_10);

    public Sandworm(EntityType<? extends Monster> type, Level level) {
        super(type, level);
        setNoGravity(true);
        xpReward = 500;
    }

    static void register(IEventBus modBus) {
        TYPES.register(modBus);
        modBus.addListener((EntityAttributeCreationEvent event) -> event.put(TYPE.get(), Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, 800).add(Attributes.ARMOR, 8)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1).add(Attributes.FOLLOW_RANGE, 64).build()));
        NeoForge.EVENT_BUS.addListener(Sandworm::watchTemple);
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

    private static void watchTemple(ServerTickEvent.Post event) {
        var server = event.getServer();
        ServerLevel level = server.overworld();
        if (server.getTickCount() % 20 != 0 || level.getDifficulty() == Difficulty.PEACEFUL
                || level.getDayTime() / 24000L < DAY || !ZombieLands.nearLandmark(ZombieLands.TEMPLE)) return;
        Lair data = lair(level);
        if (data.spawned) return;
        BlockPos c = ZombieLands.TEMPLE;
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || player.isCreative() || !player.isAlive() || Math.hypot(player.getX() - c.getX(), player.getZ() - c.getZ()) > 45
                    || Math.abs(player.getY() - c.getY()) > 8) continue;
            Sandworm worm = spawn(level, c, true) ;
            if (worm != null) {
                worm.victim = player.getUUID();
                worm.change(CINEMA);
                for (ServerPlayer viewer : level.players()) {
                    if (viewer.isSpectator() || viewer.distanceToSqr(player) > 48 * 48) continue;
                    viewer.stopRiding();
                    safe.put(viewer.getUUID(), level.getGameTime() + SCENE_END);
                    PacketDistributor.sendToPlayer(viewer, new Intro(c, viewer.getX(), viewer.getY(), viewer.getZ()));
                }
                data.spawned = true;
                data.setDirty();
                server.getPlayerList().broadcastSystemMessage(
                        Component.literal("The sand beneath the temple is moving..."), false);
            }
            return;
        }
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
        event.getDispatcher().register(Commands.literal("sandworm").requires(source -> source.hasPermission(2))
                .then(Commands.literal("summon").executes(c -> spawn(c.getSource().getLevel(),
                        BlockPos.containing(c.getSource().getPosition()).offset(8, 0, 0), false) != null ? 1 : 0))
                .then(Commands.literal("locate").executes(c -> {
                    c.getSource().sendSuccess(() -> Component.literal("Desert temple: X 0, Y 68, Z -300 "
                            + "(only in worlds created with this version)"), false);
                    return 1;
                })));
    }

    // ---- fighting ----

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(STATE, EMERGE);
    }

    int state() {
        return entityData.get(STATE);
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
        switch (state()) {
            case CINEMA -> { // out of sight while the entrance plays
                if (t < SCENE_END) return;
                ServerPlayer target = victim == null ? null : level.getServer().getPlayerList().getPlayer(victim);
                if (target == null) target = prey;
                if (target == null) {
                    discard();
                    return;
                }
                goal = target.position();
                Vec3 toward = Vec3.atBottomCenterOf(home).subtract(goal).multiply(1, 0, 1);
                if (toward.length() < 1) toward = new Vec3(0, 0, -1);
                from = goal.add(toward.normalize().scale(20));
                setPos(from.x, from.y, from.z);
                look(goal);
                change(AMBUSH);
            }
            case AMBUSH -> { // hangs in the air long enough to get out of the ring
                fly(t / (double) DODGE, 7);
                if (t % 4 == 1) {
                    ring(level, goal, CIRCLE, 80);
                    ring(level, goal, CIRCLE * t / DODGE, 40);
                }
                if (t % 20 == 1) sound(SoundEvents.WARDEN_HEARTBEAT, 4, 0.6F + t * 0.006F);
                if (t >= DODGE) {
                    slam(level, goal, CIRCLE, 34, 1.2);
                    change(IDLE);
                }
            }
            case EMERGE -> {
                if (t == 1) ground();
                sand(level, position(), 20, 2.5);
                if (t == 1) sound(SoundEvents.WARDEN_EMERGE, 3, 0.6F);
                if (t >= 50) change(IDLE);
            }
            case IDLE -> {
                face(prey);
                if (t >= (angry ? 16 : 28)) choose(level, prey);
            }
            case LUNGE -> {
                if (t < 14) face(prey); // it commits here, so step aside
                if (t == 1) sound(SoundEvents.RAVAGER_ROAR, 3, 0.5F);
                if (t == 22) {
                    strike(level, 12, 2.8, 26);
                    sound(SoundEvents.GENERIC_EXPLODE.value(), 2, 0.6F);
                }
                if (t >= 38) change(IDLE);
            }
            case SPRAY -> {
                if (t < 10) face(prey);
                if (t == 10) sound(SoundEvents.ENDER_DRAGON_GROWL, 3, 0.6F);
                if (t >= 14 && t <= 34) {
                    Vec3 ahead = ahead();
                    for (int d = 3; d <= 16; d += 2) {
                        sand(level, position().add(ahead.scale(d)).add(0, 4 - d * 0.22, 0), 4, d * 0.12);
                    }
                    if (t % 5 == 0) {
                        for (ServerPlayer player : level.players()) {
                            Vec3 to = player.position().subtract(position()).multiply(1, 0, 1);
                            if (to.length() < 17 && to.normalize().dot(ahead) > 0.85 && hasLineOfSight(player)
                                    && player.hurt(damageSources().mobAttack(this), 5)) {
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
                if (t >= 22) change(random.nextInt(5) < 3 ? MARK : TUNNEL);
            }
            case TUNNEL -> {
                if (t < 36) { // chases underground, then stops: that is the warning
                    Vec3 to = prey.position().subtract(position()).multiply(1, 0, 1);
                    Vec3 next = position().add(to.length() > 0.7 ? to.normalize().scale(0.7) : to);
                    Vec3 mid = Vec3.atBottomCenterOf(home);
                    Vec3 off = next.subtract(mid).multiply(1, 0, 1);
                    if (off.length() > 50) next = mid.add(off.normalize().scale(50));
                    setPos(next.x, home.getY(), next.z);
                }
                sand(level, position(), t < 36 ? 10 : 35, t < 36 ? 0.8 : 2.2);
                if (t % 8 == 0) sound(SoundEvents.SAND_BREAK, 3, 0.5F);
                if (t >= (angry ? 48 : 58)) change(ERUPT);
            }
            case MARK -> { // the circle is fixed here: run out of it
                if (t == 1) {
                    goal = clamp(prey.position());
                    Vec3 back = position().subtract(goal).multiply(1, 0, 1);
                    if (back.length() < 1) back = new Vec3(1, 0, 0);
                    from = clamp(goal.add(back.normalize().scale(CIRCLE)));
                    sound(SoundEvents.WARDEN_SONIC_CHARGE, 4, 0.6F);
                }
                if (t % 3 == 1) {
                    ring(level, goal, CIRCLE, 80);
                    ring(level, goal, CIRCLE * t / 32, 40);
                }
                sand(level, from, 12, 1.2);
                if (t >= (angry ? 26 : 32)) {
                    setPos(from.x, from.y, from.z);
                    look(goal);
                    sand(level, from, 200, 2.5);
                    sound(SoundEvents.WARDEN_EMERGE, 4, 1.4F);
                    change(LAUNCH);
                }
            }
            case LAUNCH -> {
                fly(t / 12.0, 9);
                if (t % 3 == 0) ring(level, goal, CIRCLE, 60);
                if (t == 12) {
                    slam(level, goal, CIRCLE, 34, 1.2);
                    change(IDLE);
                }
            }
            case LEAP -> {
                if (t == 1) sound(SoundEvents.RAVAGER_ROAR, 3, 0.8F);
                if (t <= 8) { // coils first
                    face(prey);
                    from = position();
                    goal = clamp(prey.position());
                } else if (t <= 24) {
                    fly((t - 8) / 16.0, 8);
                    if (t % 3 == 0) ring(level, goal, 5, 40);
                }
                if (t == 24) slam(level, goal, 5, 28, 0.8);
                if (t >= 34) change(IDLE);
            }
            case CHARGE -> {
                if (t < 14) {
                    face(prey);
                    sand(level, position(), 20, 2);
                    for (int d = 3; d < 24; d += 2) ring(level, position().add(ahead().scale(d)), 0.3, 2);
                }
                if (t == 1) sound(SoundEvents.RAVAGER_ROAR, 4, 0.6F);
                if (t == 14) struck.clear();
                if (t >= 18 && t < 34) {
                    Vec3 next = clamp(position().add(ahead().scale(1.6)));
                    setPos(next.x, next.y, next.z);
                    sand(level, next, 40, 2);
                    for (ServerPlayer player : level.players()) {
                        if (player.distanceToSqr(next.add(ahead().scale(4))) < 16 && !struck.contains(player.getUUID())
                                && player.hurt(damageSources().mobAttack(this), 24)) {
                            struck.add(player.getUUID());
                            fling(player, ahead().scale(1.8).add(0, 0.6, 0));
                        }
                    }
                }
                if (t >= 42) change(IDLE);
            }
            case TAIL -> { // jump over it
                if (t < 10) face(prey);
                if (t == 1) struck.clear();
                sand(level, position(), 6, 3);
                if (t >= 12 && t <= 32) {
                    if (t % 5 == 2) sound(SoundEvents.PLAYER_ATTACK_SWEEP, 4, 0.5F);
                    float sweep = tailAngle(t);
                    double world = Math.toRadians(sweep - getYRot());
                    sand(level, position().add(Math.sin(world) * 8, 0, Math.cos(world) * 8), 20, 0.6);
                    for (ServerPlayer player : level.players()) {
                        Vec3 to = player.position().subtract(position());
                        float angle = (float) Math.toDegrees(Math.atan2(to.x, to.z)) + getYRot();
                        if (Math.hypot(to.x, to.z) < 11 && to.y < 1.0 && to.y > -3
                                && Math.abs(net.minecraft.util.Mth.wrapDegrees(angle - sweep)) < 14
                                && !struck.contains(player.getUUID())
                                && player.hurt(damageSources().mobAttack(this), 16)) {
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
                    cloudTime = 160;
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
                        if (player.distanceToSqr(this) < 900) marks.add(player.position());
                    }
                    sound(SoundEvents.ROOTS_BREAK, 4, 0.5F);
                }
                for (Vec3 mark : marks) {
                    if (t < 20 && t % 3 == 0) ring(level, mark, 2.5, 20);
                    if (t >= 20 && t < 30) vines(level, mark.add(0, (t - 20) * 0.25, 0), 30, 0.8);
                }
                if (t == 20) {
                    for (ServerPlayer player : level.players()) {
                        if (marks.stream().anyMatch(m -> m.distanceToSqr(player.position()) < 6.25)
                                && player.hurt(damageSources().mobAttack(this), 10)) {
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
                    marks.add(clamp(prey.position()));
                    for (int i = 0; i < 5; i++) {
                        marks.add(clamp(prey.position().add(random.nextInt(15) - 7, 0, random.nextInt(15) - 7)));
                    }
                    sound(SoundEvents.LLAMA_SPIT, 4, 0.4F);
                }
                for (Vec3 mark : marks) {
                    if (t % 4 == 1) ring(level, mark, 3, 24);
                    if (t <= 30) {
                        double p = t / 30.0;
                        Vec3 pod = position().add(0, 7, 0).lerp(mark, p).add(0, Math.sin(p * Math.PI) * 9, 0);
                        spores(level, pod, 6, 0.2);
                    }
                }
                if (t == 30) {
                    for (Vec3 mark : marks) {
                        spores(level, mark.add(0, 1, 0), 60, 1.5);
                        level.sendParticles(ParticleTypes.EXPLOSION, mark.x, mark.y + 0.5, mark.z, 1, 0, 0, 0, 0);
                    }
                    for (ServerPlayer player : level.players()) {
                        if (marks.stream().anyMatch(m -> m.distanceToSqr(player.position()) < 9)
                                && player.hurt(damageSources().mobAttack(this), 12)) {
                            player.addEffect(new MobEffectInstance(MobEffects.POISON, 80));
                        }
                    }
                    sound(SoundEvents.GENERIC_EXPLODE.value(), 3, 1.3F);
                }
                if (t >= 40) change(IDLE);
            }
            default -> { // ERUPT
                if (t == 4) slam(level, position(), 5, 26, 1.1);
                if (t >= 26) change(IDLE);
            }
        }
    }

    // Picks something that suits the distance, never the same twice running
    private void choose(ServerLevel level, ServerPlayer prey) {
        int move;
        if (getHealth() < getMaxHealth() * 0.4F && sporeWait <= 0) {
            move = SPORES;
        } else {
            double d = distanceTo(prey);
            int[] options = d < 8 ? new int[] {TAIL, TAIL, LUNGE, SNARE, BURROW}
                    : d < 16 ? new int[] {LUNGE, CHARGE, LEAP, SPRAY, MORTAR, SNARE, BURROW}
                    : new int[] {CHARGE, LEAP, MORTAR, BURROW, BURROW};
            do {
                move = options[random.nextInt(options.length)];
            } while (move == lastMove);
        }
        lastMove = move;
        change(move);
    }

    static float tailAngle(float t) {
        return 180 + 18 * net.minecraft.util.Mth.clamp(t - 12, 0, 20);
    }

    // Keeps it inside the temple, on the ground
    private Vec3 clamp(Vec3 at) {
        Vec3 mid = Vec3.atBottomCenterOf(home);
        Vec3 off = at.subtract(mid).multiply(1, 0, 1);
        if (off.length() > 50) off = off.normalize().scale(50);
        return mid.add(off);
    }

    private void ground() {
        setPos(getX(), home.getY(), getZ());
    }

    private void fly(double p, double height) {
        Vec3 at = from.lerp(goal, Math.min(p, 1));
        setPos(at.x, at.y + Math.sin(Math.min(p, 1) * Math.PI) * height, at.z);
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

    private void strike(ServerLevel level, double reach, double width, float damage) {
        Vec3 ahead = ahead();
        for (ServerPlayer player : level.players()) {
            Vec3 to = player.position().subtract(position());
            double along = to.x * ahead.x + to.z * ahead.z;
            double side = Math.abs(to.x * ahead.z - to.z * ahead.x);
            if (along > 0 && along < reach && side < width && Math.abs(to.y) < 5
                    && player.hurt(damageSources().mobAttack(this), damage)) {
                player.knockback(1.6, -ahead.x, -ahead.z);
                player.hurtMarked = true;
            }
        }
        sand(level, position().add(ahead.scale(9)), 80, 2);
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
        return state() == TUNNEL || state() == MARK || state() == EMERGE || state() == CINEMA || source.is(DamageTypes.IN_WALL)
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
                    Component.literal("The Overgrown Worm has been slain!"), false);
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
        boolean spawned;

        static Lair load(CompoundTag tag, HolderLookup.Provider registries) {
            Lair data = new Lair();
            data.spawned = tag.getBoolean("spawned");
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("spawned", spawned);
            return tag;
        }
    }
}
