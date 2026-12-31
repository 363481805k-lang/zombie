package com.example.zombieevolution;

import com.mojang.brigadier.arguments.IntegerArgumentType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

// Days, stages and the /zombie command that changes them
public class ZombieStages {
    ZombieStages() {
        NeoForge.EVENT_BUS.addListener(this::commands);
    }

    static int stage(MinecraftServer server) {
        return (int) (day(server) / data(server).daysPerStage);
    }

    private static long day(MinecraftServer server) {
        return server.overworld().getDayTime() / 24000L;
    }

    private static Settings data(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Settings::new, Settings::load), "zombieevolution_stages");
    }

    private void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("zombie")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("info").executes(c -> info(c.getSource())))
                .then(Commands.literal("day")
                        .then(Commands.argument("day", IntegerArgumentType.integer(0, 100000))
                                .executes(c -> setDay(c.getSource(), IntegerArgumentType.getInteger(c, "day")))))
                .then(Commands.literal("stage")
                        .then(Commands.argument("stage", IntegerArgumentType.integer(0, 100))
                                .executes(c -> setDay(c.getSource(), IntegerArgumentType.getInteger(c, "stage")
                                        * data(c.getSource().getServer()).daysPerStage))))
                .then(Commands.literal("daysperstage")
                        .then(Commands.argument("days", IntegerArgumentType.integer(1, 1000))
                                .executes(c -> {
                                    Settings settings = data(c.getSource().getServer());
                                    settings.daysPerStage = IntegerArgumentType.getInteger(c, "days");
                                    settings.setDirty();
                                    return info(c.getSource());
                                }))));
    }

    // Keeps the time of day
    private static int setDay(CommandSourceStack source, long day) {
        ServerLevel level = source.getServer().overworld();
        level.setDayTime(day * 24000L + level.getDayTime() % 24000L);
        return info(source);
    }

    private static int info(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        String text = "Day " + day(server) + ", stage " + stage(server) + " ("
                + data(server).daysPerStage + " days per stage)";
        source.sendSuccess(() -> Component.literal(text), true);
        return 1;
    }

    static class Settings extends SavedData {
        int daysPerStage = 10;

        static Settings load(CompoundTag tag, HolderLookup.Provider registries) {
            Settings settings = new Settings();
            settings.daysPerStage = Math.max(1, tag.getInt("daysPerStage"));
            return settings;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putInt("daysPerStage", daysPerStage);
            return tag;
        }
    }
}
