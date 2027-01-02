package com.example.zombieevolution;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

// /cutscene <boss> <start|end>: watch a boss cutscene without the fight. The stand-in boss vanishes after
class CutscenePreview {
    static final String TAG = "bloomPreview";
    private static final Map<UUID, Long> busy = new HashMap<>();

    private interface Scene {
        boolean play(ServerPlayer player);
    }

    static void register() {
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> {
            var command = Commands.literal("cutscene").requires(source -> source.hasPermission(2));
            command.then(Commands.literal("overgrowth")
                    .then(node("start", 400, CutscenePreview::titanStart))
                    .then(node("end", ZombieDeath.END + 10, CutscenePreview::titanEnd)));
            command.then(Commands.literal("bloomworm")
                    .then(node("start", Sandworm.SCENE_END, Sandworm::previewIntro))
                    .then(node("end", 680, WormGut::watch)));
            e.getDispatcher().register(command);
        });
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack>
            node(String name, int length, Scene scene) {
        return Commands.literal(name).executes(c -> {
            ServerPlayer player = c.getSource().getPlayerOrException();
            long now = player.server.overworld().getGameTime();
            long until = busy.getOrDefault(player.getUUID(), 0L);
            if (until > now && until - now <= 700) { // the limit covers a switch of world
                c.getSource().sendFailure(Component.literal("A cutscene is already playing"));
                return 0;
            }
            if (!scene.play(player)) {
                c.getSource().sendFailure(Component.literal("That cutscene can't start right now"));
                return 0;
            }
            busy.put(player.getUUID(), now + length);
            return 1;
        });
    }

    // The Titan digs its way up 42 blocks west of you
    private static boolean titanStart(ServerPlayer player) {
        if (ZombieCutscene.busy()) return false;
        ServerLevel level = player.serverLevel();
        Zombie titan = ZombieBoss.createBoss(level);
        if (titan == null) return false;
        titan.getPersistentData().putBoolean(TAG, true);
        ZombieCutscene.start(level, player.blockPosition().offset(-32, 0, 0), titan, player);
        return true;
    }

    // The tendrils drag a stand-in Titan under, just ahead of you
    private static boolean titanEnd(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        Zombie titan = ZombieBoss.createBoss(level);
        if (titan == null) return false;
        titan.getPersistentData().putBoolean(TAG, true);
        Vec3 at = player.position().add(Vec3.directionFromRotation(0, player.getYRot()).scale(16));
        titan.moveTo(at.x, player.getY(), at.z, player.getYRot() + 180, 0);
        level.addFreshEntity(titan);
        titan.die(level.damageSources().playerAttack(player)); // starts the death scene
        return true;
    }
}
