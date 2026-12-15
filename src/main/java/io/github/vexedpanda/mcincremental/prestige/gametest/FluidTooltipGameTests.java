package io.github.vexedpanda.mcincremental.prestige.gametest;

import java.math.BigInteger;
import java.util.List;

import io.github.vexedpanda.mcincremental.prestige.McIncrementalPrestige;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip.AmountEmc;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip.Emc;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip.Knowledge;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip.Line;
import io.github.vexedpanda.mcincremental.prestige.emc.FluidEmcTooltip.Settings;
import io.github.vexedpanda.mcincremental.prestige.emc.WorldEmc;
import io.github.vexedpanda.mcincremental.prestige.network.FluidEmcNetwork;
import io.github.vexedpanda.mcincremental.prestige.network.FluidEmcPayload;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Fluid tooltips (docs/learning.md, "Fluid tooltips"): which lines a fluid gets ({@link FluidEmcTooltip}), and the
 * data the server sends clients for them ({@link FluidEmcPayload}, resent by {@link FluidEmcNetwork} when fluid
 * Knowledge changes). The tooltips themselves are client-only and untested here. Lava is worth 1500 per 1000 mB and
 * water is free (src/test/resources fluid_emc/gametest.json). The sync tests change lava's Knowledge, so they have
 * their own batch and put it back.
 */
@GameTestHolder(McIncrementalPrestige.MODID)
@PrefixGameTestTemplate(false)
public class FluidTooltipGameTests {
    private static final ResourceLocation LAVA = BuiltInRegistries.FLUID.getKey(Fluids.LAVA);
    private static final ResourceLocation WATER = BuiltInRegistries.FLUID.getKey(Fluids.WATER);
    /** ProjectE's defaults: EMC and Learned/Unlearned shown without Shift; a player present. */
    private static final Settings DEFAULTS = new Settings(true, false, false, false, true);

    @GameTest(template = GameTests.EMPTY_TEMPLATE)
    public static void tooltipLinesMirrorProjectEsItemLines(GameTestHelper helper) {
        assertLines(helper, "a bucket", FluidEmcTooltip.lines(1500, 1000, true, DEFAULTS),
                List.of(new Emc(1500), new Knowledge(true)));
        assertLines(helper, "an unknown amount", FluidEmcTooltip.lines(1500, 0, false, DEFAULTS),
                List.of(new Emc(1500), new Knowledge(false)));
        assertLines(helper, "16 buckets", FluidEmcTooltip.lines(1500, 16000, false, DEFAULTS),
                List.of(new Emc(1500), new AmountEmc(1500, 16000), new Knowledge(false)));
        assertLines(helper, "144 mB", FluidEmcTooltip.lines(1500, 144, true, DEFAULTS),
                List.of(new Emc(1500), new AmountEmc(1500, 144), new Knowledge(true)));
        assertLines(helper, "an amount worth under 1 EMC", FluidEmcTooltip.lines(100, 5, true, DEFAULTS),
                List.of(new Emc(100), new Knowledge(true)));
        assertLines(helper, "a fluid worth 0", FluidEmcTooltip.lines(0, 16000, true, DEFAULTS), List.of());

        assertLines(helper, "EMC tooltips off", FluidEmcTooltip.lines(1500, 16000, true, new Settings(false, false, false, true, true)),
                List.of());
        assertLines(helper, "EMC only with Shift, not held", FluidEmcTooltip.lines(1500, 16000, true, new Settings(true, true, false, false, true)),
                List.of());
        assertLines(helper, "EMC only with Shift, held", FluidEmcTooltip.lines(1500, 16000, true, new Settings(true, true, false, true, true)),
                List.of(new Emc(1500), new AmountEmc(1500, 16000), new Knowledge(true)));
        assertLines(helper, "Learned only with Shift, not held", FluidEmcTooltip.lines(1500, 1000, true, new Settings(true, false, true, false, true)),
                List.of(new Emc(1500)));
        assertLines(helper, "no player", FluidEmcTooltip.lines(1500, 1000, true, new Settings(true, false, false, false, false)),
                List.of(new Emc(1500)));

        helper.assertTrue(FluidEmcTooltip.amountEmc(1500, 144).equals(BigInteger.valueOf(216)), "144 mB at 1500 is 216 EMC");
        helper.assertTrue(FluidEmcTooltip.amountEmc(1500, 1).equals(BigInteger.ONE), "1 mB at 1500 rounds down to 1 EMC");
        helper.assertTrue(FluidEmcTooltip.amountEmc(Long.MAX_VALUE, Integer.MAX_VALUE).signum() > 0, "Large amounts don't overflow");
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "fluid_tooltip_sync")
    public static void payloadHoldsLearnedFluidsAndValuedFluids(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        boolean knewLava = WorldEmc.knowsFluid(server, Fluids.LAVA);
        try {
            WorldEmc.learnFluid(server, Fluids.LAVA);
            FluidEmcPayload payload = FluidEmcPayload.of(server);
            helper.assertTrue(payload.learned().contains(LAVA), "The payload should hold lava as learned");
            helper.assertTrue(payload.learned().equals(WorldEmc.knownFluids(server)), "The payload holds the world's fluid Knowledge");
            helper.assertValueEqual(payload.values().get(LAVA), 1500L, "lava's EMC per 1000 mB");
            helper.assertFalse(payload.values().containsKey(WATER), "Water is free, so it has no value to show");
            helper.assertFalse(payload.values().containsKey(BuiltInRegistries.FLUID.getKey(Fluids.FLOWING_LAVA)),
                    "Only source fluids are listed");
            helper.assertFalse(payload.values().containsKey(ResourceLocation.fromNamespaceAndPath(McIncrementalPrestige.MODID, "not_a_fluid")),
                    "A listed id that isn't an installed fluid is left out");
            Fluid valueless = FluidEmcGameTests.unlistedValuelessFluid(helper);
            helper.assertFalse(payload.values().containsKey(BuiltInRegistries.FLUID.getKey(valueless)), "A valueless fluid is left out");

            ByteBuf buf = Unpooled.buffer();
            FluidEmcPayload.STREAM_CODEC.encode(buf, payload);
            helper.assertValueEqual(FluidEmcPayload.STREAM_CODEC.decode(buf), payload, "the payload after encoding and decoding");
        } finally {
            if (!knewLava) WorldEmc.forgetFluid(server, Fluids.LAVA);
        }
        helper.succeed();
    }

    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "fluid_tooltip_sync")
    public static void changingFluidKnowledgeResendsIt(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        boolean knewLava = WorldEmc.knowsFluid(server, Fluids.LAVA);
        try {
            WorldEmc.forgetFluid(server, Fluids.LAVA);
            FluidEmcPayload before = FluidEmcNetwork.lastBroadcast();

            helper.assertTrue(WorldEmc.learnFluid(server, Fluids.LAVA), "Lava should be newly learned");
            FluidEmcPayload learned = FluidEmcNetwork.lastBroadcast();
            helper.assertTrue(learned != null && learned != before && learned.learned().contains(LAVA),
                    "Learning lava should resend fluid Knowledge holding lava");

            WorldEmc.learnFluid(server, Fluids.LAVA);
            helper.assertTrue(FluidEmcNetwork.lastBroadcast() == learned, "Learning lava again changes nothing, so nothing is resent");

            helper.assertTrue(WorldEmc.forgetFluid(server, Fluids.LAVA), "Lava should have been known");
            FluidEmcPayload forgotten = FluidEmcNetwork.lastBroadcast();
            helper.assertTrue(forgotten != learned && forgotten != null && !forgotten.learned().contains(LAVA),
                    "Forgetting lava should resend fluid Knowledge without lava");
        } finally {
            if (knewLava) WorldEmc.learnFluid(server, Fluids.LAVA);
            else WorldEmc.forgetFluid(server, Fluids.LAVA);
        }
        helper.succeed();
    }

    /**
     * A datapack reload ({@code OnDatapackSyncEvent} for every player) resends fluid Knowledge and values. Posting the
     * event stands in for a full reload, which takes seconds; ProjectE's own handler then has nothing to rebuild.
     */
    @GameTest(template = GameTests.EMPTY_TEMPLATE, batch = "fluid_tooltip_sync")
    public static void datapackSyncResendsFluidEmc(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        FluidEmcPayload before = FluidEmcNetwork.lastBroadcast();
        NeoForge.EVENT_BUS.post(new OnDatapackSyncEvent(server.getPlayerList(), null));
        FluidEmcPayload sent = FluidEmcNetwork.lastBroadcast();
        helper.assertTrue(sent != null && sent != before, "A datapack sync should resend fluid Knowledge and values");
        helper.assertValueEqual(sent.values().get(LAVA), 1500L, "lava's EMC per 1000 mB after a datapack sync");
        helper.assertTrue(sent.learned().equals(WorldEmc.knownFluids(server)), "A datapack sync sends the world's fluid Knowledge");
        helper.succeed();
    }

    private static void assertLines(GameTestHelper helper, String what, List<Line> actual, List<Line> expected) {
        helper.assertTrue(actual.equals(expected), "Lines for " + what + ": expected " + expected + ", got " + actual);
    }
}
