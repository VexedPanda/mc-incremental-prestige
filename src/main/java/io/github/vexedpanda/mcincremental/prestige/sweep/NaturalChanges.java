package io.github.vexedpanda.mcincremental.prestige.sweep;

import java.util.Map;
import java.util.Set;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block changes the world makes on its own during a Run, which the Prestige sweep leaves alone: not credited, not
 * removed and not discovered (ADR-0007). Judged by what the position held at Run start and what it holds now, so the
 * same block placed by a player somewhere it couldn't have grown (grass on air, obsidian on stone) is still swept.
 *
 * <p>Taken from vanilla 1.21.1:
 * <ul>
 *   <li>{@code SpreadingSnowyDirtBlock.randomTick}: grass and mycelium spread onto dirt only, and turn back into dirt
 *       when covered;
 *   <li>{@code MushroomBlock.randomTick}: mushrooms spread into empty (air) positions;
 *   <li>{@code ServerLevel.tickPrecipitation}: snow layers form in air, water sources freeze into ice, and cauldrons
 *       fill with rain or powder snow; {@code PointedDripstoneBlock}: cauldrons under dripstone fill with water or lava;
 *   <li>{@code LiquidBlock.shouldSpreadLiquid} and {@code LavaFluid.spreadTo}: lava touching water becomes obsidian
 *       (a source), cobblestone (flowing) or basalt (over soul soil, by blue ice), and lava flowing down into water
 *       turns the water into stone.
 * </ul>
 * A player can make the same transitions (dig dirt and place grass, pour water on a lava pool); those are lost too. That
 * only ever costs a little EMC, never mints any. Natural growth that doesn't replace a block's original Block (crop
 * age, snow layers thickening) is already unchanged. Lava flowing into air and hardening there is indistinguishable
 * from building and stays swept.
 */
final class NaturalChanges {
    private static final Map<Block, Set<Block>> TRANSITIONS = Map.of(
            Blocks.DIRT, Set.of(Blocks.GRASS_BLOCK, Blocks.MYCELIUM),
            Blocks.GRASS_BLOCK, Set.of(Blocks.DIRT),
            Blocks.MYCELIUM, Set.of(Blocks.DIRT),
            Blocks.AIR, Set.of(Blocks.SNOW, Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM),
            Blocks.WATER, Set.of(Blocks.ICE, Blocks.STONE),
            Blocks.LAVA, Set.of(Blocks.OBSIDIAN, Blocks.COBBLESTONE, Blocks.BASALT),
            Blocks.CAULDRON, Set.of(Blocks.WATER_CAULDRON, Blocks.LAVA_CAULDRON, Blocks.POWDER_SNOW_CAULDRON));

    private NaturalChanges() {}

    /** Whether the world could have turned {@code was} (at Run start) into {@code now} by itself. */
    static boolean isNatural(BlockState was, BlockState now) {
        Block from = was.isAir() ? Blocks.AIR : was.getBlock(); // cave air and void air too
        Set<Block> to = TRANSITIONS.get(from);
        return to != null && to.contains(now.getBlock());
    }
}
