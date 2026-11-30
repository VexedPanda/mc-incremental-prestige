# GT recipe EMC

How the GT recipe EMC mapper (`emc/gt/`) values GregTech items from GT machine recipes (pack issues #52, #58). The
vocabulary and pricing decisions live in the pack repo (`GLOSSARY.md`, `docs/pocs/poc-1.md`, "How EMC values are made").

## What a recipe contributes

- **Inputs:** the consumed items and fluids, at their expected amount (a chanced input at its chance). Non-consumed
  inputs (programmed circuits, molds, lenses, catalysts) are left out. An item that is both input and output is netted.
- **Outputs:** every item and fluid output, chanced ones at their expected amount. Fluids are valued per 1000 mB from
  `fluid_emc` values, never from buckets; free fluids (listed at 0, and unlisted water) are left out. An output stack
  carrying data components (a turbine rotor's material and durability) is valued as that exact stack, and since
  v0.11.0 (#63) its plain item is worth its cheapest such stack: ProjectE falls back to the plain item for any other
  stack (a rotor worn by one tick, scaled by durability), which a pin on it had made worth far more than a cheap rotor.
- **Every GT recipe type**, recycling and decomposition included. A recipe consuming no material (a gas collector,
  water electrolysis, the rock breaker) is mapped at its EU and machine time (v0.12.0, #63): air is worth the gas
  collector's, about 6 EMC per 1000 mB, nether air about 12 and ender air about 22. Skipped: recipes with no consumed
  input and no EU or machine time, ranged ("int provider") amounts, fluid-container ingredients, outputs matching
  several items or fluids, and per-tick contents.

## EU and machine time (#67, #71)

The pack's owner decided on #64 that time is a cost the player pays (the pack's `docs/research/time-in-emc.md`), and on
#71 that it is always counted, at rates built into the mapper (`GtRecipeEmcMapper.timeRate` and `euPrice`; there is no
config). Each GT recipe with a consumed input also costs, before the cost is split across its outputs:

- **EU:** EU per run (EU per tick, voltage × amperage, × duration in ticks) × the EU price at the recipe's tier;
- **machine time:** duration in seconds × the time rate at the recipe's tier.

The tier is the recipe's EU voltage tier (ULV when it uses no EU, such as the primitive blast furnace). The duration is
the listed one, with no overclock or parallel. Generator recipes (EU out) add neither, and a fusion recipe's start
energy isn't counted. The cost is a fake input worth it in thousandths of an EMC, so the split below treats it like any
other input.

| Tier | ULV | LV | MV | HV | EV | IV | LuV and above |
|---|---|---|---|---|---|---|---|
| Time (EMC per machine-second) | 2 | 4 | 8 | 16 | 32 | 64 | ×2 per tier (UV 512, MAX 32,768) |
| EU price (EMC per EU) | 0.006317 | 0.006317 | 0.003192 | 0.001235 | 0.0004671 | 0.0004584 | 9.765625e-05 |

**Time doubles every tier** because GT's overclock runs a recipe twice as fast per tier above its own: a recipe valued at
its own tier then earns no more per second in a faster machine than that machine's own time. **The EU price** is the
cheapest generator available by the tier, (fuel EMC + generator time × the time rate) ÷ EU made, from the pack's
`docs/research/emc-pricing/eu_price.py` (rounded down to 4 significant figures): LV and MV combustion generators on
high-octane gasoline, a large steel boiler with large steam turbines at HV, the large gas turbine on nitrobenzene at
EV, the extreme combustion engine on high-octane gasoline at IV, the large plasma turbine from LuV (no cheaper
generator is modelled above). ULV takes LV's. v0.13.0 (#63) re-took them from the Pack's v0.12.0 fuel prices: EV
and IV were the large gas turbine on butadiene at about 18 EMC per 1000 mB, which v0.12.0 re-priced, and natural gas,
which has had no value since, no longer counts as free fuel.

## Crafting with GT tools (#67)

ProjectE doesn't map crafting-table recipes that use a GT tool (the tool comes back damaged, which it can't value). With
time counted, about 1,000 of them would make items worth more than their inputs: the item's only mapped route is a timed
machine recipe, while the craft is instant. So the mapper also maps every crafting recipe with an ingredient only GT
tools match: the tool is left out (not consumed), the other ingredients are the cost (a tag as its cheapest item, as
ProjectE does), and the craft takes no time. A small tungsten fluid pipe, crafted from a tungsten plate with a wrench
and a hammer, is then worth the plate rather than an ingot extruded at HV. Skipped: special recipes, and recipes whose
other ingredients leave something behind (buckets, fluid containers).

**A cheaper machine route sets the price (#69).** A tool craft values its output in full, but a machine making it can also
make byproducts. The file craft values a rod at a whole ingot, while the lathe turns an ingot into a rod and 2 small
dusts: with the rod already worth the ingot, the lathe made half an ingot per run (RTM alloy gained about 6,100 EMC/s in
the Pack). So when a GT recipe's outputs valued elsewhere are worth more than its inputs, the ones a tool craft values
(the craft gives them their seed value; see 4 below) become the recipe's own, and share what's left once the others are
paid. The lathe then values the rod at the ingot plus its EU and time, less the 2 small dusts: about half an ingot.

## Splitting the cost across the outputs (#58)

Each recipe's input cost is split across all its outputs, so its outputs together are worth no more than its inputs.
ProjectE's mapper only knows single-output conversions and takes the cheapest route to each item, so each output gets
its own conversion costing its share of the inputs. The shares are found before ProjectE's real mapping
(`OutputShares`):

1. **Seed.** ProjectE's value generator is run privately on what every other enabled EMC mapper adds, plus each GT
   recipe giving its whole cost to its first output (the #52 mapping; recycling and decomposition recipes, and recipes
   with no guaranteed output, add nothing here). This mapping never collapses, so it is the reference the shares are
   taken from.
2. **Own outputs.** An output is the recipe's own when the recipe is what values it in the seed: the first output when
   the recipe gives it its value (or it has none), any other output when nothing else values it. Outputs valued
   elsewhere (byproducts with a value of their own) keep that value.
   **Outputs nothing else values are seeded (#63).** Chlorine is made only by electrolysis, never as a first output,
   so the seed had no value for it: nothing made from chlorine was split from the seed or checked for loops, and in
   the Pack a chloroform pinned at 283 (6 chlorine and methane cost far more) set chlorine at 93 through its
   electrolysis, in a loop through hydrochloric acid whose fixed values never settled. So before the shares are found,
   each recipe whose inputs have values gives its outputs with no value a fixed value in the seed, splitting what its
   outputs valued elsewhere leave of its cost as step 3 splits it, round after round as more inputs get values. The
   seeded outputs are then the recipe's own, like a first output it values.
   **Small and tiny dusts don't price their dust (#63).** ProjectE values a conversion's output in whole EMC, rounded
   down from 1 up, inside its solver: a tiny dust is a ninth of its dust rounded down, so 9 crafted back are worth up to
   8 less, and the solver, taking the cheapest route, walked that loop until each dust was a multiple of 36 below its
   real route (sodium hydroxide 165 to 144, Prussian blue 61,168 to 61,164), or about 8 under 36 (soda ash 34 to 8).
   So the mapper (`ReversePacking`, run first at the highest priority) wraps ProjectE's other EMC mappers and leaves
   out every conversion crafting 4 `small_<m>_dust` or 9 `tiny_<m>_dust` into `<m>_dust`, and its own GT packer
   recipes doing the same; since v0.11.0 also a GT material's small or tiny dust into its dust when that dust is a
   vanilla item (GT's material forms: 9 `tiny_blaze_dust` into blaze powder, gunpowder, sugar), which had walked blaze
   powder from 192 to 180 and gunpowder, once unpinned, from 33 to 8. Small and tiny dusts are then a quarter and a ninth of their dust, rounded down; crafting
   them back gains under 9 EMC per dust, accepted as rounding. Where that crafting is the only way to make the dust
   (U-235, whose tiny dusts enrichment makes), the seed finds the dust unvalued while its small or tiny dust has a value,
   and the conversions are put back.
   **Packing doesn't price an output (#63).** Packing and unpacking only change a material's form or quantity: a dust
   into 4 small or 9 tiny dusts and back, an ingot into nuggets or a block and back, any 9-to-1 or 4-to-1 craft with its
   reverse, GT's packer and unpacker, compressor and extractor doing the same (`Packing`: one item into one other item,
   EU and time aside, whose exact reverse also exists). So a first output whose seed value is below what the recipe gives
   it is still the recipe's own when it is cheaper only through packing: its value through every other route, into it or
   into another form of its material carried over by packing at the exact ratio (no rounding), is the recipe's. Packing
   still carries a price that another route sets, so a small dust unpacked from a dust ground from an ingot keeps that
   value. Prussian blue: its reactor (51 potassium ferrocyanide and 4000 mB of iron III chloride into 1 Prussian blue and
   24 rock salt, 61,168 a run in the Pack) gave its whole cost to Prussian blue, whose 9 tiny dusts (6,796 each, rounded
   down) packed back into a dust worth 61,164. That made Prussian blue look valued elsewhere, so the reactor was never
   split and gained the rock salt (49,148 a run); now Prussian blue takes the cost less the rock salt.
   **The main route owns the price (v0.12.0, #63 design call 1A).** An output that some recipe makes as its first
   output, giving it its whole cost (a *main route*; not a generator, whose product is its EU, not a recipe making
   tower fractions alone, not packing or unpacking, and not a route through the output's own products, such as
   magnesium from magnesium chloride, which only the titanium blast furnace makes from magnesium), is priced only by
   such routes. Anywhere else it is a byproduct, credited at its value: it is
   never the recipe's own once it has a value and never seeded from what's left of a cost; only a decomposition that
   would gain shares its cost with it by amount (step 4, v0.13.0). The main product takes the cost less those credits. So a compound costs at least its elements,
   and breaking it down only loses time: hydrochloric acid is made from hydrogen and chlorine, and electrolysing it
   back no longer gains. Hydrogen's main routes include water electrolysis (its EU and time less the oxygen), oxygen's
   none but a plasma generator, so oxygen is a byproduct with no main route: a main route making such a byproduct
   seeds it with its part of the cost by amount alongside the main product (air separation gives nitrogen and oxygen
   the same per 1000 mB), never with what's left once the main product is paid elsewhere (ethylene from glycerol left
   oxygen 0.37 per 1000 mB). Main routes seed before decompositions do, and such a byproduct then counts as having
   those main routes (a compound's electrolysis no longer prices oxygen). Outputs with no main route at all (chlorine,
   made only by electrolysis) are still seeded and priced from what their recipes leave of their cost. The main
   product takes the cost less its byproducts' credits even when another route values it for less than the recipe's
   whole cost, whenever the recipe would otherwise gain (pyrolysing coal blocks: the coke takes what the creosote
   leaves). While the seed is made, generators value nothing (a plasma generator gave oxygen oxygen plasma's price).
   Decomposing a raw material priced below its elements' main routes (biotite, potassium feldspar, basalt, salt,
   clay) gained in v0.12.0, as a decomposition didn't lower what has a main route. Since v0.13.0 (#63, ADR-0010) a
   decomposition is a real route to its elements, held as a whole: when its outputs would be worth more than its cost,
   it splits the cost by amount like a tower (step 4). Pricing the minerals at their element content has no solution
   (the EBF makes silicon from silicon dioxide for 92 more than the feed, and electrolysis yields that silicon plus
   oxygen for 23, so silicon dioxide would have to rise without end), and would put basalt or andesite above the rock
   breaker.
   **Distillation towers split by amount (v0.12.0, #63 design call 2A).** GT generates a distillery recipe for each
   tower fraction at the tower's ratio, voiding the rest; each gave its whole feed to its one fraction, so every
   fraction was worth about the whole feed (octane 12,596 per 1000 mB from a cracked light fuel) and the tower's
   outputs summed to several times its cost. Those recipes (inputs in a tower's proportion, outputs a subset of the
   tower's at no better ratio) are left out of the seed and only cap their fraction at the whole feed. A tower owns all
   its unpinned fractions, with fixed values: every fraction costs the same per unit (1 item = 1000 mB), except one
   another route makes for less, which keeps that value, and the price per unit is found again without it; together
   they are worth the tower's inputs. Each pass recomputes this, halfway from the previous values. A tower's chanced
   output that has a main route is a leftover, never the tower's (v0.13.0): it is credited at its value. Distilling
   liquid ender air made ender pearl dust (10%) at the tower's 182 a unit, above its mixer route's 41; electrolysing
   that dust then gained about 1,965 a run.
3. **Shares.** The own outputs share what's left of the cost once the other outputs are paid at their values, in
   proportion to their values (an own output with no value weighs the average per unit of the others). The lathe
   turning a tungsten ingot into a rod and 2 small dusts: the small dusts are valued elsewhere (a quarter ingot each),
   so the rod gets the other half.
4. **Gaining recipes.** When the outputs valued elsewhere are already worth more than the inputs, a decomposition
   shares its cost by amount (v0.13.0, #63, ADR-0010), as a distillation tower does: every output costs the same per
   unit (1 item = 1000 mB), except one another route makes for less, which keeps that value, so together they add up to
   its inputs (3 potash electrolysed into 2 potassium: potassium can't be worth more than 1.5 potash). Outputs with a
   main route are included: a decomposition is a real route to its elements, and the cheapest route sets a price.
   Each pass re-checks every decomposition, so one that only starts gaining once its inputs fall is split too.
   Outputs pinned at a fixed value (custom EMC values, ProjectE's defaults and the tags they pin, listed fluids) can't
   be lowered: they take their value first, and when they alone are worth more than the inputs nothing is lowered
   (only re-pricing fixes that). Nor can an output that the recipe pricing the decomposition's input consumes, when
   that input is itself priced by recipes: the decomposition undoes that recipe, and lowering it walks the loop down
   (hypochlorous acid, made from chlorine, electrolysed into chlorine and hydrogen, pulled chlorine to 0; hydrochloric
   acid). Only a recipe making the input for about its price (its cost less its other outputs, per unit, within 5% of
   the input's value) counts (v0.13.1, #63): ammonia is priced from fermented biomass, far below its synthesis from
   nitrogen and hydrogen, so electrolysing it is a real cheaper route to them and shares its cost by amount (in the
   Pack it gained 19 a run, as nitrogen and hydrogen were credited at their air separation and electrolysis values). A pinned input can't walk down, so electrolysing pinned silicon dioxide or salt does lower silicon, oxygen
   and sodium (in the Pack, sodium 354 to 65 and silicon 127 to 16). Until v0.12.0 such a decomposition lowered the
   largest outputs in proportion to their values, never one with a main route, so biotite, basalt, potassium
   feldspar, salt and clay electrolysis gained up to 2,144 a run in the Pack.
   In any other gaining recipe whose first output is guaranteed (not recycling), or (v0.11.0, #63) that has only
   chanced outputs and is neither recycling nor decomposition, two kinds of output are lowered, becoming its own:
   - outputs valued by a GT tool craft (#69): an instant craft ignores the byproducts a machine makes, so the machine's
     price is the fair one;
   - outputs worth more on their own than the recipe's whole cost (#83), and then (#63) the next most valuable ones,
     largest first, until the rest are worth less than the inputs: the recipe is a cheaper route to them. Outputs with
     no seed value are left out, and if the rest can't be brought under the inputs (pinned outputs worth more),
     nothing is lowered.
     Desulfurizing 8000 mB of sulfuric heavy fuel makes 8000 mB of heavy fuel and 1000 mB of hydrogen sulfide; in the
     Pack a distillery valued heavy fuel at 59,101 per 1000 mB, giving the whole cost of a cracked light fuel to the
     150 mB of heavy fuel in it, so desulfurizing gained about 470,000 EMC a run. Heavy fuel now takes the
     desulfurization's cost less the hydrogen sulfide. Distilling liquid ender air (IV) makes 50 B of deuterium and 10
     B of tritium, which the slow centrifuge chain valued at 1,563 and 8,880 per bucket in the Pack: tritium alone
     (88,800) was worth more than the tower's whole cost (83,355), but the other outputs were still worth more than
     it, so until #63 nothing was lowered and the tower gained about 145,000 EMC a run. Now tritium and deuterium both
     become its own and share what the rest leave of the cost (GameTest prices: 1,187 and 209 per bucket).
     Centrifuging ash (#63) has only chanced outputs; its 15% of magnesia was worth 20,441 a dust in the Pack (from
     magnesite, at its rarity price) against the recipe's 95, so it gained about 3,000 a run until magnesia became its own.

   The rest is left as #52 had it (its first output takes the whole cost when it is that output's route): lowering
   byproducts valued by other recipes carries through to everything made from them. In the GameTest prices, lowering
   every gaining recipe's outputs halved the macerators and sent copper dust from 108 to 8 EMC (cheap inputs such as
   clay, lava or netherrack whose byproducts are priced as rare materials); lowering them until the rest is worth less
   than the inputs, largest first, still pulled the oil chain to 0 (two fractions of oil each worth half the gain) and
   lowered copper and gold through recycling. Lowering only outputs worth more than the whole cost, and never in
   recycling, keeps the macerators and circuits within 3-22% of their old values. On #63 ("2a") lowering largest first
   whenever the rest are worth more than the inputs was tried again: in the GameTest prices it fired on about 45 more
   recipes (oil, cracked fuel and refinery gas distillations, pyrolyse ovens, Prussian blue, epoxy, polydimethylsiloxane,
   netherrack) and pulled heavy and light fuel to 0, sulfuric heavy fuel with them, naphtha from 290 to 30 and copper
   dust from 108 to 72. So the rule still starts only from an output worth more than the whole cost; going on to the
   next largest from there changes only the liquid ender air distillation in the GameTest prices.
5. **Fixed proportions, and no loops.** The shares never change within ProjectE's mapping: taking them from the values
   being computed would let them feed on themselves. A share that lowers an output is still dangerous when that output
   leads back to one of the recipe's inputs: ProjectE walks the loop again and again and pulls everything on it to 0
   (an EBF making an ingot plus ash from a dust, the ingot macerated back into dust). So when an own output leads back
   to an input (through conversions within 5% of the seed's values), or the share takes away more than 5% of the
   cost, the output gets a fixed value (a conversion from a fake 1-EMC node) instead of a fraction of the inputs. Fixed
   values are recomputed from more private passes (each halfway to the new value, so they settle): at least 4, then
   until none moves by more than 0.05% (or 1 EMC), at most 16. Every other share is a fixed fraction of the inputs, so
   the output follows the inputs' values.
6. **What the seed can't see (#83).** The passes also re-check what the seed decided:
   - A share is a fixed fraction of the cost, while an output valued elsewhere keeps its value. When the inputs end up
     cheaper than in the seed (propene falls from about 20,000 to 4,500 per 1000 mB once its own recipes are split),
     that output (hydrochloric acid, hydrogen sulfide) is worth a larger part of the cost and the recipe gains. Shares
     are not refreshed from the passes (in the GameTest that pulled sulfuric fuels to under 1 EMC and benzene down 30
     times); instead, a recipe whose outputs would make more than 0.1% over its cost at a pass's values gets fixed
     values from that pass.
   - A recipe whose inputs have no value in the seed (they are only made as outputs the seed doesn't split, such as
     uranium 235) is split from the first pass that values them, with fixed values. The uranium 235 lathe gained about
     248,000 EMC a run in the GameTest: the file craft values the rod at a whole ingot, and the lathe was never split.
   - A main route the seed left with the first-output conversion, because another route valued its main product for
     less there, is split from the first pass in which it is what values that product (v0.13.0, #63): the main product
     then takes the cost less its byproducts' credits. Electrolysing enriched uranium hexafluoride into uranium-235 and
     6000 mB of fluorine was such a route: in the seed the enriched fraction carried the whole centrifuge's cost and
     fusion valued uranium-235 for less, but once the centrifuge was split by amount the electrolysis became the
     cheapest route and still gave the dust its whole cost, gaining the fluorine (1,127 a run in the Pack).

The private passes take about 7-10 s on top of the mapping itself (2-3 s before #83, with 4 passes); ProjectE's exploit warnings are silenced for them.

## What still makes EMC

The GameTest `noSplitGtRecipeMakesMoreEmcThanItConsumes` sweeps every GT recipe (the rule of the pack's
`docs/research/emc-pricing/audit.py`, with each recipe's EU and machine time added to its inputs) and fails if a recipe
split by share makes EMC. It logs the worst offenders of each kind of recipe that can still gain (GameTest prices: 0
split by share, 0 split with fixed values, 103 with pinned outputs, 341 others; before #83: 0, 5 split by share whose
inputs fell since the seed, 25, 77 and 198):

- **Split with fixed values** (loops, lathes of alloys, alloy decompositions): a fixed value can lag behind inputs that
  drop in the same mapping when its passes don't settle.
- **Pinned outputs worth more than the inputs** (ender pearl electrolysis into pinned elements, gold pipes arc-smelted
  into pinned gold ingots once their gold is cheap): only re-pricing fixes these.
- **Outputs valued elsewhere worth more than the inputs**, none of them on its own worth the whole cost (not
  decompositions; see 4 above), recycling (machines macerated or arc-smelted into more than they cost), and recipes
  whose inputs never get a value.

The sweep allows 2 EMC or 0.5% of the inputs for rounding.

## Tests

`src/test/.../GtRecipeEmcGameTests.java`, with EU and machine time always counted: the macerator tiers and circuits stay
within the research's bounds; the built-in time rate doubles every tier (ULV 2, LV 4, MAX 32,768) and the EU price is
the pack's per tier; an LV and an HV recipe total materials + EU × price + seconds × rate; the lathe and a decomposition
(potash) are worth no more than their inputs plus EU and time; a tool craft (the small tungsten fluid pipe) caps its
output, and the lathe sets the RTM alloy, tungsten steel and uranium 235 rods' values below their file crafts' (rod + 2
small dusts ≤ ingot + EU + time); desulfurizing heavy fuel, light fuel and naphtha makes no more than it costs; the Prussian blue reactor values Prussian
blue at its cost less the rock salt, although its tiny dusts pack back into a dust for less (its inputs at the Pack's
values in the test prices); fluids use their explicit values (plus EU and time), unlisted fluids take their derived value; a RAM wafer costs its
cheapest engraving's wafer (a phosphorus wafer makes 4) plus EU and time, with the lens not counted;
and the sweep above. Since v0.12.0 (#63): air is worth the gas collector's EU and time (about 6 per 1000 mB);
hydrogen is worth its cheaper main route (water electrolysis or reforming methane), and oxygen and nitrogen about air
separation by amount; electrolysing hydrochloric acid or chloroform makes no EMC; and distilling oil prices its four
fractions per unit, together worth the tower's inputs. The test fluids no longer list the gases. Since v0.13.0 (#63,
#101): electrolysing salt, silicon dioxide, potassium feldspar or ender pearl dust makes no EMC, and ender pearl dust
is worth no more than its mixer route; electrolysing enriched uranium hexafluoride (listed in the test fluids at the
Pack's value) makes no EMC, the uranium-235 taking the cost less the fluorine; and 4 clay dust are worth no more than
macerating a clay block.
