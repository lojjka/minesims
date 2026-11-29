package dev.simlife;

import dev.simlife.api.SimLifeEntrypoint;
import dev.simlife.api.SimLifeRegistry;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SimLife implements ModInitializer {
    public static final String MOD_ID = "simlife";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    /** Цвета одежды при создании персонажа. */
    public static final int[] COLORS = {0xD63031, 0xE17055, 0xFDCB6E, 0x00B894, 0x0984E3, 0x6C5CE7, 0xFD79A8, 0xDFE6E9};

    @Override
    public void onInitialize() {
        // --- пакеты ---
        PayloadTypeRegistry.clientboundPlay().register(Net.State.TYPE, Net.State.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Net.OpenCreation.TYPE, Net.OpenCreation.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Net.OpenDialogue.TYPE, Net.OpenDialogue.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Net.DialogueReply.TYPE, Net.DialogueReply.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Net.OpenBuildMenu.TYPE, Net.OpenBuildMenu.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Net.SelectBuild.TYPE, Net.SelectBuild.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Net.Create.TYPE, Net.Create.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Net.DialogueChoice.TYPE, Net.DialogueChoice.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(Net.Create.TYPE,
                (payload, ctx) -> SimManager.create(ctx.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(Net.SelectBuild.TYPE,
                (payload, ctx) -> SimManager.selectBuild(ctx.player(), payload.buildType()));
        ServerPlayNetworking.registerGlobalReceiver(Net.DialogueChoice.TYPE,
                (payload, ctx) -> SimManager.handleChoice(ctx.player(), payload));

        // --- жизненный цикл ---
        ServerLifecycleEvents.SERVER_STARTED.register(SimManager::load);
        ServerLifecycleEvents.SERVER_STARTED.register(server -> Decor.reload());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> SimManager.save());
        ServerTickEvents.END_SERVER_TICK.register(SimManager::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> SimManager.onJoin(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SimManager.onLeave(handler.getPlayer()));

        // --- блоки: туалет (котёл + присед + пустая рука), нотный блок = веселье ---
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
            if (!(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
            SimData d = SimManager.get(sp.getUUID());
            if (!d.created) return InteractionResult.PASS;
            if (SimManager.isBuildTool(sp.getMainHandItem())) {                 // Build Tool: меню, призрак, постановка
                SimManager.useBuildTool(sp, d, hit.getBlockPos());
                return InteractionResult.SUCCESS;
            }
            if (sp.getMainHandItem().is(ItemTags.SIGNS) || sp.getMainHandItem().is(ItemTags.HANGING_SIGNS)) {
                // табличка в руке: если из этого получится дом — он станет домом Сима
                SimManager.queueClaim(sp, hit.getBlockPos(), hit.getBlockPos().relative(hit.getDirection()));
                return InteractionResult.PASS;
            }
            BlockState st = level.getBlockState(hit.getBlockPos());
            if (st.is(Blocks.BELL) && d.hasHall && hit.getBlockPos().equals(new BlockPos(d.hallX, d.hallY, d.hallZ))) {
                SimManager.collectTaxes(sp, d);              // звон колокола ратуши = сбор налогов
                return InteractionResult.PASS;
            }
            if (st.is(Blocks.NOTE_BLOCK)) {
                d.add(3, 3f);
                return InteractionResult.PASS;           // нота всё равно играет
            }
            if (st.is(Blocks.CAULDRON) && sp.isShiftKeyDown() && sp.getMainHandItem().isEmpty()) {
                SimManager.useToilet(sp, d);
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });

        // --- сущности: Shift + ПКМ по жителю/игроку = разговор ---
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide() || hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }
            if (!(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
            SimData d = SimManager.get(sp.getUUID());
            if (!d.created) return InteractionResult.PASS;
            if (entity.getType() == EntityTypes.MANNEQUIN || entity.getType() == EntityTypes.VILLAGER
                    || entity.getType() == EntityTypes.WANDERING_TRADER) {
                SimManager.openDialogue(sp, d, entity);
                return InteractionResult.SUCCESS;
            }
            if (entity instanceof ServerPlayer other && other != sp) {
                SimManager.chatWithPlayer(sp, other);
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });

        // --- команды ---
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> dispatcher.register(
                Commands.literal("sim")
                        .then(Commands.literal("create").executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            ServerPlayNetworking.send(p, new Net.OpenCreation());
                            return 1;
                        }))
                        .then(Commands.literal("home").executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            SimData d = SimManager.get(p.getUUID());
                            if (!d.hasHome) {
                                p.sendSystemMessage(Component.translatable("message.simlife.no_home"));
                                return 0;
                            }
                            p.sendSystemMessage(Component.translatable("message.simlife.home_at", d.homeX, d.homeY, d.homeZ));
                            return 1;
                        }).then(Commands.literal("reset").executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            SimManager.resetHome(p);
                            p.sendSystemMessage(Component.translatable("message.simlife.home_reset"));
                            return 1;
                        })))
                        .then(Commands.literal("build").executes(ctx -> {
                            SimManager.openBuildMenu(ctx.getSource().getPlayerOrException());
                            return 1;
                        }))
                        .then(Commands.literal("tool").executes(ctx -> {
                            SimManager.showToolRecipe(ctx.getSource().getPlayerOrException());
                            return 1;
                        }))
                        .then(Commands.literal("cancel").executes(ctx -> {
                            SimManager.cancelBuild(ctx.getSource().getPlayerOrException());
                            return 1;
                        }))
                        .then(Commands.literal("autogrow").executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            SimData d = SimManager.get(p.getUUID());
                            d.autoGrow = !d.autoGrow;
                            p.sendSystemMessage(Component.translatable(d.autoGrow ? "message.simlife.autogrow_on" : "message.simlife.autogrow_off"));
                            return 1;
                        }))
                        .then(Commands.literal("tax").executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            SimManager.collectTaxes(p, SimManager.get(p.getUUID()));
                            return 1;
                        }))
                        .then(Commands.literal("taxrate").then(Commands.argument("rate", IntegerArgumentType.integer(1, 3))
                                .executes(ctx -> {
                                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                                    SimManager.setTaxRate(p, IntegerArgumentType.getInteger(ctx, "rate"));
                                    return 1;
                                })))
                        .then(Commands.literal("town").executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            SimData d = SimManager.get(p.getUUID());
                            if (!d.hasHome) {
                                p.sendSystemMessage(Component.translatable("message.simlife.no_home"));
                                return 0;
                            }
                            p.sendSystemMessage(Component.translatable("message.simlife.town_status", d.townName, d.townBuildings, d.treasury,
                                    Component.translatable("title.simlife." + Math.max(0, d.title()))));
                            return 1;
                        }))
                        .then(Commands.literal("status").executes(ctx -> {
                            ServerPlayer p = ctx.getSource().getPlayerOrException();
                            SimData d = SimManager.get(p.getUUID());
                            if (!d.created) {
                                p.sendSystemMessage(Component.translatable("message.simlife.not_created"));
                                return 0;
                            }
                            p.sendSystemMessage(Component.translatable("message.simlife.status_header", d.name,
                                    Component.translatable("mood.simlife." + SimData.moodLevel(d.mood())), d.mood()));
                            for (int i = 0; i < 6; i++) {
                                p.sendSystemMessage(Component.translatable("need.simlife." + SimData.NEEDS[i])
                                        .append(Component.literal(": " + Math.round(d.get(i)) + "%")));
                            }
                            return 1;
                        }))));

        // --- API: моды регистрируют здания, профессии и материалы ---
        for (var ep : FabricLoader.getInstance().getEntrypointContainers("simlife", SimLifeEntrypoint.class)) {
            String modId = ep.getProvider().getMetadata().getId();
            try {
                ep.getEntrypoint().register(SimLifeRegistry.INSTANCE);
                LOGGER.info("SimLife API: подключён мод {}", modId);
            } catch (Throwable t) {
                LOGGER.error("SimLife API: мод {} упал при регистрации", modId, t);
            }
        }

        LOGGER.info("SimLife загружен");
    }
}
