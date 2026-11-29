package dev.simlife.client;

import dev.simlife.Net;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Меню строительства (как в RTS): выбираешь здание, затем ставишь его инструментом в мире. */
public class BuildScreen extends Screen {
    private final List<String[]> items = new ArrayList<>();

    public BuildScreen(String data) {
        super(Component.translatable("screen.simlife.build"));
        for (String e : data.split(";")) {
            if (!e.isEmpty()) items.add(e.split(":"));
        }
    }

    @Override
    protected void init() {
        int cx = width / 2;
        int y = height / 2 - items.size() * 12 - 10;
        for (int i = 0; i < items.size(); i++) {
            String[] it = items.get(i);
            final String id = it[0];
            Component label = Component.translatable("screen.simlife.build_item",
                    Component.translatable("building.simlife." + id), it[1], it[2]);
            addRenderableWidget(Button.builder(label, b -> {
                ClientPlayNetworking.send(new Net.SelectBuild(id));
                onClose();
            }).bounds(cx - 120, y + i * 24, 240, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("screen.simlife.close"), b -> onClose())
                .bounds(cx - 120, y + items.size() * 24 + 6, 240, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        int top = height / 2 - items.size() * 12 - 40;
        g.centeredText(font, title, width / 2, top, 0xFFFFFFFF);
        g.centeredText(font, Component.translatable("hud.simlife.res", ClientSim.wood, ClientSim.stone, ClientSim.food),
                width / 2, top + 12, 0xFFBBBBBB);
    }

    @Override public boolean isPauseScreen() { return false; }
}
