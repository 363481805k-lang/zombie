package com.example.zombieevolution;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

// /boss hp: changes how much health the bosses have, and remembers it for this world
class BossHealth {
    private static final String OVERGROWTH = "overgrowth", WORM = "bloomworm";
    private static final int CAP = 1024; // the most health Minecraft lets a mob have
    private static final String WANTED = "bossWantedHealth";

    static void register() {
        NeoForge.EVENT_BUS.addListener(BossHealth::commands);
        NeoForge.EVENT_BUS.addListener(BossHealth::onJoin);
        NeoForge.EVENT_BUS.addListener(BossHealth::onDamage);
    }

    private static void commands(RegisterCommandsEvent event) {
        var hp = Commands.literal("hp").executes(c -> show(c.getSource()));
        for (String name : new String[] {OVERGROWTH, WORM}) {
            hp.then(Commands.literal(name)
                    .then(Commands.argument("amount", IntegerArgumentType.integer(1, 100000))
                            .executes(c -> set(c.getSource(), name, IntegerArgumentType.getInteger(c, "amount"))))
                    .then(Commands.literal("reset").executes(c -> set(c.getSource(), name, 0))));
        }
        event.getDispatcher().register(Commands.literal("boss")
                .requires(source -> source.hasPermission(2)).then(hp));
    }

    private static int normal(String name) {
        return name.equals(WORM) ? 350 : 1000;
    }

    private static String which(Entity entity) {
        if (entity instanceof Sandworm) return WORM;
        return ZombieBoss.isBoss(entity) ? OVERGROWTH : null;
    }

    private static int show(CommandSourceStack source) {
        Settings saved = settings(source.getServer());
        for (String name : new String[] {OVERGROWTH, WORM}) {
            int amount = saved.values.contains(name) ? saved.values.getInt(name) : normal(name);
            source.sendSuccess(() -> Component.literal(name + ": " + amount + " HP"), false);
        }
        return 1;
    }

    private static int set(CommandSourceStack source, String name, int amount) {
        Settings saved = settings(source.getServer());
        if (amount == 0) saved.values.remove(name);
        else saved.values.putInt(name, amount);
        saved.setDirty();
        int value = amount == 0 ? normal(name) : amount;
        // bosses already in the world change right away
        for (ServerLevel level : source.getServer().getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof LivingEntity boss && name.equals(which(boss))) apply(boss, value);
            }
        }
        source.sendSuccess(() -> Component.literal(name + " now has " + value + " HP"), true);
        return 1;
    }

    // keeps the same share of health, so a half-dead boss stays half dead
    private static void apply(LivingEntity boss, int amount) {
        var max = boss.getAttribute(Attributes.MAX_HEALTH);
        if (max == null || boss.isDeadOrDying()) return;
        float share = boss.getHealth() / boss.getMaxHealth();
        max.setBaseValue(Math.min(amount, CAP));
        boss.setHealth(boss.getMaxHealth() * share);
        boss.getPersistentData().putInt(WANTED, amount);
    }

    private static void onJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)
                || !(event.getEntity() instanceof LivingEntity boss)) return;
        String name = which(boss);
        if (name == null) return;
        Settings saved = settings(level.getServer());
        if (saved.values.contains(name)) apply(boss, saved.values.getInt(name));
        else if (name.equals(WORM) || boss.getPersistentData().contains(WANTED)) {
            apply(boss, normal(name)); // worms from older versions, or reset while unloaded
        }
    }

    // above 1024, the boss takes less damage from each hit instead
    private static void onDamage(LivingIncomingDamageEvent event) {
        LivingEntity boss = event.getEntity();
        if (boss.level().isClientSide() || which(boss) == null) return;
        int wanted = boss.getPersistentData().getInt(WANTED);
        if (wanted > CAP && !event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            event.setAmount(event.getAmount() * CAP / wanted);
        }
    }

    private static Settings settings(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Settings::new, Settings::load), "zombieevolution_boss_health");
    }

    static class Settings extends SavedData {
        CompoundTag values = new CompoundTag();

        static Settings load(CompoundTag tag, HolderLookup.Provider registries) {
            Settings data = new Settings();
            data.values = tag.getCompound("values");
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.put("values", values);
            return tag;
        }
    }
}
