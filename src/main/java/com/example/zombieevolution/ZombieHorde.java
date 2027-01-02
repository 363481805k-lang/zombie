package com.example.zombieevolution;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.*;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

// Horde nights: every zombie climbs, and most come armed
final class ZombieHorde {
    private static final String ARMED = "bloomArmed", COOL = "bloomWeaponCool";
    private static final String SAPPER = "bloomSapper", FUSE = "bloomSapperNext";
    private static final float SAPPER_CHANCE = 0.08F; // share of wild zombies that carry TNT
    private static final String BOOM = "bloomSapperBoom";
    private static final double BLOW_RANGE = 3, THROW_MIN = 6, THROW_MAX = 24; // in blocks

    static void register() {
        NeoForge.EVENT_BUS.addListener(ZombieHorde::tick);
        NeoForge.EVENT_BUS.addListener(ZombieHorde::block);
        NeoForge.EVENT_BUS.addListener(ZombieHorde::thin);
        NeoForge.EVENT_BUS.addListener(ZombieHorde::enlist);
        NeoForge.EVENT_BUS.addListener(ZombieHorde::blastProof);
    }

    // 85% fewer zombies on days 0 to 4, 20% fewer until day 10, then normal. Spawn eggs and summons are untouched
    private static void thin(net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent event) {
        if (event.getEntity().getType() != EntityType.ZOMBIE
                || event.getSpawnType() != MobSpawnType.NATURAL && event.getSpawnType() != MobSpawnType.EVENT) return;
        long day = event.getLevel().getLevel().getDayTime() / 24000L;
        float keep = day < 5 ? 0.15F : day < 10 ? 0.8F : 1;
        if (event.getEntity().getRandom().nextFloat() >= keep) event.setSpawnCancelled(true);
    }

    private static void tick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Zombie zombie) || !(zombie.level() instanceof ServerLevel level)
                || zombie.getType() != EntityType.ZOMBIE || ZombieBoss.isBoss(zombie) || !zombie.isAlive()) return;
        if (bomb(level, zombie)) return; // it blew itself up
        if (zombie.getPersistentData().getBoolean(SAPPER)) sap(level, zombie);
        if (level.getDayTime() / 24000L >= 25 && zombie.getTarget() instanceof Player prey && !zombie.isNoAi() && !zombie.isBaby()) {
            if (!pile(level, zombie, prey)) bridge(level, zombie, prey);
        }
        if (zombie.tickCount % 20 == 1) { // days 0 to 10: 30% less health and damage
            boolean early = level.getDayTime() / 24000L <= 10;
            weaken(zombie, net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH, early);
            weaken(zombie, net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE, early);
            if (zombie.getHealth() > zombie.getMaxHealth()) zombie.setHealth(zombie.getMaxHealth());
        }
        var data = zombie.getPersistentData();
        long time = level.getDayTime();
        boolean horde = level.dimension() == ServerLevel.OVERWORLD && time % 24000L >= 13000L
                && (time / 24000L + 1) % 4 == 0;
        if (!horde) {
            if (data.contains(ARMED)) disarm(zombie);
            return;
        }
        if (time / 24000L >= 35 && !data.contains(ARMED) && !zombie.isBaby()) arm(zombie);

        if (zombie.horizontalCollision && zombie.getTarget() != null) { // scale the wall
            Vec3 v = zombie.getDeltaMovement();
            zombie.setDeltaMovement(v.x, 0.28, v.z);
            zombie.fallDistance = 0;
        }

        if (!(zombie.getTarget() instanceof Player target) || level.getGameTime() < data.getLong(COOL)
                || !zombie.getSensing().hasLineOfSight(target)) return;
        ItemStack held = zombie.getMainHandItem();
        double distance = zombie.distanceTo(target);
        Vec3 aim = target.getEyePosition().subtract(zombie.getEyePosition());
        int cool = 0;
        if (held.is(Items.BOW) && distance > 5 && distance < 28) {
            Arrow arrow = new Arrow(level, zombie, new ItemStack(Items.ARROW), held);
            arrow.shoot(aim.x, aim.y + aim.horizontalDistance() * 0.15, aim.z, 1.6F, 6);
            level.addFreshEntity(arrow);
            zombie.playSound(SoundEvents.SKELETON_SHOOT, 1, 1);
            cool = 40;
        } else if (held.is(Items.FISHING_ROD) && distance > 4 && distance < 16) { // hook and reel in
            for (double t = 0; t < 1; t += 0.08) {
                Vec3 at = zombie.getEyePosition().add(aim.scale(t));
                level.sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 1, 0, 0, 0, 0);
            }
            Vec3 pull = aim.normalize().scale(-1.1);
            target.push(pull.x, 0.35, pull.z);
            target.hurtMarked = true;
            zombie.playSound(SoundEvents.FISHING_BOBBER_RETRIEVE, 2, 0.8F);
            cool = 90;
        }
        if (cool > 0) {
            zombie.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            data.putLong(COOL, level.getGameTime() + cool);
        }
    }

    // TNT zombies lob it at players who are far off, and blow themselves up next to one. True once it has
    private static boolean bomb(ServerLevel level, Zombie zombie) {
        var data = zombie.getPersistentData();
        long now = level.getGameTime();
        if (data.contains(BOOM)) { // lit: nothing stops it now, short of killing it
            if (now < data.getLong(BOOM)) {
                level.sendParticles(ParticleTypes.SMOKE, zombie.getX(), zombie.getY() + 1.2, zombie.getZ(), 4, 0.25, 0.4, 0.25, 0);
                return false;
            }
            level.explode(zombie, zombie.getX(), zombie.getY() + 0.5, zombie.getZ(), 3,
                    net.minecraft.world.level.Level.ExplosionInteraction.MOB);
            zombie.discard();
            return true;
        }
        if (!data.getBoolean(SAPPER) && !zombie.getMainHandItem().is(Items.TNT)) return false;
        if (zombie.isNoAi() || zombie.isBaby() || ZombieBoss.alive() || data.getBoolean(ZombieBossAttacks.MINION)
                || !(zombie.getTarget() instanceof Player prey) || prey.isCreative() || prey.isSpectator()
                || !zombie.hasLineOfSight(prey)) return false;

        double distance = zombie.distanceTo(prey);
        if (distance <= BLOW_RANGE) {
            data.putLong(BOOM, now + 20); // one second to get away
            zombie.playSound(SoundEvents.CREEPER_PRIMED, 2, 0.8F);
        } else if (distance >= THROW_MIN && distance <= THROW_MAX && now >= data.getLong(FUSE)
                && level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            // work out the arc that lands it at their feet, given how primed TNT falls and slows
            int flight = 16 + (int) (distance * 0.8);
            double reach = (1 - Math.pow(0.98, flight)) / 0.02;
            Vec3 aim = prey.position().subtract(zombie.getX(), zombie.getEyeY(), zombie.getZ());
            PrimedTnt tnt = new PrimedTnt(level, zombie.getX(), zombie.getEyeY(), zombie.getZ(), zombie);
            tnt.setFuse(flight + 10);
            tnt.setDeltaMovement(aim.x / reach, (aim.y + 2 * flight) / reach - 1.96, aim.z / reach);
            level.addFreshEntity(tnt);
            zombie.playSound(SoundEvents.TNT_PRIMED, 2, 1);
            zombie.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            data.putLong(FUSE, now + 80);
        }
        return false;
    }

    // Some zombies that turn up on their own are TNT zombies
    private static void enlist(net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent event) {
        var type = event.getSpawnType();
        if (event.getEntity().getType() == EntityType.ZOMBIE
                && (type == MobSpawnType.NATURAL || type == MobSpawnType.CHUNK_GENERATION || type == MobSpawnType.EVENT)
                && event.getEntity().getRandom().nextFloat() < SAPPER_CHANCE) {
            event.getEntity().getPersistentData().putBoolean(SAPPER, true);
        }
    }

    // When walls or ground keep them from you, they set TNT against it and blow a way through
    private static void sap(ServerLevel level, Zombie zombie) {
        if (zombie.tickCount % 20 != 5 || zombie.isNoAi() || zombie.isBaby() || ZombieBoss.alive()
                || zombie.getPersistentData().getBoolean(ZombieBossAttacks.MINION)) return;
        if (!zombie.getMainHandItem().is(Items.TNT)) {
            zombie.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.TNT));
            zombie.setDropChance(EquipmentSlot.MAINHAND, 0);
        }
        // they can tell where you are even through walls
        if (!(zombie.getTarget() instanceof Player)) {
            Player near = level.getNearestPlayer(zombie.getX(), zombie.getY(), zombie.getZ(), 24, true);
            if (near != null) zombie.setTarget(near);
        }
        var data = zombie.getPersistentData();
        if (!(zombie.getTarget() instanceof Player prey) || prey.isCreative() || prey.isSpectator()
                || zombie.distanceTo(prey) > 24 || level.getGameTime() < data.getLong(FUSE)
                || !level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) return;
        var path = zombie.getNavigation().createPath(prey, 0);
        if (path != null && path.canReach()) return; // they can just walk there

        Vec3 from = zombie.getEyePosition();
        Vec3 way = prey.position().add(0, 0.5, 0).subtract(from).normalize();
        var wall = level.clip(new net.minecraft.world.level.ClipContext(from, from.add(way.scale(3.5)),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, zombie));
        if (wall.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) return;

        Vec3 at = wall.getLocation().subtract(way.scale(0.6));
        PrimedTnt tnt = new PrimedTnt(level, at.x, at.y - 0.5, at.z, zombie);
        tnt.setDeltaMovement(Vec3.ZERO);
        tnt.setFuse(40);
        level.addFreshEntity(tnt);
        zombie.playSound(SoundEvents.TNT_PRIMED, 2, 1);
        zombie.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        data.putLong(FUSE, level.getGameTime() + 160);
    }

    // Their own trade does not kill them
    private static void blastProof(LivingIncomingDamageEvent event) {
        if ((event.getEntity().getPersistentData().getBoolean(SAPPER)
                || event.getEntity() instanceof Zombie zombie && zombie.getMainHandItem().is(Items.TNT))
                && event.getSource().is(DamageTypeTags.IS_EXPLOSION)) event.setCanceled(true);
    }

    // Climbing on each other: each zombie in the pile holds itself on the shoulders of the one below
    private static boolean pile(ServerLevel level, Zombie zombie, Player prey) {
        double dx = prey.getX() - zombie.getX(), dz = prey.getZ() - zombie.getZ();
        if (prey.getY() < zombie.getY() + 0.8 || dx * dx + dz * dz > 64) return false;
        double top = -1000;
        for (Zombie other : level.getEntitiesOfClass(Zombie.class, zombie.getBoundingBox().inflate(0.4, 2, 0.4))) {
            double below = zombie.getY() - other.getY();
            if (other != zombie && other.isAlive() && !ZombieBoss.isBoss(other)
                    && (below > 0.3 || Math.abs(below) <= 0.3 && other.getId() < zombie.getId())) {
                top = Math.max(top, other.getY() + 1.5);
            }
        }
        if (top == -1000) return false;
        Vec3 v = zombie.getDeltaMovement();
        Vec3 toward = new Vec3(dx, 0, dz).normalize().scale(0.08);
        zombie.setDeltaMovement(toward.x, zombie.getY() < top ? 0.24 : Math.max(v.y, 0), toward.z);
        zombie.fallDistance = 0;
        return true;
    }

    // At the edge of a deep gap they lay cobblestone ahead of themselves and walk out onto it
    private static void bridge(ServerLevel level, Zombie zombie, Player prey) {
        double dx = prey.getX() - zombie.getX(), dz = prey.getZ() - zombie.getZ();
        if (ZombieBoss.alive() || !zombie.onGround() || Math.abs(prey.getY() - zombie.getY()) > 4 || dx * dx + dz * dz > 576
                || !level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) return;
        Direction way = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST)
                : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        BlockPos ahead = zombie.getOnPos().relative(way);
        for (int depth = 0; depth < 4; depth++) { // shallow dips are not worth bridging
            if (!level.getBlockState(ahead.below(depth)).getCollisionShape(level, ahead.below(depth)).isEmpty()) {
                if (depth > 0) return;
                // Solid right ahead: keep walking if we're out on a bridge over the drop
                if (!level.getBlockState(zombie.getOnPos()).is(Blocks.COBBLESTONE)) return;
                break;
            }
            if (depth == 3) {
                if (!level.getBlockState(ahead).canBeReplaced()) return;
                level.setBlockAndUpdate(ahead, Blocks.COBBLESTONE.defaultBlockState());
                zombie.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                zombie.playSound(SoundEvents.STONE_PLACE, 1, 0.8F);
            }
        }
        zombie.getNavigation().stop();
        zombie.getMoveControl().setWantedPosition(ahead.getX() + 0.5, ahead.getY() + 1, ahead.getZ() + 0.5, 1.0);
    }

    private static void weaken(Zombie zombie, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> type,
            boolean on) {
        var attribute = zombie.getAttribute(type);
        var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID, "early");
        if (on) {
            attribute.addOrUpdateTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    id, -0.30, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        } else {
            attribute.removeModifier(id);
        }
    }

    private static void arm(Zombie zombie) {
        zombie.getPersistentData().putBoolean(ARMED, true);
        if (!zombie.getMainHandItem().isEmpty() || !zombie.getOffhandItem().isEmpty()) return;
        int roll = zombie.getRandom().nextInt(100);
        Item item = roll < 30 ? Items.IRON_SWORD : roll < 50 ? Items.BOW : roll < 62 ? Items.FISHING_ROD
                : roll < 70 ? Items.TNT : roll < 85 ? Items.STONE_SWORD : null;
        if (item == null) return;
        zombie.getPersistentData().putBoolean("bloomGave", true); // only take back what we handed out
        zombie.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(item));
        zombie.setDropChance(EquipmentSlot.MAINHAND, 0);
        if (roll < 15 || roll >= 70) { // shield bearers
            zombie.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            zombie.setDropChance(EquipmentSlot.OFFHAND, 0);
        }
    }

    private static void disarm(Zombie zombie) {
        if (zombie.getPersistentData().getBoolean("bloomGave")) {
            zombie.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            zombie.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            zombie.getPersistentData().remove("bloomGave");
        }
        zombie.getPersistentData().remove(ARMED);
    }

    // Shields stop hits from the front. An axe breaks them, and fire goes straight through
    private static void block(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof Zombie zombie) || !zombie.getPersistentData().contains(ARMED)
                || !zombie.getOffhandItem().is(Items.SHIELD) || event.getSource().is(DamageTypeTags.IS_FIRE)
                || event.getSource().is(DamageTypeTags.IS_EXPLOSION)) return;
        Vec3 from = event.getSource().getSourcePosition();
        if (from == null || from.subtract(zombie.position()).multiply(1, 0, 1).normalize()
                .dot(Vec3.directionFromRotation(0, zombie.yBodyRot)) < 0.3) return;
        if (event.getSource().getDirectEntity() instanceof Player player && player.getMainHandItem().getItem() instanceof AxeItem) {
            zombie.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            zombie.playSound(SoundEvents.SHIELD_BREAK, 1, 1);
        } else {
            zombie.playSound(SoundEvents.SHIELD_BLOCK, 1, 1);
        }
        event.setCanceled(true);
    }
}
