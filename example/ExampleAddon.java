package com.example.addon;

import dev.simlife.api.BuildingDef;
import dev.simlife.api.Material;
import dev.simlife.api.ProfessionDef;
import dev.simlife.api.SimLifeEntrypoint;
import dev.simlife.api.SimLifeEvents;
import dev.simlife.api.SimLifeRegistry;

/** Пример мода-дополнения для SimLife. В fabric.mod.json: "entrypoints": { "simlife": ["com.example.addon.ExampleAddon"] } */
public class ExampleAddon implements SimLifeEntrypoint {
    @Override
    public void register(SimLifeRegistry r) {
        // 1) Материалы: блоки вашего мода участвуют в стоимости (каждые 10 блоков = 1 ед. со склада)
        r.registerMaterial("example:marble", Material.STONE);

        // 2) Профессия: что делает житель за рабочий цикл (~8 с). factor растёт с уровнем и счастьем.
        r.registerProfession(new ProfessionDef("example:smith", "minecraft:iron_pickaxe", (town, level, factor) -> {
            town.addStone(Math.round(2 * factor));
            if (level >= 5) town.addTreasury(1);
        }));

        // 3) Здание-работа: координаты локальные (u вправо, v к двери, h вверх), поворот автоматический
        r.registerBuilding(BuildingDef.workplace("example:smithy", 2, "example:smith", b -> {
            b.terraform(6, "minecraft:cobblestone");
            b.ring(-2, -2, 2, 2, 0, 2, "minecraft:stone_bricks");        // стены
            b.box(-2, -2, 3, 2, 2, 3, "minecraft:stone_brick_slab");     // крыша
            b.door("minecraft:oak_door");
            b.set(0, -1, 0, "minecraft:blast_furnace[facing=" + b.facing() + "]");
            b.set(-1, -1, 0, "minecraft:anvil");
            b.set(1, 0, 0, "minecraft:torch");
        }));

        // 4) Дом: по готовности в нём поселится новый житель
        r.registerBuilding(BuildingDef.house("example:villa", 3, b -> {
            b.terraform(7, "minecraft:cobblestone");
            b.ring(-3, -3, 3, 3, 0, 3, "minecraft:birch_planks");
            b.box(-3, -3, 4, 3, 3, 4, "minecraft:birch_slab");
            b.door("minecraft:birch_door");
            b.set(0, -2, 0, "minecraft:red_bed[facing=" + b.facingInward() + ",part=head]");
            b.set(0, -1, 0, "minecraft:red_bed[facing=" + b.facingInward() + ",part=foot]");
        }));

        // 5) События
        SimLifeEvents.BUILDING_COMPLETED.register((owner, buildingId, pos) -> {
            // например, выдать награду за первую кузницу
        });
    }
}
