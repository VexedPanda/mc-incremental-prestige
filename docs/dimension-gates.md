# Dimension gates

Pack `GLOSSARY.md`: **Dimension gate**, **Run dimension**; decision: pack ADR-0008; spec VexedPanda/Mc-incremental#123, slice 1. A Run dimension other than the Overworld can be picked for a Run once its gate has opened. A gate opens the first time the world's Knowledge holds everything it needs, and then stays open for good. Nether Runs are offered once the Nether's gate is open (slice 2) and End Runs once the End's is (slice 3, [`run-dimension.md`](run-dimension.md)). Everything is in `gate/`.

## Gates

| Dimension | Knowledge must hold | Also needs |
|---|---|---|
| The Nether | Obsidian, Flint and Steel | |
| The End | Eye of Ender, Blaze Powder, Ender Pearl | the Nether's gate open |

- The requirements are data in one place: `DimensionGates.NETHER`/`END` (`DimensionGate` records), checked in `DimensionGates.GATES` order so one check can open the Nether's gate and then the End's.
- A requirement matches by item, whatever its components: a damaged Flint and Steel counts.
- The End's gate never opens before the Nether's, so a traded Ender Pearl can't skip the Nether.
- API: `DimensionGates.isOpen(server, dimension)` (the Overworld is always open), `offersRuns(server, dimension)` (open and its Runs implemented: what a Prestige offers candidates in), `isLatched(server, item)`, `gate(dimension)`, `RUN_DIMENSIONS` (Overworld, Nether, End: the order a Prestige offers and numbers them).
- **At Prestige:** a closed gate's dimension is shown greyed out beside the candidates, on the screen and in chat, with each required item marked ✔ (latched) or ✘ ([`candidate-areas.md`](candidate-areas.md)).

## Latching

- Each requirement is latched the first time Knowledge holds it, and each gate when it opens, in `DimensionGateData` (overworld saved data, `mcincremental_prestige_dimension_gates`).
- Neither is ever re-derived from Knowledge, which can shrink: `WorldEmc` mirrors ProjectE-side removals (`/projecte knowledge clear`), and `WorldEmc.forget` exists. An open gate stays open and a latched requirement stays latched.
- End requirements latch even while the Nether's gate is closed; the End's gate opens as soon as the Nether's does.
- **Check points:** `WorldEmc` calls `DimensionGates.knowledgeGrew` after every successful `learn` (Discovery, `EmcCredit`) and whenever its per-tick read-back of ProjectE-side changes adds Knowledge. `ServerStartedEvent` checks once, so a world that already passes a gate when this update arrives opens it on its first start, with the normal announcement and advancements.

## Advancements

A **Prestige** tab (`data/mcincremental_prestige/advancement/prestige/`): "A Fresh Start" (`root`, the Prestige item, a task) → "The Nether Opens" (`nether`, netherrack, a goal) → "The End Opens" (`end`, end stone, a goal).

- Every criterion is `minecraft:impossible`, awarded from code with `PlayerAdvancements.award`, which is idempotent. Each gate advancement has one criterion per required item (named after the item, e.g. `flint_and_steel`), so the screen shows 1/2 or 2/3, and its description lists the items.
- A gate's criteria are only awarded once any gate it depends on has opened, so "The End Opens" completes exactly when the End's gate opens, never early from three latched items with the Nether closed.
- `announce_to_chat` is false (the gate announcement replaces "X has made the advancement" for every player); `show_toast` is true.
- **Online players** get each criterion as soon as its requirement latches, and "A Fresh Start" when a Run starts (`Prestige.startRun`, the first Run included).
- **Late joiners:** on `PlayerEvent.PlayerLoggedInEvent` (once per login, not per dimension change), `PrestigeAdvancements.catchUp` awards everything the world has: "A Fresh Start" once it has had a Run (`RunAreas.runNumber > 0`), and every latched requirement.

## Announcement

- When a gate opens, every player in any level gets one bold gold chat message, the same all-players loop as Discovery's, and the opening is logged.
- The text comes from lang keys `mcincremental_prestige.gate.opened.<namespace>.<dimension>`, with a `.later_update` variant ("The Nether's Dimension gate has opened! Nether Runs arrive in a later update.") used while the gate's `runsAvailable` flag is off. Slice 2 turned it on for the Nether ("Pick the Nether at your next Prestige.") and slice 3 for the End ("Pick the End at your next Prestige."), so both `.later_update` keys are now unused.
- A late joiner gets a personal version (`mcincremental_prestige.gate.opened_while_away.…`) only when a login award actually completes the gate advancement for them (its progress before and after), so once, not on every login. Players online at the opening get only the server-wide message.

## Tests

`gametest.DimensionGateGameTests`, each in its own batch with every gate closed on a Knowledge it sets (then both put back): the Nether's gate opens exactly when both items are known, with the obsidian criterion at 1/2 first and one announcement; the End's items latch but its gate and advancement wait for the Nether's, then both open in one check, announced in order, the End's with its "pick it at your next Prestige" text, and the open End is offered; an open gate survives `WorldEmc.forget` and a save/load round trip, and relearning doesn't announce again; a late player gets the advancements and one personal message on login, and none on a later login; a world already past a gate opens it on the start check; "A Fresh Start" is awarded on login only once the world has had a Run, and to everyone online when a Run starts; the three advancements load with one criterion per item, parented root → Nether → End.
