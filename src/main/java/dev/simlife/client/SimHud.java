package dev.simlife.client;

import dev.simlife.SimData;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Панель статусов слева снизу: потребности, настроение, титул и город. */
public final class SimHud {
    private SimHud() {}

    private static final int[] BAR_COLORS = {0xFFE17055, 0xFF74B9FF, 0xFF55EFC4, 0xFFFDCB6E, 0xFFFD79A8, 0xFFB2BEC3};
    private static final int[] MOOD_COLORS = {0xFFFF5555, 0xFFFFAA55, 0xFFFFFF77, 0xFF99EE77, 0xFF55FF88};

    public static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        if (!ClientSim.created) return;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;

        boolean town = ClientSim.title >= 0;
        int colW = 100, labelW = 44, barW = 50, barH = 6, row = 12;
        int panelW = colW * 2 + 4;
        int headH = 24, needsH = 3 * row, townH = town ? 46 + (ClientSim.build.isEmpty() ? 0 : 11) : 0;
        int panelH = headH + needsH + townH + 2;

        int x = 8;
        int y = mc.getWindow().getGuiScaledHeight() - panelH - 8;     // слева снизу

        g.fill(x - 4, y - 4, x + panelW, y + panelH, 0x99000000);

        // Имя + титул
        g.text(font, Component.literal(ClientSim.name), x, y, 0xFFFFFFFF);
        if (town) {
            g.text(font, Component.translatable("title.simlife." + ClientSim.title).withStyle(ChatFormatting.GOLD),
                    x + font.width(ClientSim.name) + 6, y, 0xFFFFD34D);
        }
        int level = SimData.moodLevel(ClientSim.mood);
        g.text(font, Component.translatable("mood.simlife." + level).append(" (" + ClientSim.mood + ")"),
                x, y + 11, MOOD_COLORS[level]);

        // Потребности в две колонки
        for (int i = 0; i < SimData.NEEDS.length; i++) {
            float v = ClientSim.needs[i];
            int ex = x + (i % 2) * colW;
            int ey = y + headH + (i / 2) * row;
            g.text(font, Component.translatable("need.simlife." + SimData.NEEDS[i]), ex, ey, 0xFFDDDDDD);
            int bx = ex + labelW;
            g.fill(bx, ey + 1, bx + barW, ey + 1 + barH, 0xFF2D3436);
            int fw = Math.round(barW * Math.max(0f, Math.min(100f, v)) / 100f);
            g.fill(bx, ey + 1, bx + fw, ey + 1 + barH, v < 20 ? 0xFFFF3B3B : BAR_COLORS[i]);
        }

        // Город
        if (town) {
            int ty = y + headH + needsH + 2;
            g.text(font, Component.literal(ClientSim.town), x, ty, 0xFFFFD34D);
            g.text(font, Component.translatable("hud.simlife.town", ClientSim.buildings, ClientSim.treasury, ClientSim.taxRate),
                    x, ty + 11, 0xFFBBBBBB);
            g.text(font, Component.translatable("hud.simlife.res", ClientSim.wood, ClientSim.stone, ClientSim.food),
                    x, ty + 22, 0xFFBBBBBB);
            g.text(font, Component.translatable("hud.simlife.people", ClientSim.citizens, ClientSim.employed, ClientSim.happiness),
                    x, ty + 33, 0xFFBBBBBB);
            if (!ClientSim.build.isEmpty()) {                 // идёт стройка: что, сколько готово, чего не хватает
                String[] bi = ClientSim.build.split("\\|", -1);
                MutableComponent line = Component.translatable("hud.simlife.build",
                        Component.translatable("building.simlife." + bi[0]), bi.length > 1 ? bi[1] : "0");
                boolean blocked = bi.length > 2 && !bi[2].isEmpty();
                if (blocked) line.append(Component.translatable("hud.simlife.needs",
                        Component.translatable("material.simlife." + bi[2])));
                g.text(font, line, x, ty + 44, blocked ? 0xFFFFAA55 : 0xFF99EE77);
            }
        }
    }
}
