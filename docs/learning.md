# Learning

Pack `GLOSSARY.md`: **Learning**; decision: pack ADR-0009; ticket VexedPanda/Mc-incremental#76 (spec #74). A resource with an EMC value enters the world's Knowledge as soon as anything in the world produces it or a player holds it, with no manual Transmutation Table step. Everything goes through `learning.Learning`, which calls `emc.WorldEmc.learn`/`learnFluid`.

## Rules

- Only resources with EMC: items with a ProjectE value (`IEMCProxy.hasValue`), fluids with a fluid EMC value (`emc.FluidEmc.hasValue`). Water and bedrock are never learned.
- Items are learned the way ProjectE learns them (persistent components only); fluids as their source fluid.
- A fluid and its bucket are learned together, either way round: a known fluid makes its bucket (`Fluid.getBucket`) learned, and a known filled bucket (`BucketItem`) its fluid, each only if it has EMC itself. This also runs when the one triggering it was already known, so a world that learned one before this rule catches up the next time it is seen. Each is announced on its own. Other fluid containers (tanks, cells) don't count.
- Each newly learned resource is announced in chat to every player (`mcincremental_prestige.learning.learned`) and logged. Something already known is not announced again.
- Dimension gates don't limit Learning: holding an item is always enough (ADR-0009).

## Triggers

- **Inventory gains**, immediately: picking up an item entity (`ItemEntityPickupEvent.Post`), taking a crafting result (`PlayerEvent.ItemCraftedEvent`), taking a furnace result (`PlayerEvent.ItemSmeltedEvent`) and trading with a villager or wandering trader (`TradeWithVillagerEvent`).
- **EMC intake**: everything it converts ([`emc-intake.md`](emc-intake.md)).
- **Periodic scan**, every 30 s (`Learning.SCAN_INTERVAL_TICKS`, a constant), and once more at each Prestige, at the choice, just before the sweep (`Prestige.choose`), so machine outputs and pickups since the last scan are known in time to be credited:
  - every online player's inventory, however the items got there (commands, containers, anything without an event);
  - the item and fluid handlers of every block entity in the current Run area (`run.RunAreas.current`).
- **Not the Prestige sweep.** The sweep (and the ender chest conversion at a Prestige) takes only what the world's Knowledge already holds ([`prestige-sweep.md`](prestige-sweep.md)), so it learns nothing: an unknown block, item, fluid or entity is left where it is. `EmcCredit.creditTo` still learns what it credits, which matters only for `MissedPrestige`'s unfiltered ender chest conversion of a returning player.

## Scan bounds

- Only the current Run area's own chunks (centre ± `radiusChunks`, in the Run's dimension: `RunAreas.level`), not the sweep margin, and only chunks already loaded (`getChunkNow`): the scan never loads or generates a chunk. No Run yet: only players are scanned.
- Read only: slots and tanks are read, never extracted.
- Skipped: EMC barrels and intakes (their handlers are the world balance), and containers with an unrolled loot table (reading them would roll the loot).
- Each block entity's unsided handler is read; a block with none is read through each side's handler.

## Fluid tooltips

Fluids get the EMC lines ProjectE puts on item tooltips (`moze_intel.projecte.events.ToolTipEvent`), with ProjectE's own text, colours and lang keys, wherever players hover a fluid in EMI or in a GregTech machine GUI. 1000 mB counts as "one":

- **EMC: N**, N the fluid's EMC per 1000 mB (`emc.FluidEmc.valuePerBucket`: listed or derived).
- **Stack EMC: M**, only when the amount shown is known and isn't exactly 1000 mB: M = N × amount / 1000, rounded down. Left out when M rounds down to 0 (a few mB of a cheap fluid), since "Stack EMC: 0" would read as worthless. With ProjectE's covalence loss it shows the sell value too, as for items.
- **Learned** (yellow) or **Unlearned** (red), from the world's fluid Knowledge.
- ProjectE's client settings apply as for items: `emcToolTips` off hides everything, `shiftEmcToolTips` and `shiftLearnedToolTips` need Shift held; Learned/Unlearned needs a player.
- Fluids worth 0 (free fluids like water, unlisted fluids with no derived value) get no lines.

Which lines is `emc.FluidEmcTooltip` (pure, tested); `client.FluidEmcTooltips` turns them into text.

**Hazards.** A fluid of a GregTech material with a hazard (`hazard.FluidHazards`: nitrogen dioxide, liquid ender air, benzene...) also gets GT's own hazard lines, above the EMC lines, in the same places: the red "HAZARDOUS" line, or with Shift the condition, what causes it and what protects from it (`client.FluidHazardTooltips`, through GT's `GTUtil.appendHazardTooltips`). GT puts them on a hazardous material's items (buckets included) but not on its fluid. None when GT's `hazardsEnabled` is off.

**Sync.** The values and fluid Knowledge live on the server, so `network.FluidEmcNetwork` sends clients a `FluidEmcPayload`: the learned source fluid ids and the EMC per 1000 mB of every installed source fluid worth more than 0. It is sent whole to a joining player and to everyone after `/reload` (`OnDatapackSyncEvent`, at lowest priority, after ProjectE has rebuilt its EMC map in its own handler), and to everyone whenever `WorldEmc.learnFluid`/`forgetFluid` changes Knowledge. Players without the channel are skipped. The client keeps the latest copy in `client.ClientFluidEmc`, cleared on logout.

**Hooks.** Two client-only mixins in `mcincremental_prestige.fluid_tooltips.mixins.json`, not required, each applied only when its mod is installed (`client.FluidTooltipMixinPlugin`, checking FML's loading mod list), with `require = 0` so a changed target only loses the lines:

- EMI (`emi`): `FluidEmiStack.getTooltip()`, lines added to the list handed to `EmiTooltipComponents.appendModName`, so they sit just above the mod name. GregTech adds its fluid lines (state, temperature) at the earlier `EmiPort.getFluidRegistry()` call, so they always come first, whatever the mixin priorities. The amount is EMI's (mB; 0 in the index, so no Stack line).
- ModularUI (`modularui`, inside GregTech): `FluidSlot.addAdditionalFluidInfo`, the empty hook called after a slot's amount line, so GT tanks, hatches and boilers show the lines. Phantom slots (GT's fluid filter settings) don't call it, so they show none. GT's own recipe pages in EMI were not checked separately: fluids shown as EMI stacks get the EMI lines.

Jade is not hooked.

## Tests

`gametest.LearningGameTests`, through the world's Knowledge: pickup, crafting, the sweep learning nothing (unknown chest contents, a placed block, a dropped item and a lava source are left; the Prestige's own scan learns a Run area chest's contents, which are then swept), the scan (a chest in the Run area and not one outside it, a GT steel drum of lava but not one of water, a held item within one scan interval), a fluid and its bucket learned together either way round (including catching up when one was already known; never a water bucket through water), and a single announcement with nothing worthless learned. `WorldEmc.forget` lets a test start with a resource unknown.

`gametest.FluidHazardGameTests`: which fluids carry a hazard (nitrogen dioxide and liquid ender air do; ender air, deuterium and water don't). `gametest.FluidTooltipGameTests`: which tooltip lines a fluid gets under each ProjectE setting, the payload holding the learned fluids and only valued source fluids (and surviving encoding), a datapack sync resending it, and learning or forgetting a fluid resending it (`FluidEmcNetwork.lastBroadcast`; GameTest players have no channel). `FluidSlotHookGameTests` checks ModularUI's hook is still there. The tooltips themselves are client-only and not tested.
