package dev.simlife.client;

import dev.simlife.Net;
import dev.simlife.SimData;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/** Диалог с жителем: выбираешь реплику — собеседник отвечает, отношения меняются. */
public class DialogueScreen extends Screen {
    public final int entityId;
    private final String typeKey;
    private final String customName;
    private final String job;
    private final int level;
    private final String status;
    private int relation;
    private int lastDelta;
    private Component reply = Component.translatable("dialogue.simlife.greeting");

    public DialogueScreen(Net.OpenDialogue o) {
        super(Component.empty());
        this.entityId = o.entityId();
        this.typeKey = o.typeKey();
        this.customName = o.customName();
        this.job = o.job();
        this.level = o.level();
        this.status = o.status();
        this.relation = o.relation();
    }

    @Override
    protected void init() {
        int cx = width / 2;
        int y = height - 110;
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            int col = i % 2, rw = i / 2;
            int bx = cx - 154 + col * 156;
            addRenderableWidget(Button.builder(Component.translatable("dialogue.simlife.choice." + i),
                            b -> ClientPlayNetworking.send(new Net.DialogueChoice(entityId, idx)))
                    .bounds(bx, y + rw * 24, 152, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("dialogue.simlife.leave"), b -> onClose())
                .bounds(cx + 2, y + 48, 152, 20).build());
    }

    public void onReply(Net.DialogueReply r) {
        this.relation = r.relation();
        this.lastDelta = r.delta();
        this.reply = Component.translatable("dialogue.simlife.reply." + r.choice()
                + (r.success() ? ".ok." : ".fail.") + r.variant());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        int cx = width / 2;
        int top = 30;

        Component who = customName.isEmpty() ? Component.translatable(typeKey) : Component.literal(customName);
        g.centeredText(font, who, cx, top, 0xFFFFFFFF);

        // Шкала отношений: от -100 до 100, ноль по центру
        int barW = 200, barX = cx - barW / 2, barY = top + 28;
        g.fill(barX - 1, barY - 1, barX + barW + 1, barY + 7, 0xFF000000);
        g.fill(barX, barY, barX + barW, barY + 6, 0xFF2D3436);
        int mid = barX + barW / 2;
        int len = Math.round(barW / 2f * Math.abs(relation) / 100f);
        if (relation >= 0) g.fill(mid, barY, mid + len, barY + 6, 0xFF55EFC4);
        else g.fill(mid - len, barY, mid, barY + 6, 0xFFFF5555);
        g.fill(mid, barY - 2, mid + 1, barY + 8, 0xFFFFFFFF);

        Component rel = Component.translatable("relation.simlife." + SimData.relationKey(relation))
                .append(" (" + relation + ")");
        g.centeredText(font, rel, cx, top + 12, 0xFFCCCCCC);
        if (lastDelta != 0) {
            g.centeredText(font, Component.literal((lastDelta > 0 ? "+" : "") + lastDelta),
                    cx, barY + 10, lastDelta > 0 ? 0xFF55FF88 : 0xFFFF5555);
        }

        // Профессия, уровень и чем занят
        if (!job.isEmpty()) {
            Component info = Component.translatable("profession.simlife." + job)
                    .append(" · ").append(Component.translatable("dialogue.simlife.level", level))
                    .append(" · ").append(Component.translatable("status.simlife." + (status.isEmpty() ? "idle" : status)));
            g.centeredText(font, info, cx, top + 48, 0xFFAAAAAA);
        }

        // Реплика собеседника
        List<FormattedCharSequence> lines = font.split(reply, 280);
        int ty = top + 64;
        for (FormattedCharSequence line : lines) {
            g.text(font, line, cx - 140, ty, 0xFFFFFFFF);
            ty += 11;
        }
    }

    @Override public boolean isPauseScreen() { return false; }
}
