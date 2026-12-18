# Mc-incremental Prestige

The Prestige mod for [Mc-incremental](https://github.com/VexedPanda/Mc-incremental), a Minecraft modpack played as an incremental game. Each Run is confined to a small Run area of an ordinary world. A Prestige ends the Run, converts everything the players built into EMC, and starts a fresh Run somewhere new. The world keeps its Knowledge and EMC balance.

NeoForge 1.21.1. It requires [ProjectE](https://www.curseforge.com/minecraft/mc-mods/projecte) and GregTech CEu.

## Features

- **Run areas:** each Run is a 3×3-chunk area (configurable) held in by the vanilla world border. Areas are far apart, never centred on an ocean, and give a safe spawn. The first Run starts when the world is created.
- **Prestige:** start it with the Prestige item (crafted from one dirt, sand or cobblestone; use it, then sneak-use it within 5 s to confirm) or `/prestige` (op). 3 Candidate areas are offered on a selection screen (see below); once one is chosen, the Prestige sweep converts everything players added to the old area, at full EMC:
  - blocks, including multiblocks;
  - machine, chest and tank contents, drained before any block is removed;
  - placed fluids, dropped items, minecarts and item frames.

  Players keep their whole inventory (main inventory, armour, offhand, crafting grid, the stack on the cursor and an open menu) and their ender chest, shulker boxes and bundles included with their contents; none of it is credited.
- **Candidate areas:** at a Prestige, every player sees a selection screen with one row of 3 cards per open Run dimension (the Overworld, then the Nether and the End once their Dimension gates are open, numbered 1-3, 4-6 and 7-9); clicking a card, or `/prestige choose <n>` (op), chooses where the next Run goes. The first choice sweeps the old Run area and starts the Run there for everyone, with the starting items. The screen's Cancel button, or `/prestige cancel` (op), cancels the Prestige instead: nothing is swept and the Run goes on. Each candidate is listed with a preview read from its pre-generated chunks: the biome at its middle, its GT ore veins (with the ores found) and its structures, on the screen and in chat. The screen closes for everyone once a choice is made or the Prestige is cancelled, and reopens if closed before. Until then every player is frozen and invulnerable, including players who join, and Prestiging again re-rolls the 3 candidates. The choice survives a restart. See [`docs/candidate-areas.md`](docs/candidate-areas.md).
- **`/unlearned`** (any player): lists what the current Run area still holds that the world's Knowledge lacks, read from its blocks as they are now, by the Candidate preview's rules: new GT ores (harvestable with a known pickaxe or GT miner) and unlearned blocks (with EMC, used by a GT recipe).
- **Dimension gates:** the Nether's gate opens once the world's Knowledge holds Obsidian and Flint and Steel; the End's once it holds an Eye of Ender, Blaze Powder and an Ender Pearl, and only after the Nether's. A gate opens once and stays open, even if Knowledge later loses an item. Each opening is announced in bold gold to everyone and earns an advancement in the **Prestige** tab ("A Fresh Start" → "The Nether Opens" → "The End Opens", one criterion per item), awarded to every player, including those who join later. Once a gate is open, Prestiges offer its dimension (closed ones show greyed out with each item ✔ or ✘). See [`docs/dimension-gates.md`](docs/dimension-gates.md).
- **Nether and End Runs:** a Run in the Nether or the End is confined by the world border, spawned on safe ground (below the Nether's roof, off lava; on End island ground, never over the void), respawned there, swept and learned in its own dimension. Nether candidates avoid lava seas and, while Blaze Powder is unlearned, one holds a fortress; End candidates lie only on the outer islands, never the dragon's island, and hold at least 25% land. See [`docs/run-dimension.md`](docs/run-dimension.md).
- **Portals do nothing during a Run:** a Run stays in its dimension, so lighting a Nether portal frame fails and no portal (Nether, End, End gateway) moves players, mobs or items; the End's exit portal rolls no credits. Prestige's own teleport still works from any dimension.
- **World-global EMC and Knowledge:** shared by every player, with no owners. Players who were offline at a Prestige's choice are moved into the new Run when they next join (they keep their inventory and ender chest); players who join before the choice are moved by it.
- **Learning:** a resource with EMC enters the world's Knowledge on its own, with no Transmutation Table step, and everyone is told in chat: when a player picks it up, crafts, smelts or trades for it, when an EMC intake or the Prestige sweep converts it, or when a scan every 30 s finds it in a player's inventory or in a container or tank in the Run area's loaded chunks. Anything with no EMC (water) is never learned. Fluids show ProjectE's item tooltip lines (EMC per 1000 mB, the shown amount's EMC, Learned/Unlearned) in EMI and GregTech machine GUIs; see [`docs/learning.md`](docs/learning.md).
- **EMC barrel:** a block linked to the world's EMC balance. It hands out one configured learned item or fluid, paid for from the balance, or a free fluid (one the fluid EMC data lists at 0, such as water), which needs no Knowledge and costs nothing, without limit; it only outputs. Pipes can pull from it, and it pushes its output into the blocks on all 6 sides every 4 ticks (a stack of the item, or as much of the fluid as they take), so it feeds GT pipes and machines, which don't pull; never into another EMC barrel or an EMC intake.
- **EMC intake:** the way into EMC. Any item or fluid with an EMC value that is piped in, or right-clicked in (a whole held stack, or a bucket emptied), is converted at its full value into the world's balance and learned. Items and fluids with no value (water) are refused and stay in the pipe. Crafted from a hopper and a redstone dust.
- **Transmutation Crafting Table's clear button:** with ProjectE Transmutation Table Overhaul installed (the Pack ships it), the **✕** that clears the crafting grid of its Transmutation Crafting Table (placed or portable) converts every real grid stack with an EMC value to EMC, exactly as if it were put in the table's learn slot: it is learned and its value goes into the world's balance. ProjectE's learn-slot rules decide what it takes and what it is worth (a damaged tool is worth less). Stacks with no EMC go back to the inventory, as before. The Overhaul's EMC placeholders (one-item stand-ins for learned resources, paid for with EMC each craft) are never credited: they just disappear, as before. Without that mod nothing changes.
- **GregTech Terminal pays from EMC:** when the Terminal auto-builds a multiblock (sneak-use on an unformed controller, survival), each missing structure block still comes from the player's inventory first (every slot, not just the first one GregTech checks), then from a linked AE2 network; a block found in neither is bought from the world's EMC balance at its EMC price, if it is learned and the balance can pay, and placed. A block that can't be placed (the player may not build there) costs nothing and isn't handed over. Chat lists what the balance paid for, and the total, beside GregTech's own placed and missing lists.
- **Starting items:** every Run, and every join, makes sure players hold the configured starting items, never a duplicate (by default a Transmutation Tablet). A player's first ones are free; a replacement is bought from the world's EMC at its EMC value, with a chat message saying what it cost (if the balance can't pay, it is still given, for the whole balance, which drops to 0).
- **Singleplayer performance:** the simulation distance is capped to the Run area.
- **GregTech EMC values:** a ProjectE EMC mapper values GT items from their GT machine recipes, recycling and decomposition included (inputs' cost, fluids at their `fluid_emc` values; an unlisted fluid, such as a molten metal, at the value its own GT recipes give it), so machines, circuits and parts can be transmuted, and the Prestige sweep converts them back into EMC. Each recipe's cost is split across all its outputs (chanced ones at their expected amount), so its outputs are worth no more than its inputs: outputs valued elsewhere keep their value and the rest goes to the outputs the recipe values, in fixed proportions found before ProjectE's mapping (see [`docs/gt-recipe-emc.md`](docs/gt-recipe-emc.md), including what still makes EMC). Leaf materials no recipe makes (sulfur, titanium, ...) still need a price in ProjectE's `custom_emc.json`. A recipe's EU and machine time are added to its cost at built-in per-tier rates (time: 4 EMC per machine-second at LV, doubling each tier), and crafting-table recipes that use a GT tool are mapped too, with the tool not consumed; a machine route cheaper than such a craft (the lathe making a rod and small dusts) then sets the price, and so does a recipe making an output for less than another route values it at (desulfurizing a fuel that a distillery prices high). ProjectE's `config/ProjectE/mapping.toml` can turn it off (`mappers.GTRecipeMapper.enabled`).

Design notes: [`docs/prestige-sweep.md`](docs/prestige-sweep.md), [`docs/candidate-areas.md`](docs/candidate-areas.md), [`docs/gt-recipe-emc.md`](docs/gt-recipe-emc.md), [`docs/emc-barrel.md`](docs/emc-barrel.md), [`docs/emc-intake.md`](docs/emc-intake.md), [`docs/learning.md`](docs/learning.md), [`docs/simulation-distance.md`](docs/simulation-distance.md), [`docs/run-dimension.md`](docs/run-dimension.md), [`docs/dimension-gates.md`](docs/dimension-gates.md). The vocabulary and design decisions live in the pack repo's `GLOSSARY.md` and `docs/adr/`.

## Configuration

| File | Key | Default | Meaning |
|---|---|---|---|
| `config/mcincremental_prestige-common.toml` | `startingItems` | `projecte:transmutation_tablet` | Items every player is given at each Run start and join. Only given to players who don't hold one. Free the first time; after that each replacement costs its EMC value from the world's balance, so one left in the Run area is swept, then bought back for what it gave |
| `config/mcincremental_prestige-common.toml` | `startingItemSubstitutes` | `projecte:transmutation_tablet=transtable_overhaul:portable_transmutation_crafting_table` | `starting_item=substitute` pairs: a player holding the substitute counts as holding the starting item, so is not given (or charged for) one |
| `<world>/serverconfig/mcincremental_prestige-server.toml` | `runArea.radiusChunks` | 1 (3×3) | Run area radius in chunks |
| | `runArea.minDistanceChunks` | 64 | Minimum distance between Run areas, and between Candidate areas |
| | `runArea.sweepMarginChunks` | 1 | Extra chunks around the area that the sweep covers |
| | `runArea.avoidOceans` | true | Skip Candidate areas centred on an ocean |

Fluid EMC values are data-driven: `data/<namespace>/fluid_emc/*.json` with `{"emc_per_1000_mb": {"minecraft:lava": 64}}`; a fluid listed at 0 (`"minecraft:water": 0`) is a free fluid, which the EMC barrel hands out for nothing.

## Building and testing

```sh
./gradlew build                 # jar in build/libs/
./gradlew runGameTestServer     # NeoForge GameTests, including a GregTech multiblock sweep
```

`runGameTestServer` first copies `src/test/config/` into `run/config/` (Pack EMC values the tests need, which only ProjectE's `custom_emc.json` can set).

Requires Java 21. ProjectE, ProjectE Transmutation Table Overhaul (dev runs and GameTests only) and the pinned GregTech jar are downloaded by the build. CI runs both commands on every push and PR.

## Releases

Run the manual **Release** workflow with a `version` (e.g. `v0.2.0`) and a `ref`. It tags the ref, builds the jar and attaches it to a GitHub release, which the pack then uses.

## License

Apache-2.0.
