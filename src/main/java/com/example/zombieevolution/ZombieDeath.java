package com.example.zombieevolution;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

// Server side of the death scene: his own tendrils turn on him and drag him under (20 ticks = 1 second)
class ZombieDeath {
    static final int DRAG = 140, UNDER = 240, END = 270;
    static final double DEPTH = 9;
    static final int HAUL = 30; // ticks spent being dragged to the middle of the arena
    private static final int[] HITS = {45, 65, 85, 108};
    static final String DYING = "bloomDying";

    public record Start(int boss, double x, double floor, double z) implements CustomPacketPayload {
        static final Type<Start> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "death_scene"));
        static final StreamCodec<RegistryFriendlyByteBuf, Start> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Start::boss, ByteBufCodecs.DOUBLE, Start::x,
                ByteBufCodecs.DOUBLE, Start::floor, ByteBufCodecs.DOUBLE, Start::z, Start::new);

        @Override
        public Type<Start> type() {
            return TYPE;
        }
    }

    static void register(IEventBus modBus) {
        modBus.addListener((RegisterPayloadHandlersEvent event) -> event.registrar("1").playToClient(
                Start.TYPE, Start.CODEC, (payload, context) -> ZombieDeathClient.start(payload)));
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, ZombieDeath::onDeath);
        NeoForge.EVENT_BUS.addListener(ZombieDeath::tick);
        NeoForge.EVENT_BUS.addListener(ZombieDeath::protect);
    }

    private static boolean dying(net.minecraft.world.entity.Entity entity) {
        return entity.getPersistentData().contains(DYING);
    }

    // Instead of dying, he starts the scene
    private static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Zombie boss) || !ZombieBoss.isBoss(boss) || dying(boss)
                || !(boss.level() instanceof ServerLevel level)
                || event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return; // /kill is instant
        event.setCanceled(true);
        BlockPos arena = level == level.getServer().overworld() ? ZombieBoss.arenaCenter(level) : null;
        boolean inArena = arena != null && !boss.getPersistentData().getBoolean(CutscenePreview.TAG)
                && arena.getCenter().distanceTo(boss.position()) < 64;
        double floor = inArena ? arena.getY() : boss.getY();
        double x = inArena ? arena.getX() + 0.5 : boss.getX(), z = inArena ? arena.getZ() + 0.5 : boss.getZ();
        boss.getPersistentData().putDouble("bloomFromX", boss.getX());
        boss.getPersistentData().putDouble("bloomFromZ", boss.getZ());
        boss.getPersistentData().putDouble("bloomToX", x);
        boss.getPersistentData().putDouble("bloomToZ", z);
        boss.setHealth(1);
        boss.clearFire();
        boss.setNoAi(true);
        boss.setInvulnerable(true);
        boss.setDeltaMovement(Vec3.ZERO);
        boss.teleportTo(boss.getX(), floor, boss.getZ());
        boss.getPersistentData().putInt(DYING, 0);
        boss.getPersistentData().putDouble("bloomDeathFloor", floor);
        ZombieBossAttacks.stop(level, boss);
        ZombieBossHearts.remove(level, boss);
        for (ServerPlayer player : level.players()) {
            if (player.distanceTo(boss) < 64) {
                PacketDistributor.sendToPlayer(player, new Start(boss.getId(), x, floor, z));
            }
        }
        sound(level, boss.position(), SoundEvents.WARDEN_DEATH, 4.0F, 0.6F);
    }

    private static void tick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie boss) || !(boss.level() instanceof ServerLevel level)
                || !ZombieBoss.isBoss(boss) || !dying(boss)) return;
        int time = boss.getPersistentData().getInt(DYING) + 1;
        boss.getPersistentData().putInt(DYING, time);
        double floor = boss.getPersistentData().getDouble("bloomDeathFloor");
        Vec3 ground = new Vec3(boss.getX(), floor, boss.getZ());
        var dirt = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.ROOTED_DIRT.defaultBlockState());

        if (time <= HAUL) { // roots wrench him over to the middle
            var data = boss.getPersistentData();
            double t = time / (double) HAUL, smooth = t * t * (3 - 2 * t);
            boss.setPos(Mth.lerp(smooth, data.getDouble("bloomFromX"), data.getDouble("bloomToX")),
                    floor + Math.sin(t * Math.PI) * 2.5,
                    Mth.lerp(smooth, data.getDouble("bloomFromZ"), data.getDouble("bloomToZ")));
            level.sendParticles(dirt, boss.getX(), floor + 0.2, boss.getZ(), 12, 0.8, 0.2, 0.8, 0.2);
        }

        for (int hit : HITS) {
            if (time != hit) continue;
            sound(level, ground, SoundEvents.RAVAGER_HURT, 4.0F, 0.5F);
            sound(level, ground, SoundEvents.PLAYER_ATTACK_CRIT, 4.0F, 0.5F);
            level.sendParticles(ParticleTypes.CRIT, ground.x, floor + 3.5, ground.z, 80, 1, 1.5, 1, 0.5);
            level.sendParticles(ParticleTypes.CHERRY_LEAVES, ground.x, floor + 4, ground.z, 60, 1.5, 1.5, 1.5, 0.1);
        }
        if (time == DRAG) sound(level, ground, SoundEvents.RAVAGER_ROAR, 4.0F, 0.5F);
        if (time > DRAG) {
            double t = Math.min(1, (time - DRAG) / (double) (UNDER - DRAG));
            // yanked down in three pulls, fighting each one
            double pulled = (Math.floor(t * 3) + Math.min(1, (t * 3 % 1) * 2)) / 3;
            boss.setPos(ground.x, floor - DEPTH * (t >= 1 ? 1 : pulled), ground.z);
            if (time % 3 == 0) level.sendParticles(dirt, ground.x, floor + 0.2, ground.z, 40, 1.8, 0.3, 1.8, 0.3);
            if (time % 12 == 0) sound(level, ground, SoundEvents.WARDEN_DIG, 4.0F, 0.6F);
        }
        if (time == UNDER) { // the ground slams shut
            sound(level, ground, SoundEvents.GENERIC_EXPLODE.value(), 4.0F, 0.5F);
            level.sendParticles(dirt, ground.x, floor + 0.3, ground.z, 400, 3, 0.5, 3, 0.6);
            level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, ground.x, floor + 1, ground.z, 2, 1, 0, 1, 0);
        }
        // Also covers a game closed mid-scene: the count carries on from where it was
        if (time >= END && boss.getPersistentData().getBoolean(CutscenePreview.TAG)) {
            boss.discard(); // no reward, no healing the land
        } else if (time >= END) {
            ExperienceOrb.award(level, ground.add(0, 1, 0), 500);
            for (ServerPlayer player : level.players()) {
                player.displayClientMessage(Component.literal(
                        "The OverGrowth has been dragged under. The land begins to heal..."), false);
            }
            if (level == level.getServer().overworld()) ZombiePetalSpread.restore(level);
            boss.discard();
        }
    }

    // Nobody gets hurt while watching
    private static void protect(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !player.level().getEntitiesOfClass(Zombie.class,
                player.getBoundingBox().inflate(48), z -> ZombieBoss.isBoss(z) && dying(z)).isEmpty()) {
            event.setCanceled(true);
        }
    }

    private static void sound(ServerLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.HOSTILE, volume, pitch);
    }
}
