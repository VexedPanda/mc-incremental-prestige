package io.github.vexedpanda.mcincremental.prestige.sweep;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WeatheringCopper;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block changes the world makes on its own during a Run, which the Prestige sweep leaves alone: not credited, not
 * removed and not discovered (ADR-0007). Judged by what the position held at Run start and what it holds now, so the
 * same block placed by a player somewhere it couldn't have appeared (grass on air, obsidian on stone) is still swept.
 * The test for an entry: could it happen in an area no player touched? So trees are not here (saplings don't plant
 * themselves), nor crops on farmland.
 *
 * <p>Taken from vanilla 1.21.1:
 * <ul>
 *   <li>{@code SpreadingSnowyDirtBlock}: grass and mycelium spread onto dirt only, and turn back into dirt when covered;
 *       farmland dries back into dirt;
 *   <li>{@code MushroomBlock}: mushrooms spread into empty (air) positions;
 *   <li>{@code ServerLevel.tickPrecipitation}: snow layers form in air, water sources freeze into ice, and cauldrons
 *       fill with rain or powder snow; {@code PointedDripstoneBlock}: cauldrons under dripstone fill with water or lava;
 *   <li>{@code LiquidBlock.shouldSpreadLiquid} and {@code LavaFluid.spreadTo}: lava touching water becomes obsidian
 *       (a source), cobblestone (flowing) or basalt (over soul soil, by blue ice), and lava flowing down into water
 *       turns the water into stone;
 *   <li>growing plants ({@link #FAMILIES}): a plant grows into air or water, and its tip changes Block as it grows (kelp
 *       into kelp plant, a vine head into its body, a bamboo sapling into bamboo, an amethyst bud into the next size);
 *   <li>{@code WeatheringCopper}: copper oxidises one stage at a time (trial chambers);
 *   <li>{@code SculkSpreader}: sculk and sculk veins spread over other blocks (ancient cities);
 *   <li>{@code CoralBlock}, {@code CoralPlantBlock}, {@code CoralFanBlock}: coral out of water dies;
 *   <li>{@code InfestedBlock}: a silverfish leaving its block leaves the plain block.
 * </ul>
 * A player can make the same transitions (dig dirt and place grass, pour water on a lava pool, plant sugar cane on air);
 * those are lost too. That only ever costs a little EMC, never mints any. Natural growth that doesn't replace a block's
 * original Block (crop age, snow layers thickening) is already unchanged. Lava flowing into air and hardening there is
 * indistinguishable from building and stays swept.
 */
final class NaturalChanges {
    /**
     * Plants that grow by placing more of themselves: from air, water or any member, a position may become any member.
     */
    private static final List<Set<Block>> FAMILIES = List.of(
            Set.of(Blocks.VINE),
            Set.of(Blocks.CAVE_VINES, Blocks.CAVE_VINES_PLANT),
            Set.of(Blocks.WEEPING_VINES, Blocks.WEEPING_VINES_PLANT),
            Set.of(Blocks.TWISTING_VINES, Blocks.TWISTING_VINES_PLANT),
            Set.of(Blocks.KELP, Blocks.KELP_PLANT),
            Set.of(Blocks.SUGAR_CANE),
            Set.of(Blocks.CACTUS),
            Set.of(Blocks.BAMBOO_SAPLING, Blocks.BAMBOO),
            Set.of(Blocks.CHORUS_PLANT, Blocks.CHORUS_FLOWER),
            Set.of(Blocks.POINTED_DRIPSTONE),
            Set.of(Blocks.SMALL_AMETHYST_BUD, Blocks.MEDIUM_AMETHYST_BUD, Blocks.LARGE_AMETHYST_BUD,
                    Blocks.AMETHYST_CLUSTER));
    /** What a sculk catalyst spreads: it may replace anything. */
    private static final Set<Block> SCULK = Set.of(Blocks.SCULK, Blocks.SCULK_VEIN);
    private static final Map<Block, Set<Block>> TRANSITIONS = transitions();

    private NaturalChanges() {}

    /** Whether the world could have turned {@code was} (at Run start) into {@code now} by itself. */
    static boolean isNatural(BlockState was, BlockState now) {
        Block from = was.isAir() ? Blocks.AIR : was.getBlock(); // cave air and void air too
        Block to = now.getBlock();
        if (SCULK.contains(to)) return true;
        Set<Block> natural = TRANSITIONS.get(from);
        if (natural != null && natural.contains(to)) return true;
        return oxidisesInto(from, to);
    }

    /** Whether copper {@code from} becomes {@code to} after one or more oxidation stages. */
    private static boolean oxidisesInto(Block from, Block to) {
        Optional<Block> next = WeatheringCopper.getNext(from);
        while (next.isPresent()) {
            if (next.get() == to) return true;
            next = WeatheringCopper.getNext(next.get());
        }
        return false;
    }

    private static Map<Block, Set<Block>> transitions() {
        Map<Block, Set<Block>> map = new HashMap<>();
        add(map, Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.MYCELIUM);
        add(map, Blocks.GRASS_BLOCK, Blocks.DIRT);
        add(map, Blocks.MYCELIUM, Blocks.DIRT);
        add(map, Blocks.FARMLAND, Blocks.DIRT);
        add(map, Blocks.AIR, Blocks.SNOW, Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM);
        add(map, Blocks.WATER, Blocks.ICE, Blocks.STONE);
        add(map, Blocks.LAVA, Blocks.OBSIDIAN, Blocks.COBBLESTONE, Blocks.BASALT);
        add(map, Blocks.CAULDRON, Blocks.WATER_CAULDRON, Blocks.LAVA_CAULDRON, Blocks.POWDER_SNOW_CAULDRON);
        for (Set<Block> family : FAMILIES) {
            Block[] members = family.toArray(Block[]::new);
            add(map, Blocks.AIR, members);
            add(map, Blocks.WATER, members);
            for (Block member : members) add(map, member, members);
        }
        add(map, Blocks.TUBE_CORAL_BLOCK, Blocks.DEAD_TUBE_CORAL_BLOCK);
        add(map, Blocks.BRAIN_CORAL_BLOCK, Blocks.DEAD_BRAIN_CORAL_BLOCK);
        add(map, Blocks.BUBBLE_CORAL_BLOCK, Blocks.DEAD_BUBBLE_CORAL_BLOCK);
        add(map, Blocks.FIRE_CORAL_BLOCK, Blocks.DEAD_FIRE_CORAL_BLOCK);
        add(map, Blocks.HORN_CORAL_BLOCK, Blocks.DEAD_HORN_CORAL_BLOCK);
        add(map, Blocks.TUBE_CORAL, Blocks.DEAD_TUBE_CORAL);
        add(map, Blocks.BRAIN_CORAL, Blocks.DEAD_BRAIN_CORAL);
        add(map, Blocks.BUBBLE_CORAL, Blocks.DEAD_BUBBLE_CORAL);
        add(map, Blocks.FIRE_CORAL, Blocks.DEAD_FIRE_CORAL);
        add(map, Blocks.HORN_CORAL, Blocks.DEAD_HORN_CORAL);
        add(map, Blocks.TUBE_CORAL_FAN, Blocks.DEAD_TUBE_CORAL_FAN);
        add(map, Blocks.BRAIN_CORAL_FAN, Blocks.DEAD_BRAIN_CORAL_FAN);
        add(map, Blocks.BUBBLE_CORAL_FAN, Blocks.DEAD_BUBBLE_CORAL_FAN);
        add(map, Blocks.FIRE_CORAL_FAN, Blocks.DEAD_FIRE_CORAL_FAN);
        add(map, Blocks.HORN_CORAL_FAN, Blocks.DEAD_HORN_CORAL_FAN);
        add(map, Blocks.TUBE_CORAL_WALL_FAN, Blocks.DEAD_TUBE_CORAL_WALL_FAN);
        add(map, Blocks.BRAIN_CORAL_WALL_FAN, Blocks.DEAD_BRAIN_CORAL_WALL_FAN);
        add(map, Blocks.BUBBLE_CORAL_WALL_FAN, Blocks.DEAD_BUBBLE_CORAL_WALL_FAN);
        add(map, Blocks.FIRE_CORAL_WALL_FAN, Blocks.DEAD_FIRE_CORAL_WALL_FAN);
        add(map, Blocks.HORN_CORAL_WALL_FAN, Blocks.DEAD_HORN_CORAL_WALL_FAN);
        add(map, Blocks.INFESTED_STONE, Blocks.STONE);
        add(map, Blocks.INFESTED_COBBLESTONE, Blocks.COBBLESTONE);
        add(map, Blocks.INFESTED_STONE_BRICKS, Blocks.STONE_BRICKS);
        add(map, Blocks.INFESTED_MOSSY_STONE_BRICKS, Blocks.MOSSY_STONE_BRICKS);
        add(map, Blocks.INFESTED_CRACKED_STONE_BRICKS, Blocks.CRACKED_STONE_BRICKS);
        add(map, Blocks.INFESTED_CHISELED_STONE_BRICKS, Blocks.CHISELED_STONE_BRICKS);
        add(map, Blocks.INFESTED_DEEPSLATE, Blocks.DEEPSLATE);
        Map<Block, Set<Block>> frozen = new HashMap<>();
        map.forEach((from, to) -> frozen.put(from, Set.copyOf(to)));
        return Map.copyOf(frozen);
    }

    private static void add(Map<Block, Set<Block>> map, Block from, Block... to) {
        map.computeIfAbsent(from, b -> new HashSet<>()).addAll(List.of(to));
    }
}
