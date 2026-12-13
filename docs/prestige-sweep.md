# Prestige sweep: implementation notes

Design decision: pack repo ADR-0007 (diff against a snapshot taken at Run start). Research was done against NeoForge 1.21.1 and decompiled vanilla 1.21.1.

## Run start

1. Take the chosen Candidate area ([`candidate-areas.md`](candidate-areas.md)); force-load it plus the sweep margin (server config `runArea.sweepMarginChunks`, default 1: 5×5 around the default 3×3) with a ticket.
2. Wait until the 3×3 is **ticking** (`ServerChunkCache.isPositionTicking`), not just FULL: `postProcessGeneration()` (fence shapes, spring fluid ticks) runs in `ChunkMap.prepareTickingChunk`.
3. Snapshot, then teleport the players.

## Snapshot

- Per section: `section.getStates().copy()`, encoded with `PalettedContainer.codecRW(Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, Strategy.SECTION_STATES, Blocks.AIR.defaultBlockState())` (stores names, not registry ids). Skip biomes.
- Record UUIDs of entities already in the box (chest minecarts, item frames).
- One `SavedData`, overwritten each Run start and cleared after the sweep; must survive restarts mid-Run.
- Cover the 5×5: fluids (`FlowingFluid.canSpreadTo` has no border check), explosions and thrown items can reach past the border.

## Sweep

- Per section: if palette and raw `long[]` are identical, skip.
- Otherwise compare per block; `live.getBlock() == snap.getBlock()` counts as unchanged (ignores fence connections, crop age, redstone power, leaf distance).
- Act on a changed position only if it has EMC value > 0, a block entity, or a fluid source.
- Natural changes are not changes: a position whose snapshot→live Block pair is one the world makes by itself (`sweep.NaturalChanges`: dirt↔grass/mycelium, air→snow layer or mushroom, water→ice or stone, lava→obsidian/cobblestone/basalt, cauldron filling) is skipped, so it is neither credited nor removed. Judged on the pair, not the live block, so the same block placed somewhere it couldn't have grown is still swept; a player making one of those transitions by hand loses a little EMC, never gains any.
- Value: item form first (`asItem()` / clone stack) for full value incl. hand-made GT EMC; fall back to `getDrops`. ProjectE `IEMCProxy.getValue`. Fluids: bucket value minus empty bucket per 1000 mB, or a custom map for GT fluids.
- Block entities (all in the box): drain item and fluid handlers and add their EMC. **Skip** `RandomizableContainerBlockEntity` with `getLootTable() != null` (reading would roll loot). Remove the block only if its Block differs from the snapshot. Container items (shulker boxes, bundles) are unpacked: see [Container items and leftovers](#container-items-and-leftovers).
- Removal order: drain inventories, `removeBlockEntity`, then `setBlock(AIR, UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE)` to avoid neighbour cascades and container drops.
- Entities last: every `ItemEntity` in the box, plus value-holding entities not in the snapshot's UUID list.

## Costs (synthetic benchmark)

9 chunks: copy ~0.3 ms, diff ~0.1 ms typical / ~5 ms worst; ~0.5 MB raw, est. 50–300 KB gzipped on disk.

## Later, only if profiling demands

A `LevelChunk.setBlockState` mixin setting dirty-section bits as a pre-filter, never as the source of truth.

## Implementation (#29)

- `sweep.RunSnapshots.take(server, area)`: Run start, called by `controller.Prestige.choose` (and `startFirstRun`) after `RunAreas.beginRun`. Adds a region ticket, drives chunk loading on the server thread until the area plus margin (5×5 by default) is ticking (60 s timeout), copies every section, removes the ticket. The snapshot lives in one `SavedData` (`mcincremental_prestige_run_snapshot`), saved with the vanilla section codec.
- `sweep.PrestigeSweep.sweep(server)`: phases collect → drain all block entities (#30) → value → remove → entities (#31), then clears the snapshot. Returns a `sweep.EmcCredit`; `Prestige.choose` credits it (see #30 below). It runs at the choice of the next Run's Candidate area, not at the offer, so a cancelled Prestige sweeps nothing; the next Run's start then replaces the snapshot. It sweeps the Run area plus the margin the snapshot was taken with (`RunAreaConfig.sweepMarginChunks`, default 1), in the snapshot's Run dimension: `RunSnapshots.take` snapshots the area in its own level and `RunSnapshotData` saves its dimension (`dimension`; a snapshot saved without one is of an Overworld area), so a Nether Run is snapshotted and swept in the Nether. Leftovers in other dimensions are not swept and earn no EMC.
- Fluid sources (#31): after remove, a pass over the changed positions credits each one still holding a valued fluid source (1000 mB into the EmcCredit) and removes it, e.g. lava leaked into the margin. It reads the live world, so anything an earlier phase already removed is not credited twice; since #30 the value phase already takes the valued sources it sees, so this pass is a backstop.
- Entities (#31): `RunSnapshots.take` records the UUIDs of every non-player entity in the snapshot's chunks (from `level.getAllEntities()`, while the chunks are held ticking: the level's entity getters only see accessible entity sections), saved with the snapshot. The sweep's last phase credits and discards every `ItemEntity` in those chunks, whenever it appeared; any other entity not in the UUID list whose item form (`getPickResult`; an item frame's is its framed item, so the frame is valued by type) is known has its contents (`Container` slots, armor stand equipment, else the NeoForge entity item handler) taken like a block's, then is credited at its item form and discarded if nothing is left in it and the form is worth something; an entity still holding leftovers is kept, as a block is. Players and mobs are never swept (armor stands are), nor container entities with an unrolled loot table. A container entity is emptied before `discard()`: `DISCARDED` counts as destroyed, so a chest minecart or chest boat would spill its contents.
- The entity phase holds the swept chunks ticking (`RunSnapshots.whileTicking`) so entities still in memory are visible, but entities of a chunk unloaded to disk load asynchronously and are missed by that Prestige.
- No fast path for identical sections beyond skipping all-air live sections: the per-block compare costs a few ms for 9 chunks.
- ProjectE's `OreBlacklistMapper` (on by default, a ProjectE mapping config option) sets everything in `c:ores` to 0 EMC, overriding even `/projecte setemc`, so placed ores are never swept. GT ore EMC needs that mapper turned off in the pack.

## Learned items only

Owner decision ("limit the sweep to learned items"). Anything a player held is already in the world's Knowledge (pickup, the 30 s inventory scan, [`discovery.md`](discovery.md)), so anything unknown was never the players'.

- The sweep credits and removes only what Knowledge holds (`WorldEmc.knows`, `WorldEmc.knowsFluid`), through a learned-only `EmcCredit` (`EmcCredit.learnedOnly`; `accepts`/`acceptsFluid`, and `addItem`/`addFluid` ignore the rest). Anything unknown is left exactly where it is, uncredited, so the sweep never discovers anything.
- Blocks: a changed block whose item form (`asItem()`, else its clone stack: a lava cauldron is a cauldron) is unknown is skipped, block entity and all. A block with no item form is swept only as a known valued fluid source; a position holding an unknown valued fluid source is left whatever the block.
- Contents: unknown stacks and fluids are never extracted or cleared, nor are worthless stacks. A changed, known block still holding any such leftover (or a container item holding one) is kept (not removed or credited) so it stays put.
- Entities: dropped items and entities by their item form, as since #27; an accepted entity's contents are taken one by one like a block's, and an entity left holding unknown or worthless contents is kept.
- Ender chests at a Prestige go through the same credit: unknown items stay in the ender chest, including worthless ones such as the starting tablet (nothing worthless is ever discovered). `MissedPrestige` uses an unfiltered credit, so a returning player's ender chest is converted whole, but for worthless items, and its contents discovered.
- `Prestige.choose` runs `Discovery.scan` just before the sweep, so machine outputs and inventories changed since the last periodic scan are known and credited.

## Inventories, tanks and fluids (#30)

- **EmcCredit** (`sweep.EmcCredit`): collects whole EMC (items and blocks at ProjectE's value × count) and fluid mB; `creditTo(server)` pays items through `WorldEmc.addEmc` and fluids through `WorldEmc.addFluidEmc` (exact fractions). `Prestige.choose` adds the ender chest of every player online at the choice to the sweep's EmcCredit, empties what it took (known items only, above), then credits once; `MissedPrestige` does the same for a returning player, so there is one credit path and nothing is counted twice. Players offline at the choice have their ender chest credited when they rejoin (`MissedPrestige`); a player who joins between the offer and the choice is converted at the choice with everyone else. Player inventories are kept, not credited (below).
- **Drain** (`sweep.SweptContents`), phase 2, before anything is removed: every block entity in the swept chunks, changed or not, plus every changed position without one (a lava cauldron is a fluid handler with no block entity). Only NeoForge capabilities (`Capabilities.ItemHandler.BLOCK`, `FluidHandler.BLOCK`, unsided then each side), so it covers any mod without depending on it. Per slot: `extractItem` while the credit takes the stack whole; whatever a handler won't hand out (a GT input bus or input hatch only accepts from outside, a furnace's fuel slot), and a container item the credit takes only part of, is credited and replaced by its leftover with `IItemHandlerModifiable.setStackInSlot`. Fluids with an EMC value are drained; fluids with none are left alone. What still can't be taken out is credited only if the block is removed (it goes with the block entity), counted once from the unsided handler.
- **Skipped**: `RandomizableContainerBlockEntity` with a loot table (reading it rolls the loot; the chest is kept untouched, or removed at its block value if placed during the Run) and `EmcBarrelBlockEntity` (its handlers are the world balance). Chests are read through their own block entity (`InvWrapper`), not the chest capability, which spans a double chest whose other half may be an unrolled loot chest.
- **Fluid sources**: a changed position whose fluid state is a known source with an EMC value is credited 1000 mB of it and removed (also when waterlogged into a block, which is valued too). Water (no value) is ignored and kept. Flowing fluid isn't credited.
- **GregTech** (tested against the pinned GT jar, `GregTechSweepGameTests`): a formed Electric Blast Furnace is credited whole: every casing, coil, hatch and bus at its own item EMC, plus bus and hatch contents. Removal goes block entity first, so GT's `MetaMachineBlock.onRemove` never finds the machine and drops nothing, and a controller or part unloading only invalidates the structure.
- **GT recipe in progress**: GT takes a recipe's inputs out of the machine's slots and tanks when the recipe starts and records them in the machine's `RecipeLogic` (`getConsumedInputs()`; a multiblock's on its controller), which no NeoForge capability exposes. `sweep.gt.GtRecipesInProgress` reads that record through GT's API and credits it when the sweep removes the machine, for each recipe logic that is part way through a recipe (`getLastRecipe() != null` and not idle: working, waiting, or paused). GT clears the record only when the next recipe starts, so once a recipe has finished the record is stale (its inputs became the outputs, which are credited from the output slots) and is ignored. Only called when GregTech is installed (`ModList.isLoaded("gtceu")`); every GT type stays in `sweep.gt` and `emc.gt`. The outputs of the unfinished recipe were never made and aren't credited, so the sweep returns the batch as its inputs.
- **Test EMC values**: with GT loaded, ProjectE can no longer derive some vanilla values from recipes GT replaces (a diamond block from 9 diamonds, amethyst blocks, cauldrons, minecarts, item frames, armor stands, diamond armour), so `src/test/resources/data/mcincremental_prestige/pe_custom_conversions/gametest.json` pins those, and gives the GT blocks the tests use arbitrary values. The Pack will need EMC values for such items too.

## Container items and leftovers

Owner decision ("the Prestige sweep never destroys items": converting an item to EMC is fine, destroying it uncredited is not).

- ProjectE's Container- and Bundle-Processors add a shulker box's (`container` component) or bundle's (`bundle_contents`) contents to the stack's value, but make the whole stack worth 0 if any content is worthless; and Knowledge keys on the empty container (both processors are non-persistent), so a filled one is known whatever it holds. So the sweep doesn't trust the filled stack's value: `EmcCredit.take` unpacks a container item and takes each content on its own (recursively: a shulker box in a shulker box), recording each for Discovery.
- What a credit won't take is a **leftover**: an unknown item (learned-only credit), or a worthless one (ProjectE value 0, e.g. bedrock). A leftover stays where it was. A container item holding leftovers stays in its slot holding only them (its contents rewritten, same slots), and is credited at its own empty value only once nothing is left in it.
- A block (`SweptContents`) or entity still holding a leftover is kept, not removed or credited, just as one holding unknown contents always was. Before this, worthless contents went with a removed block, and a container item with a worthless content was credited at 0 and destroyed with its contents.
- Nothing is ever taken for nothing: a worthless stack is never extracted or cleared. A machine's stuck slot is still credited and cleared if the credit takes it.
- The same `take` serves every path that converts stacks: block inventories, entities (minecarts, item frames, armour stands, entity item handlers), dropped items (a dropped item is discarded only if taken whole; else it is left holding its leftovers) and the ender chest (`EmcCredit.addAndClear`, at a Prestige and in `MissedPrestige`). `EmcCredit.addItem` (no unpacking) is left for things already gone, the inputs a GT recipe consumed.
- Other mods' item-held inventories (a taped GT crate, backpacks) aren't unpacked: they are valued as ProjectE values the stack.

## Player inventories are kept

Owner decision ("keep player inventory during prestige"), superseding #57's conversion of online inventories.

- A Prestige, and a missed one caught up on by `MissedPrestige` (on rejoin, including while Candidate areas are offered), leaves every player's inventory alone: main inventory, armour, offhand, 2x2 crafting grid, the stack on the cursor and any open menu. Nothing of it is credited. Only the ender chest is converted. An open menu stays open; once the teleport takes the player out of its reach, vanilla closes it on their next tick and hands its slots back into the kept inventory.
- What players hold is discovered by the usual Discovery triggers (pickup, the 30 s scan, and the scan a Prestige runs before its sweep); it is never credited.
- Starting items are only ever topped up (`StartingItems.topUp`, at the choice and on every join, including a catch-up), so a kept inventory never piles up duplicates.
- Starting items have their normal EMC value (the Pack gives the Transmutation Tablet its recipe value). A player's first ones are free; after that the top-up buys each replacement from the world's balance at its EMC value and tells the player what it cost, so one that was swept, converted from an ender chest, fed to an EMC intake or burnt was credited for exactly what its replacement costs, and handing them out mints nothing. If the balance can't pay, the item is still given, for the whole balance (which drops to 0), and the player is told so. A Prestige's summary shows what the sweep gained and the balance after the top-up's purchases.

## Accepted behaviours

- **A Prestige clears respawn points.** `RunAreas.teleport` resets every moved player's respawn point, so a bed or respawn anchor from an earlier Run is forgotten, and one in the new area must be set again. In an Overworld Run it is `setRespawnPosition(OVERWORLD, null, ...)`: they respawn at the new Run area's world spawn. In a Run in another dimension it is forced to the area's spawn point there (`setRespawnPosition(runDimension, spawn, 0, true, ...)`), as the world spawn is the overworld's; see [`run-dimension.md`](run-dimension.md).
- **GregTech is required** (`neoforge.mods.toml`; VexedPanda/Mc-incremental#128: it is always in the Pack, so the mod doesn't code for running without it). It is a `compileOnly` and dev-runtime dependency, not published (`localRuntime`): the Pack ships it. This replaces #30's constraint that GT be a test-only dependency. GT classes stay in the `gt` packages: `emc.gt` (the GT recipe EMC mapper, #52), `sweep.gt` (crediting a GT recipe in progress, #30) and `preview.gt` (a Candidate area's GT ores and new ores, and the GT recipe inputs that decide its undiscovered blocks). Older `ModList.isLoaded("gtceu")` guards around some of them remain.
- **Run areas fall back to ocean centres.** With `runArea.avoidOceans` on, a Candidate area is re-picked while its centre is in an ocean; if all 1000 attempts (`CandidatePicker.MAX_ATTEMPTS`) are oceans, it takes an ocean-centred area anyway and logs a warning, rather than refusing the Prestige (the spawn point gets a stone block). Nether candidates do the same with lava seas (always on, no setting; the fallback spawn is a netherrack platform).

## Restarts (#32)

- The Run area and visited record (`mcincremental_prestige_run_areas`: centres, radii and `dimensions`, a world saved before Run dimensions reading as all Overworld), the Candidate areas on offer (`mcincremental_prestige_candidate_areas`), the Run snapshot and the EMC balance are `SavedData` on the overworld; the world border is vanilla's, saved in `level.dat`. Nothing else is needed for a Run to survive a restart.
- `gametest.RunRestartGameTests.simulateRestart` stands in for a restart: `saveAllChunks` (forced), then removes every `mcincremental_prestige_*` key from the overworld's `DimensionDataStorage` cache (reflection) so the next read loads from disk, then re-applies the border from the level data. Vanilla's `readSavedData` logs and swallows load errors, so a broken `load` shows up as an empty snapshot (nothing swept), not an exception.
