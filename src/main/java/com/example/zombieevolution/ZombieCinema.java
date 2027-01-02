package com.example.zombieevolution;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

// What every cutscene of this mod needs (client only): no HUD, no hand, no menus popping up over it
class ZombieCinema {
    static boolean filming() {
        return ZombieCutsceneClient.filming() || WormGutClient.filming()
                || WormFinaleClient.cinema() || SandwormIntro.filming();
    }

    static void init() {
        NeoForge.EVENT_BUS.addListener((RenderGuiLayerEvent.Pre e) -> {
            if (filming()) e.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((RenderHandEvent e) -> {
            if (filming()) e.setCanceled(true);
        });
        // no floating names in the worm's scenes (the Titan's entrance shows the party's on purpose)
        NeoForge.EVENT_BUS.addListener((RenderNameTagEvent e) -> {
            if (WormGutClient.filming() || WormFinaleClient.cinema()) e.setCanRender(TriState.FALSE);
        });
        // close anything that was already open, and keep popups off the picture
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> {
            Minecraft mc = Minecraft.getInstance();
            if (!filming() || mc.player == null) return;
            if (mc.screen instanceof AbstractContainerScreen) mc.player.closeContainer();
            else if (mc.screen instanceof ChatScreen) mc.setScreen(null);
            mc.getToasts().clear();
        });
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Opening e) -> {
            if (filming() && (e.getNewScreen() instanceof AbstractContainerScreen
                    || e.getNewScreen() instanceof ChatScreen)) e.setCanceled(true);
        });
    }
}
