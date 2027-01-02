package com.example.zombieevolution;

import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

// Each player's graphics choice for this mod (client only), and the vines around the screen
class ZombieGraphics {
    enum Quality {
        LOW("Low"), MEDIUM("Medium"), ALL("All");

        final String label;

        Quality(String label) {
            this.label = label;
        }
    }

    enum Detail {
        FULL("Full"), MEDIUM("Medium"), NORMAL("Normal zombies");

        final String label;

        Detail(String label) {
            this.label = label;
        }
    }

    private static Quality quality = load();
    private static Detail detail = loadDetail();

    static Detail zombies() {
        return detail;
    }

    private static Path detailFile() {
        return FMLPaths.CONFIGDIR.get().resolve("zombieevolution-zombies.txt");
    }

    private static Detail loadDetail() {
        try {
            return Detail.valueOf(Files.readString(detailFile()).trim());
        } catch (java.io.IOException | IllegalArgumentException e) {
            return Detail.FULL;
        }
    }

    private static void saveDetail(Detail chosen) {
        detail = chosen;
        try {
            Files.writeString(detailFile(), chosen.name());
        } catch (java.io.IOException e) {
            // the choice still applies until the game closes
        }
    }

    // Picks the value for the current setting
    static int pick(int low, int medium, int all) {
        return quality == Quality.LOW ? low : quality == Quality.MEDIUM ? medium : all;
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("zombieevolution-graphics.txt");
    }

    private static Quality load() {
        try {
            return Quality.valueOf(Files.readString(file()).trim());
        } catch (java.io.IOException | IllegalArgumentException e) {
            return Quality.ALL; // nothing saved yet
        }
    }

    private static void save(Quality chosen) {
        quality = chosen;
        try {
            Files.writeString(file(), chosen.name());
        } catch (java.io.IOException e) {
            // the choice still applies until the game closes
        }
    }

    static void init() {
        NeoForge.EVENT_BUS.addListener(ZombieGraphics::addButton);
        NeoForge.EVENT_BUS.addListener(ZombieGraphics::screen);
        NeoForge.EVENT_BUS.addListener(ZombieGraphics::hud);
    }

    // Bottom left corner of the Options screen
    private static void addButton(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof OptionsScreen screen)) return;
        event.addListener(CycleButton.<Quality>builder(q -> Component.literal(q.label))
                .withValues(Quality.values())
                .withInitialValue(quality)
                .create(5, screen.height - 25, 150, 20, Component.literal("OverGrowth Graphics"),
                        (button, value) -> save(value)));
        event.addListener(CycleButton.<Detail>builder(d -> Component.literal(d.label))
                .withValues(Detail.values())
                .withInitialValue(detail)
                .create(5, screen.height - 47, 150, 20, Component.literal("Zombie Detail"),
                        (button, value) -> saveDetail(value)));
    }

    // Menus: two corners on Medium, all four on All
    private static void screen(ScreenEvent.Render.Post event) {
        if (quality == Quality.LOW) return;
        GuiGraphics g = event.getGuiGraphics();
        int w = event.getScreen().width, h = event.getScreen().height, size = 72;
        corner(g, "corner", 0, 0, size);
        corner(g, "corner_tr", w - size, 0, size);
        if (quality == Quality.ALL) {
            corner(g, "corner_bl", 0, h - size, size);
            corner(g, "corner_br", w - size, h - size, size);
        }
    }

    // In game: small ones in the top corners, on All only, so they stay out of the way
    private static void hud(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (quality != Quality.ALL || mc.options.hideGui || mc.screen != null || WormGutClient.filming()) return;
        GuiGraphics g = event.getGuiGraphics();
        corner(g, "corner", 0, 0, 40);
        corner(g, "corner_tr", g.guiWidth() - 40, 0, 40);
    }

    private static void corner(GuiGraphics g, String name, int x, int y, int size) {
        g.pose().pushPose();
        g.pose().translate(0, 0, 300); // above slots and items
        g.blit(ResourceLocation.fromNamespaceAndPath(ZombieEvolution.MODID,
                "textures/gui/overgrowth_" + name + ".png"), x, y, size, size, 0, 0, 96, 96, 96, 96);
        g.pose().popPose();
    }
}
