package dev.simlife.client;

import dev.simlife.Net;
import dev.simlife.SimLife;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.resources.Identifier;

public class SimLifeClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(Net.State.TYPE,
                (payload, ctx) -> ClientSim.apply(payload));

        ClientPlayNetworking.registerGlobalReceiver(Net.OpenCreation.TYPE,
                (payload, ctx) -> ctx.client().gui.setScreen(new CreationScreen()));

        ClientPlayNetworking.registerGlobalReceiver(Net.OpenDialogue.TYPE,
                (payload, ctx) -> ctx.client().gui.setScreen(new DialogueScreen(payload)));

        ClientPlayNetworking.registerGlobalReceiver(Net.DialogueReply.TYPE, (payload, ctx) -> {
            if (ctx.client().gui.screen() instanceof DialogueScreen ds && ds.entityId == payload.entityId()) {
                ds.onReply(payload);
            }
        });

        ClientPlayNetworking.registerGlobalReceiver(Net.OpenBuildMenu.TYPE,
                (payload, ctx) -> ctx.client().gui.setScreen(new BuildScreen(payload.data())));

        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(SimLife.MOD_ID, "needs"), SimHud::render);

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientSim.created = false);
    }
}
