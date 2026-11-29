# SimLife API для модов

Другие Fabric-моды могут добавлять в SimLife **здания**, **профессии** и **правила материалов**, а также слушать события.
Всё лежит в пакете `dev.simlife.api`. Пример — папка `example/`.

## Подключение
1. Добавьте в зависимости вашего мода jar SimLife (положите в `libs/`, подключите `implementation files("libs/simlife-0.1.0.jar")`; если мод не подхватывается в dev-среде, добавьте ещё `localRuntime`, смотрите документацию Loom).
2. В `fabric.mod.json` вашего мода:
```json
"entrypoints": { "simlife": ["com.example.addon.ExampleAddon"] },
"depends": { "simlife": "*" }
```
3. Реализуйте `SimLifeEntrypoint` и в `register(SimLifeRegistry r)` регистрируйте контент.

## Здания
```java
r.registerBuilding(BuildingDef.workplace("example:smithy", 2, "example:smith", b -> { ... }));
r.registerBuilding(BuildingDef.house("example:villa", 3, b -> { ... }));
r.registerBuilding(BuildingDef.decor("example:statue", 1, b -> { ... }));
```
- `id` — `мод:название` (строчные буквы, цифры, `_ . - /`). Здание сразу появляется в меню строительства (в том числе по `/sim build`).
- `half` — половина стороны основания: 2 = 5x5, 3 = 7x7 (допустимо 1–6). От него зависят расстояние между зданиями и дорожки.
- Виды: `house` — по готовности появляется житель; `workplace` — даёт работу безработному (профессия может быть вашей или встроенной: `farm`, `lumber`, `mine`, `builder`); `decor` — просто постройка.
- Чертёж рисуется в **локальных координатах**: `u` вправо, `v` к двери (стена с дверью — `v = half`), `h` вверх от пола. Поворот под взгляд игрока делает мод. Методы `BuildingBuilder`: `set`, `box`, `ring` (стены), `door(...)`, `terraform(высота, фундамент)`, `facing()` / `facingInward()` для свойств блоков.
- Блоки ставятся слоями снизу вверх. Стоимость считается автоматически: каждые 10 блоков дерева или камня = 1 ед. со склада города.

## Материалы
`r.registerMaterial("example:marble", Material.STONE)` — любой блок с id, начинающимся с префикса, считается камнем (`STONE`), деревом (`WOOD`) или бесплатным (`FREE`). Без правила материал определяется по названию (`planks`, `log`, `stone`, `brick`...), блоки со странными названиями бесплатны.

## Профессии
```java
r.registerProfession(new ProfessionDef("example:smith", "minecraft:iron_pickaxe",
        (town, level, factor) -> town.addStone(Math.round(2 * factor))));
```
Функция вызывается примерно раз в 8 секунд работы. `TownView` даёт доступ к складу (`wood/stone/food`), казне, числу жителей и счастью, а также `owner()` (игрок-владелец). Значения ограничены 0..999.

## События
`SimLifeEvents.BUILDING_COMPLETED.register((owner, buildingId, pos) -> ...)` — здание достроено.

## Названия
Подпись здания берётся из `building.<мод>.<название>` (для `example:smithy` это `building.example.smithy`), профессии — из `profession.<мод>.<название>`. Если перевода нет, показывается запасной текст из id («Smithy»).
Ошибки в вашем коде перехватываются и пишутся в лог, игру они не роняют.
