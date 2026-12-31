package com.example.zombieevolution;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombifiedPiglin;

// Only loaded when Simple Voice Chat is installed
@ForgeVoicechatPlugin
public class ZombieHearing implements VoicechatPlugin {
    private final Map<UUID, Long> lastHeard = new ConcurrentHashMap<>();

    @Override
    public String getPluginId() {
        return ZombieEvolution.MODID;
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(MicrophonePacketEvent.class, this::onTalk);
    }

    private void onTalk(MicrophonePacketEvent event) {
        VoicechatConnection sender = event.getSenderConnection();
        if (sender == null || event.getPacket().getOpusEncodedData().length == 0) return;
        if (!(sender.getPlayer().getPlayer() instanceof ServerPlayer player)) return;

        // Voice packets arrive many times a second, so react at most once a second
        long now = System.currentTimeMillis();
        if (now - lastHeard.getOrDefault(player.getUUID(), 0L) < 1000) return;
        lastHeard.put(player.getUUID(), now);

        boolean whisper = event.getPacket().isWhispering();
        // Voice events run off the main thread, so hand over to the server
        player.server.execute(() -> alert(player, whisper));
    }

    private void alert(ServerPlayer player, boolean whisper) {
        if (player.isCreative() || player.isSpectator()) return;
        long day = player.server.overworld().getDayTime() / 24000L;
        int stage = (int) Math.min(day / 10, 10);
        double range = whisper ? 6 : 24 + stage * 2; // hearing improves over time

        for (Zombie zombie : player.serverLevel().getEntitiesOfClass(Zombie.class,
                player.getBoundingBox().inflate(range))) {
            if (zombie instanceof ZombifiedPiglin || zombie.getTarget() != null
                    || zombie.distanceTo(player) > range) continue;
            if (zombie.distanceTo(player) < 8) {
                zombie.setTarget(player);
            } else {
                // Go and investigate where the sound came from
                zombie.getNavigation().moveTo(player.getX(), player.getY(), player.getZ(), 1.1);
            }
        }
    }
}
