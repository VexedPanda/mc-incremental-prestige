package io.github.vexedpanda.mcincremental.prestige;

import java.util.List;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.ModConfigSpec;

/** The mod's common config: {@code config/mcincremental_prestige-common.toml}. */
public final class Config {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    /** Item ids every player is given, if they lack one, at the start of every Run and on every join. */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> STARTING_ITEMS = BUILDER
            .comment("Item ids every player is given after every Prestige and on every join, one of each, if they don't",
                    "already hold it. A player's first ones are free; after that, each costs its EMC value from the world's balance.")
            .defineListAllowEmpty("startingItems", List.of("projecte:transmutation_tablet"), () -> "",
                    o -> o instanceof String s && ResourceLocation.tryParse(s) != null);

    /**
     * {@code starting_item=substitute} pairs: a player holding the substitute counts as holding the starting item, so is
     * not given (or charged for) one.
     */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> STARTING_ITEM_SUBSTITUTES = BUILDER
            .comment("starting_item=substitute pairs: a player holding the substitute is not given the starting item.")
            .defineListAllowEmpty("startingItemSubstitutes",
                    List.of("projecte:transmutation_tablet=craftingtransmutationtablet:crafting_transmutation_tablet"), () -> "",
                    o -> o instanceof String s && s.split("=", -1).length == 2
                            && ResourceLocation.tryParse(s.split("=")[0]) != null && ResourceLocation.tryParse(s.split("=")[1]) != null);

    public static final ModConfigSpec SPEC = BUILDER.build();

    private Config() {}
}
