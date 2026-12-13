package io.github.vexedpanda.mcincremental.prestige.client.emi;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import dev.emi.emi.api.recipe.EmiPlayerInventory;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.handler.EmiCraftContext;
import dev.emi.emi.api.recipe.handler.EmiRecipeHandler;
import dev.emi.emi.api.stack.EmiStack;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.capabilities.PECapabilities;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.TransmutationContainer;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Tells EMI what a player in the transmutation screen has: the items they carry, plus every learned resource in the
 * world's Knowledge at the count the EMC balance can buy (balance / the resource's EMC value, capped). The counts are
 * independent: they share one balance, so the tree can treat several resources as affordable that the balance can't buy
 * all at once.
 *
 * <p>The cache can lag a change by up to a second.
 *
 * <p>EMI uses the first handler registered for a screen as its inventory source. This handler supports no recipes, so
 * it never fills a recipe or marks one craftable itself. It is registered for ProjectE's own transmutation menu only
 * (also behind ProjectE Transmutation Table Overhaul's replacement screen for the Table and Tablet), not for the
 * Overhaul's Transmutation Crafting Table, whose menu ProjectE Addon (TTO Tweaks) gives its own EMI handler.
 */
final class KnowledgeInventoryHandler implements EmiRecipeHandler<TransmutationContainer> {
    /** Upper bound on a learned resource's count, far above any recipe tree and safe from overflow when EMI sums. */
    static final long MAX_LEARNED_COUNT = Integer.MAX_VALUE;
    private static final long REFRESH_MILLIS = 1000;

    @Override
    public EmiPlayerInventory getInventory(AbstractContainerScreen<TransmutationContainer> screen) {
        Player player = screen.getMinecraft().player;
        List<EmiStack> stacks = new ArrayList<>();
        if (player == null) return new EmiPlayerInventory(stacks);
        // EmiPlayerInventory adds the carried stack itself.
        for (ItemStack stack : player.getInventory().items) addStack(stacks, stack);
        for (ItemStack stack : player.getInventory().offhand) addStack(stacks, stack);
        IKnowledgeProvider knowledge = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (knowledge != null) stacks.addAll(learned(knowledge));
        return new EmiPlayerInventory(stacks);
    }

    private BigInteger cachedBalance;
    private int cachedKnowledgeSize = -1;
    private long cachedAt;
    private List<EmiStack> cachedLearned = List.of();

    /**
     * The learned resources at their affordable counts. EMI polls the inventory every 50 ms or so and the Knowledge can
     * hold thousands of resources, so the list is rebuilt only when the balance or Knowledge size changed, and then at
     * most once a second.
     */
    private List<EmiStack> learned(IKnowledgeProvider knowledge) {
        BigInteger balance = knowledge.getEmc();
        Set<ItemInfo> known = knowledge.getKnowledge();
        long now = System.currentTimeMillis();
        boolean changed = !balance.equals(cachedBalance) || known.size() != cachedKnowledgeSize;
        if (changed && now - cachedAt >= REFRESH_MILLIS) {
            List<EmiStack> learned = new ArrayList<>();
            for (ItemInfo info : known) {
                long count = affordableCount(balance, IEMCProxy.INSTANCE.getValue(info));
                if (count > 0) learned.add(EmiStack.of(info.createStack(), count));
            }
            cachedLearned = learned;
            cachedBalance = balance;
            cachedKnowledgeSize = known.size();
            cachedAt = now;
        }
        return cachedLearned;
    }

    /** How many of a resource worth {@code value} EMC each the balance can buy, at most {@link #MAX_LEARNED_COUNT}. */
    static long affordableCount(BigInteger balance, long value) {
        if (value <= 0 || balance.signum() <= 0) return 0;
        return balance.divide(BigInteger.valueOf(value)).min(BigInteger.valueOf(MAX_LEARNED_COUNT)).longValue();
    }

    private static void addStack(List<EmiStack> stacks, ItemStack stack) {
        if (!stack.isEmpty()) stacks.add(EmiStack.of(stack));
    }

    /** No recipes: the plain transmutation screen has no crafting grid to fill. */
    @Override
    public boolean supportsRecipe(EmiRecipe recipe) {
        return false;
    }

    @Override
    public boolean canCraft(EmiRecipe recipe, EmiCraftContext<TransmutationContainer> context) {
        return false;
    }

    @Override
    public boolean craft(EmiRecipe recipe, EmiCraftContext<TransmutationContainer> context) {
        return false;
    }
}
