package dev.simlife.api;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

/** События для других модов. */
public final class SimLifeEvents {
    private SimLifeEvents() {}

    @FunctionalInterface
    public interface BuildingCompleted {
        /** Здание достроено. buildingId — встроенный ("house", "farm", ...) или "мод:название"; pos — центр основания. */
        void onCompleted(ServerPlayer owner, String buildingId, BlockPos pos);
    }

    public static final Event<BuildingCompleted> BUILDING_COMPLETED = EventFactory.createArrayBacked(
            BuildingCompleted.class,
            listeners -> (owner, id, pos) -> {
                for (BuildingCompleted l : listeners) l.onCompleted(owner, id, pos);
            });
}
