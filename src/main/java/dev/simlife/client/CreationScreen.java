package dev.simlife.client;

import dev.simlife.Aspiration;
import dev.simlife.Net;
import dev.simlife.SimLife;
import dev.simlife.Trait;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Экран создания персонажа. */
public class CreationScreen extends Screen {
    private static String savedName = "";
    private static int color, aspiration, trait1 = 0, trait2 = 2;

    private EditBox nameBox;
    private Button colorBtn, aspBtn, t1Btn, t2Btn, okBtn;

    public CreationScreen() {
        super(Component.translatable("screen.simlife.create"));
    }

    @Override
    protected void init() {
        int cx = width / 2;
        int y = height / 2 - 80;

        nameBox = new EditBox(font, cx - 100, y, 200, 20, Component.translatable("screen.simlife.name"));
        nameBox.setMaxLength(16);
        nameBox.setHint(Component.translatable("screen.simlife.name_hint"));
        nameBox.setValue(savedName);
        nameBox.setResponder(s -> savedName = s);
        addRenderableWidget(nameBox);
        setInitialFocus(nameBox);

        colorBtn = addRenderableWidget(Button.builder(Component.empty(), b -> {
            color = (color + 1) % SimLife.COLORS.length;
            refresh();
        }).bounds(cx - 100, y + 26, 176, 20).build());

        aspBtn = addRenderableWidget(Button.builder(Component.empty(), b -> {
            aspiration = (aspiration + 1) % Aspiration.values().length;
            refresh();
        }).bounds(cx - 100, y + 52, 200, 20).build());

        t1Btn = addRenderableWidget(Button.builder(Component.empty(), b -> {
            trait1 = (trait1 + 1) % Trait.values().length;
            refresh();
        }).bounds(cx - 100, y + 78, 200, 20).build());

        t2Btn = addRenderableWidget(Button.builder(Component.empty(), b -> {
            trait2 = (trait2 + 1) % Trait.values().length;
            refresh();
        }).bounds(cx - 100, y + 104, 200, 20).build());

        okBtn = addRenderableWidget(Button.builder(Component.translatable("screen.simlife.confirm"), b -> submit())
                .bounds(cx - 100, y + 136, 200, 20).build());

        refresh();
    }

    private void refresh() {
        colorBtn.setMessage(Component.translatable("screen.simlife.outfit").append(": ")
                .append(Component.translatable("color.simlife." + color)));

        Aspiration asp = Aspiration.byIndex(aspiration);
        aspBtn.setMessage(Component.translatable("screen.simlife.aspiration").append(": ")
                .append(Component.translatable("aspiration.simlife." + asp.id())));
        aspBtn.setTooltip(Tooltip.create(Component.translatable("aspiration.simlife." + asp.id() + ".desc")));

        Trait a = Trait.byIndex(trait1), b = Trait.byIndex(trait2);
        t1Btn.setMessage(Component.translatable("screen.simlife.trait").append(" 1: ")
                .append(Component.translatable("trait.simlife." + a.id())));
        t1Btn.setTooltip(Tooltip.create(Component.translatable("trait.simlife." + a.id() + ".desc")));
        t2Btn.setMessage(Component.translatable("screen.simlife.trait").append(" 2: ")
                .append(Component.translatable("trait.simlife." + b.id())));
        t2Btn.setTooltip(Tooltip.create(Component.translatable("trait.simlife." + b.id() + ".desc")));

        okBtn.active = trait1 != trait2;
    }

    private void submit() {
        ClientPlayNetworking.send(new Net.Create(nameBox.getValue().trim(), color, aspiration, trait1, trait2));
        onClose();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        g.centeredText(font, title, width / 2, height / 2 - 108, 0xFFFFFFFF);
        int cx = width / 2;
        int y = height / 2 - 80 + 26;
        g.fill(cx + 82, y + 2, cx + 100, y + 18, 0xFF000000 | SimLife.COLORS[color]);
    }

    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public boolean isPauseScreen() { return false; }
}
