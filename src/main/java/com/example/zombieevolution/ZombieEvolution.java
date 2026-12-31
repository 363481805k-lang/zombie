package com.example.zombieevolution;

import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.entity.EntityType;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.MobSpawnType;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.LeapAtTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

@Mod(ZombieEvolution.MODID)
public class ZombieEvolution {
    public static final String MODID = "zombieevolution";

    // Which stage each loaded zombie has already received
    private final Map<Zombie, Integer> applied = new WeakHashMap<>();

    public ZombieEvolution(net.neoforged.bus.api.IEventBus modBus) {
        ZombieBlocks.register(modBus);
        ZombieCutscene.register(modBus);
        ZombieBossAttacks.register(modBus);
        NeoForge.EVENT_BUS.addListener(this::onEntityTick);
        NeoForge.EVENT_BUS.addListener(this::onClimb);
        new ZombieBoss();
        new ZombieStages();
        new ZombiePetalSpread(modBus);
        ZombieDeath.register(modBus);
        NeoForge.EVENT_BUS.addListener(this::onSplit);
        NeoForge.EVENT_BUS.addListener(this::onSunburn);
        NeoForge.EVENT_BUS.addListener(this::onHordeTick);
        NeoForge.EVENT_BUS.addListener(this::onGroan);
        NeoForge.EVENT_BUS.addListener(this::onHurtSound);
        NeoForge.EVENT_BUS.addListener(this::onDeathSound);
        NeoForge.EVENT_BUS.addListener(this::onSpawn);
        NeoForge.EVENT_BUS.addListener(this::onHit);
        NeoForge.EVENT_BUS.addListener(this::onDeath);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
    }

    private void onEntityTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie)) return;
        if (zombie instanceof ZombifiedPiglin || ZombieBoss.isBoss(zombie)) return;
        if (!(zombie.level() instanceof ServerLevel level)) return;
        if (zombie.tickCount % 100 != 1) return; // on spawn/load, then every 5 seconds

        assignVariant(zombie);

        int stage = ZombieStages.stage(level.getServer());
        abilities(zombie, level, stage);

        int previous = applied.getOrDefault(zombie, -1);
        if (stage == previous) return;
        applied.put(zombie, stage);

        upgradeStats(zombie, stage);
        upgradeBrain(zombie, previous, stage);
    }

    private int lastStage = -1;

    // Repeats every 5 seconds
    private void abilities(Zombie zombie, ServerLevel level, int stage) {
        // Day 70: call nearby zombies to attack
        LivingEntity target = zombie.getTarget();
        if (stage >= 7 && target != null) {
            for (Zombie other : level.getEntitiesOfClass(Zombie.class, zombie.getBoundingBox().inflate(32))) {
                if (other.getTarget() == null && !(other instanceof ZombifiedPiglin)) other.setTarget(target);
            }
        }
        // Day 100: regenerate
        if (stage >= 10) zombie.heal(2.0F);
    }

    // Only zombies spawn by themselves in the Overworld
    private void onSplit(LivingDeathEvent event) {
        if (event.getEntity() instanceof Zombie zombie && !zombie.isBaby() && !ZombieBoss.isBoss(zombie)
                && zombie.level() instanceof ServerLevel level) {
            double x = zombie.getX(), y = zombie.getY() + 1.0, z = zombie.getZ();
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,
                    Blocks.REDSTONE_BLOCK.defaultBlockState()), x, y, z, 80, 0.3, 0.3, 0.3, 0.15);
            level.playSound(null, x, y, z, SoundEvents.SLIME_BLOCK_BREAK, SoundSource.HOSTILE, 2.0F, 0.6F);
        }
    }

    private void onSpawn(FinalizeSpawnEvent event) {
        MobSpawnType type = event.getSpawnType();
        boolean byItself = type == MobSpawnType.NATURAL || type == MobSpawnType.CHUNK_GENERATION
                || type == MobSpawnType.PATROL || type == MobSpawnType.JOCKEY;
        boolean allowed = event.getEntity() instanceof Zombie
                && !(event.getEntity() instanceof ZombifiedPiglin);
        // While the Titan lives, the only new zombies are the ones he calls (eggs and commands still work)
        if (allowed && type != MobSpawnType.SPAWN_EGG && type != MobSpawnType.COMMAND
                && event.getLevel().getLevel().dimension() == Level.OVERWORLD
                && ZombieBoss.alive()) {
            event.setSpawnCancelled(true);
            return;
        }
        if (type == MobSpawnType.NATURAL && allowed
                && event.getLevel().getLevel().dimension() == Level.OVERWORLD
                && event.getLevel().canSeeSky(event.getEntity().blockPosition())) {
            event.setSpawnCancelled(true);
        }
        if (byItself && !allowed && event.getLevel().getLevel().dimension() == Level.OVERWORLD) {
            event.setSpawnCancelled(true);
        }
    }

    // Each body type has its own voice, built from vanilla sounds
    private static final SoundEvent[] VOICES = {
            SoundEvents.ZOMBIE_VILLAGER_AMBIENT, SoundEvents.RAVAGER_AMBIENT, SoundEvents.HUSK_AMBIENT,
            SoundEvents.DROWNED_AMBIENT, SoundEvents.ZOGLIN_AMBIENT, SoundEvents.STRAY_AMBIENT};
    private static final float[] PITCH = {1.0F, 0.5F, 1.5F, 0.6F, 1.4F, 0.5F};

    private void onGroan(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof Zombie zombie && zombie.getType() == EntityType.ZOMBIE
                && !zombie.level().isClientSide() && zombie.isAlive()) {
            zombie.setSilent(true); // mute the normal zombie sounds
            if (zombie.tickCount % 20 == 0 && zombie.getRandom().nextInt(6) == 0) {
                voice(zombie, 1.0F);
            }
        }
    }

    private void onHurtSound(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof Zombie zombie && zombie.getType() == EntityType.ZOMBIE) {
            voice(zombie, 1.3F);
        }
    }

    private void onDeathSound(LivingDeathEvent event) {
        if (event.getEntity() instanceof Zombie zombie && zombie.getType() == EntityType.ZOMBIE
                && !zombie.level().isClientSide()) {
            voice(zombie, 0.6F);
        }
    }

    private void voice(Zombie zombie, float change) {
        AttributeInstance armor = zombie.getAttribute(Attributes.ARMOR);
        if (armor == null) return;
        AttributeModifier tag = armor.getModifier(ResourceLocation.fromNamespaceAndPath(MODID, "variant"));
        int v = tag == null ? 0 : (int) Math.round(tag.amount() * 1000);
        zombie.level().playSound(null, zombie.getX(), zombie.getY(), zombie.getZ(), VOICES[v],
                SoundSource.HOSTILE, 1.0F, PITCH[v] * change * (0.85F + Math.floorMod(zombie.getUUID().hashCode(), 31) / 100.0F));
    }

    // Horde settings: zombies per player every 5 seconds, and the most allowed nearby
    private static final int NIGHT_SPAWNS = 5;
    private static final int DAY_SPAWNS = 2; // 60% less
    private static final int NIGHT_CAP = 60;
    private static final int DAY_CAP = 24;   // 60% less

    private boolean hordeAnnounced = false;

    private void onHordeTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        if (server.getTickCount() % 100 != 0 || level.getDifficulty() == Difficulty.PEACEFUL
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                || ZombieBoss.alive()) return;

        boolean day = level.getDayTime() % 24000L < 13000L;
        // Every 4th night is a horde night
        boolean horde = !day && (level.getDayTime() / 24000L + 1) % 4 == 0;
        if (horde && !hordeAnnounced) {
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("HORDE NIGHT! They are coming..."), false);
        }
        hordeAnnounced = horde;

        for (ServerPlayer player : level.players()) {
            if (player.isSpectator()) continue;
            int nearby = level.getEntitiesOfClass(Zombie.class, player.getBoundingBox().inflate(64)).size();
            int wanted = horde ? Math.min(12, 100 - nearby)
                    : Math.min(day ? DAY_SPAWNS : NIGHT_SPAWNS, (day ? DAY_CAP : NIGHT_CAP) - nearby);

            for (int tries = 0; wanted > 0 && tries < 30; tries++) {
                double angle = level.random.nextDouble() * Math.PI * 2;
                double distance = 24 + level.random.nextDouble() * 24;
                BlockPos column = BlockPos.containing(player.getX() + Math.cos(angle) * distance,
                        player.getY(), player.getZ() + Math.sin(angle) * distance);
                if (!level.hasChunkAt(column)) continue;
                BlockPos pos = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
                if (!level.getFluidState(pos.below()).isEmpty() || !level.noCollision(
                        EntityType.ZOMBIE.getSpawnAABB(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5))) continue;
                Zombie spawned = EntityType.ZOMBIE.spawn(level, pos, MobSpawnType.EVENT);
                if (spawned != null) {
                    wanted--;
                    if (horde && !player.isCreative()) spawned.setTarget(player); // head straight for you
                }
            }
        }
    }

    // Daylight no longer burns them (lava and fire blocks still do before day 60)
    private void onSunburn(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof Zombie zombie && zombie.level() instanceof ServerLevel level
                && zombie.isOnFire() && !zombie.isInLava() && !zombie.getPersistentData().getBoolean("realFire") && level.isDay()
                && level.canSeeSky(BlockPos.containing(zombie.getX(), zombie.getEyeY(), zombie.getZ()))) {
            zombie.clearFire();
        }
    }

    // Day 20: climb walls while chasing
    private void onClimb(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof Zombie zombie && !zombie.level().isClientSide()
                && applied.getOrDefault(zombie, 0) >= 2
                && !ZombieBoss.isBoss(zombie) && zombie.getTarget() != null && zombie.horizontalCollision) {
            Vec3 v = zombie.getDeltaMovement();
            zombie.setDeltaMovement(v.x, 0.2, v.z);
        }
    }

    // Day 20+: hunger on hit. Day 50+: poison too
    private void onHit(LivingDamageEvent.Post event) {
        if (event.getSource().getEntity() instanceof Zombie zombie) {
            int stage = applied.getOrDefault(zombie, 0);
            if (stage >= 2) event.getEntity().addEffect(new MobEffectInstance(MobEffects.HUNGER, 200));
            if (stage >= 5) event.getEntity().addEffect(new MobEffectInstance(MobEffects.POISON, 100));
        }
    }

    // Day 90: burst on death (hurts, but does not break blocks)
    private void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof Zombie zombie && !zombie.level().isClientSide()
                && applied.getOrDefault(zombie, 0) >= 9) {
            zombie.level().explode(zombie, zombie.getX(), zombie.getY(), zombie.getZ(),
                    1.5F, Level.ExplosionInteraction.NONE);
        }
    }

    private void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 100 != 0) return;
        int stage = ZombieStages.stage(server);
        if (lastStage >= 0 && stage > lastStage) {
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("The zombies have evolved! Stage " + stage), false);
        }
        lastStage = stage;
    }

    public static final int VARIANTS = 6;
    private int spawnCount = 0;

    // Every 2 zombies get the next body type. Stored as a tiny armor bonus so clients see it
    private void assignVariant(Zombie zombie) {
        AttributeInstance armor = zombie.getAttribute(Attributes.ARMOR);
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(MODID, "variant");
        if (armor == null || armor.getModifier(id) != null) return;
        int variant = (spawnCount++ / 2) % VARIANTS;
        armor.addPermanentModifier(new AttributeModifier(id, variant * 0.001, Operation.ADD_VALUE));
    }

    private void upgradeStats(Zombie zombie, int stage) {
        float healthFraction = zombie.getHealth() / zombie.getMaxHealth();

        // Stronger
        boost(zombie, Attributes.MAX_HEALTH, "health", -0.40 + 0.20 * stage, Operation.ADD_MULTIPLIED_BASE);
        boost(zombie, Attributes.ATTACK_DAMAGE, "damage", -0.40 + 0.15 * stage, Operation.ADD_MULTIPLIED_BASE);
        boost(zombie, Attributes.ARMOR, "armor", 1.0 * stage, Operation.ADD_VALUE);
        boost(zombie, Attributes.KNOCKBACK_RESISTANCE, "knockback", 0.05 * stage, Operation.ADD_VALUE);

        // Faster (+5% per stage, +50% at most)
        boost(zombie, Attributes.MOVEMENT_SPEED, "speed", Math.min(-0.15 + 0.05 * stage, 0.6), Operation.ADD_MULTIPLIED_BASE);

        // Smarter senses
        boost(zombie, Attributes.FOLLOW_RANGE, "range", 0.15 * stage, Operation.ADD_MULTIPLIED_BASE);
        boost(zombie, Attributes.SPAWN_REINFORCEMENTS_CHANCE, "reinforce", 0.03 * stage, Operation.ADD_VALUE);

        zombie.setHealth(zombie.getMaxHealth() * healthFraction);
    }

    private void upgradeBrain(Zombie zombie, int previous, int stage) {
        // Day 20: break down doors (vanilla only allows this on Hard)
        if (stage >= 2) zombie.setCanBreakDoors(true);

        // Day 30: leap at their target
        if (previous < 3 && stage >= 3) {
            zombie.goalSelector.addGoal(1, new LeapAtTargetGoal(zombie, 0.4F));
        }

        // Day 40: sense players through walls
        if (previous < 4 && stage >= 4) {
            zombie.targetSelector.addGoal(1,
                    new NearestAttackableTargetGoal<>(zombie, Player.class, false));
        }
    }

    private void boost(Zombie zombie, Holder<Attribute> attribute, String name,
                       double amount, Operation operation) {
        AttributeInstance instance = zombie.getAttribute(attribute);
        if (instance == null) return;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(MODID, name);
        instance.addOrReplacePermanentModifier(new AttributeModifier(id, amount, operation));
    }
}
