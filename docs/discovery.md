# Discovery

Pack `GLOSSARY.md`: **Discovery**; decision: pack ADR-0009; ticket VexedPanda/Mc-incremental#76 (spec #74). A resource with an EMC value enters the world's Knowledge as soon as anything in the world produces it or a player holds it, with no manual Transmutation Table step. Everything goes through `discovery.Discovery`, which calls `emc.WorldEmc.learn`/`learnFluid`.

## Rules

- Only resources with EMC: items with a ProjectE value (`IEMCProxy.hasValue`), fluids with a fluid EMC value (`emc.FluidEmc.hasValue`). Water and bedrock are never discovered.
- Items are discovered as ProjectE learns them (persistent components only); fluids as their source fluid.
- A fluid and its bucket are discovered together, either way round: a known fluid discovers its bucket (`Fluid.getBucket`), and a known filled bucket (`BucketItem`) discovers its fluid, each only if it has EMC itself. This also runs when the one triggering it was already known, so a world that learned one before this rule catches up the next time it is seen. Each is announced on its own. Other fluid containers (tanks, cells) don't count.
- Each new discovery is announced in chat to every player (`mcincremental_prestige.discovery.discovered`) and logged. Something already known is not announced again.
- Dimension gates don't limit Discovery: holding an item is always enough (ADR-0009).

## Triggers

- **Inventory gains**, immediately: picking up an item entity (`ItemEntityPickupEvent.Post`), taking a crafting result (`PlayerEvent.ItemCraftedEvent`), taking a furnace result (`PlayerEvent.ItemSmeltedEvent`) and trading with a villager or wandering trader (`TradeWithVillagerEvent`).
- **EMC intake**: everything it converts ([`emc-intake.md`](emc-intake.md)).
- **Periodic scan**, every 30 s (`Discovery.SCAN_INTERVAL_TICKS`, a constant), and once more at each Prestige, at the choice, just before the sweep (`Prestige.choose`), so machine outputs and pickups since the last scan are known in time to be credited:
  - every online player's inventory, however the items got there (commands, containers, anything without an event);
  - the item and fluid handlers of every block entity in the current Run area (`run.RunAreas.current`).
- **Not the Prestige sweep.** The sweep (and the ender chest conversion at a Prestige) takes only what the world's Knowledge already holds ([`prestige-sweep.md`](prestige-sweep.md)), so it discovers nothing: an unknown block, item, fluid or entity is left where it is. `EmcCredit.creditTo` still discovers what it credits, which matters only for `MissedPrestige`'s unfiltered ender chest conversion of a returning player.

## Scan bounds

- Only the current Run area's own chunks (centre ± `radiusChunks`, in the Run's dimension: `RunAreas.level`), not the sweep margin, and only chunks already loaded (`getChunkNow`): the scan never loads or generates a chunk. No Run yet: only players are scanned.
- Read only: slots and tanks are read, never extracted.
- Skipped: EMC barrels and intakes (their handlers are the world balance), and containers with an unrolled loot table (reading them would roll the loot).
- Each block entity's unsided handler is read; a block with none is read through each side's handler.

## Tests

`gametest.DiscoveryGameTests`, through the world's Knowledge: pickup, crafting, the sweep discovering nothing (unknown chest contents, a placed block, a dropped item and a lava source are left; the Prestige's own scan discovers a Run area chest's contents, which are then swept), the scan (a chest in the Run area and not one outside it, a GT steel drum of lava but not one of water, a held item within one scan interval), a fluid and its bucket discovered together either way round (including catching up when one was already known; never a water bucket through water), and a single announcement with nothing worthless discovered. `WorldEmc.forget` lets a test start with a resource unknown.
