package com.example.zombieevolution;

import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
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

    // Settings you can change
    private static final int DAYS_PER_STAGE = 10;
    private static final int MAX_STAGE = 10; // stops growing after day 100

    // Which stage each loaded zombie has already received
    private final Map<Zombie, Integer> applied = new WeakHashMap<>();

    public ZombieEvolution() {
        NeoForge.EVENT_BUS.addListener(this::onEntityTick);
        NeoForge.EVENT_BUS.addListener(this::onClimb);
        NeoForge.EVENT_BUS.addListener(this::onSpawn);
        NeoForge.EVENT_BUS.addListener(this::onHit);
        NeoForge.EVENT_BUS.addListener(this::onDeath);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
    }

    private void onEntityTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie)) return;
        if (zombie instanceof ZombifiedPiglin) return; // leave Nether piglins alone
        if (!(zombie.level() instanceof ServerLevel level)) return;
        if (zombie.tickCount % 100 != 1) return; // on spawn/load, then every 5 seconds

        assignVariant(zombie);

        long day = level.getServer().overworld().getDayTime() / 24000L;
        int stage = (int) Math.min(day / DAYS_PER_STAGE, MAX_STAGE);
        abilities(zombie, level, stage);

        int previous = applied.getOrDefault(zombie, 0);
        if (stage == previous) return;
        applied.put(zombie, stage);

        upgradeStats(zombie, stage);
        upgradeBrain(zombie, previous, stage);
    }

    private int lastStage = -1;

    // Repeats every 5 seconds
    private void abilities(Zombie zombie, ServerLevel level, int stage) {
        // Day 60: sunlight no longer hurts them
        if (stage >= 6) {
            zombie.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 200, 0, false, false));
        }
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
    private void onSpawn(FinalizeSpawnEvent event) {
        MobSpawnType type = event.getSpawnType();
        boolean byItself = type == MobSpawnType.NATURAL || type == MobSpawnType.CHUNK_GENERATION
                || type == MobSpawnType.PATROL || type == MobSpawnType.JOCKEY;
        boolean allowed = event.getEntity() instanceof Zombie
                && !(event.getEntity() instanceof ZombifiedPiglin);
        if (byItself && !allowed && event.getLevel().getLevel().dimension() == Level.OVERWORLD) {
            event.setSpawnCancelled(true);
        }
    }

    // Day 80: climb walls while chasing
    private void onClimb(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof Zombie zombie && !zombie.level().isClientSide()
                && applied.getOrDefault(zombie, 0) >= 8
                && zombie.getTarget() != null && zombie.horizontalCollision) {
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
        int stage = (int) Math.min(server.overworld().getDayTime() / 24000L / DAYS_PER_STAGE, MAX_STAGE);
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
        boost(zombie, Attributes.MAX_HEALTH, "health", 0.20 * stage, Operation.ADD_MULTIPLIED_BASE);
        boost(zombie, Attributes.ATTACK_DAMAGE, "damage", 0.15 * stage, Operation.ADD_MULTIPLIED_BASE);
        boost(zombie, Attributes.ARMOR, "armor", 1.0 * stage, Operation.ADD_VALUE);
        boost(zombie, Attributes.KNOCKBACK_RESISTANCE, "knockback", 0.05 * stage, Operation.ADD_VALUE);

        // Faster (+5% per stage, +50% at most)
        boost(zombie, Attributes.MOVEMENT_SPEED, "speed", 0.05 * stage, Operation.ADD_MULTIPLIED_BASE);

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
